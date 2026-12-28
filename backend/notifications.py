"""Transactional, recipient-specific in-app notifications. No push or sensitive chat data."""
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,native_token,digest,COOKIE
from backend.accounts_db import db

PAGE=40
MAX_ID=9007199254740991

def emit(c,gid,kind,event_key,week,recipients=None,payload=None):
    """Call inside the successful business transaction, under its group lock."""
    if recipients is not None and not recipients:return
    c.execute("""INSERT INTO td_auth.notifications(group_id,account_id,event_key,kind,week,payload)
        SELECT group_id,account_id,%s,%s,%s,%s FROM td_auth.memberships
        WHERE group_id=%s AND role='client'
          AND (%s OR account_id=ANY(%s::uuid[]))
        ON CONFLICT(group_id,account_id,event_key) DO NOTHING""",
        (event_key,kind,week,Jsonb(payload or {}),gid,recipients is None,sorted(set(recipients or []))))

def emit_chat(c,gid,author_id,message_id):
    """Same transaction as chat send; every active member except its author."""
    c.execute("""INSERT INTO td_auth.notifications(group_id,account_id,event_key,kind,week,payload)
        SELECT group_id,account_id,%s,'chat_message',date_trunc('week',now() AT TIME ZONE 'UTC')::date,%s
        FROM td_auth.memberships WHERE group_id=%s AND account_id<>%s
        ON CONFLICT(group_id,account_id,event_key) DO NOTHING""",
        (f"chat:{message_id}",Jsonb({"messageId":message_id}),gid,author_id))

def read_chat_notifications(c,gid,aid,last):
    c.execute("""UPDATE td_auth.notifications SET read_at=now()
        WHERE group_id=%s AND account_id=%s AND kind='chat_message' AND read_at IS NULL
          AND (payload->>'messageId')::bigint<=%s""",(gid,aid,last))

def remove_chat_notifications(c,gid,message_id):
    c.execute("""DELETE FROM td_auth.notifications WHERE group_id=%s AND kind='chat_message'
        AND event_key=%s""",(gid,f"chat:{message_id}"))

def count_unread(c,aid,exclude_chat=False):
    return c.execute("""SELECT count(*) AS n FROM td_auth.notifications n
        JOIN td_auth.memberships m ON m.group_id=n.group_id AND m.account_id=n.account_id
        WHERE n.account_id=%s AND n.read_at IS NULL
          AND (NOT %s OR n.kind<>'chat_message')""",(aid,exclude_chat)).fetchone()["n"]

def unread_chats(c,aid):
    # Actual chat cursor, independent of the notification inbox read state.
    rows=c.execute("""SELECT m.group_id,count(gm.id) AS n
        FROM td_auth.memberships m
        LEFT JOIN td_auth.group_message_reads r ON r.group_id=m.group_id AND r.account_id=m.account_id
        JOIN td_auth.group_messages gm ON gm.group_id=m.group_id
          AND gm.id>COALESCE(r.last_id,0) AND gm.author_id<>m.account_id AND gm.removed_at IS NULL
        WHERE m.account_id=%s GROUP BY m.group_id""",(aid,)).fetchall()
    return {str(row["group_id"]):row["n"] for row in rows}

def public_notification(row):
    # No participant names/IDs, requests, balances or raw schedule snapshots.
    data={k:row["payload"][k] for k in ("date","start","previousDate","previousStart","timezone") if k in row["payload"]}
    return {"id":row["id"],"groupId":str(row["group_id"]),"groupName":row["name"],
            "kind":row["kind"],"week":row["week"].isoformat(),"data":data,
            "createdAt":row["created_at"].isoformat(),"read":row["read_at"] is not None}

def valid_id(value):
    if type(value) is not int or not 1<=value<=MAX_ID:fail(400,"Некорректное уведомление.")
    return value

@native_router.get("/notifications")
@router.get("/notifications")
def notifications(request:Request,before:str="",summary:bool=False,excludeChat:bool=False):
    if before:
        if not before.isascii() or not before.isdigit() or len(before)>16:fail(400,"Некорректная страница.")
        bound=valid_id(int(before))
    else:bound=MAX_ID
    with db() as c:
        a=account_of(c,request)
        aid=a["id"]
        # Membership revocation cascades to the recipient history; hold shared
        # membership row locks so an already revoked membership cannot be read.
        c.execute("SELECT group_id FROM td_auth.memberships WHERE account_id=%s ORDER BY group_id FOR SHARE",(aid,)).fetchall()
        unread=count_unread(c,aid,excludeChat)
        chat_unread=unread_chats(c,aid)
        if summary:return reply({"unread":unread,"chatUnread":chat_unread})
        if before and not c.execute("SELECT 1 FROM td_auth.notifications WHERE id=%s AND account_id=%s",(bound,aid)).fetchone():
            fail(404,"Уведомление не найдено.")
        rows=c.execute("""SELECT n.*,g.name FROM td_auth.notifications n
            JOIN td_auth.memberships m ON m.group_id=n.group_id AND m.account_id=n.account_id
            JOIN td_auth.groups g ON g.id=n.group_id
            WHERE n.account_id=%s AND n.cleared_at IS NULL AND n.id<%s AND (NOT %s OR n.kind<>'chat_message')
            ORDER BY n.id DESC LIMIT %s""",(aid,bound,excludeChat,PAGE+1)).fetchall()
        return reply({"notifications":[public_notification(row) for row in rows[:PAGE]],
                      "unread":unread,"chatUnread":chat_unread,"hasOlder":len(rows)>PAGE})

@native_router.post("/notifications/read")
def native_read(request:Request,data:dict=Depends(native_json_body)):
    return read(request,data)

@router.post("/notifications/read")
def read(request:Request,data:dict=Depends(json_body)):
    return update_history(request,data,False)

@native_router.post("/notifications/clear")
def native_clear(request:Request,data:dict=Depends(native_json_body)):
    return update_history(request,data,True)

@router.post("/notifications/clear")
def clear(request:Request,data:dict=Depends(json_body)):
    return update_history(request,data,True)

def update_history(request,data,clear):
    last=valid_id(data.get("id"))
    exclude_chat=clear or data.get("excludeChat") is True
    with db() as c:
        a=account_of(c,request)
        aid=a["id"]
        c.execute("SELECT group_id FROM td_auth.memberships WHERE account_id=%s ORDER BY group_id FOR SHARE",(aid,)).fetchall()
        if not c.execute("""SELECT 1 FROM td_auth.notifications n JOIN td_auth.memberships m
            ON m.group_id=n.group_id AND m.account_id=n.account_id
            WHERE n.id=%s AND n.account_id=%s""",(last,aid)).fetchone():
            fail(404,"Уведомление не найдено.")
        # Keep event keys so polling cannot regenerate a dismissed reminder.
        if clear:
            c.execute("""UPDATE td_auth.notifications SET cleared_at=now(),read_at=COALESCE(read_at,now())
                WHERE account_id=%s AND id<=%s AND cleared_at IS NULL AND kind<>'chat_message'""",(aid,last))
            return reply({"unread":count_unread(c,aid,True)})
        c.execute("""UPDATE td_auth.notifications n SET read_at=now()
            FROM td_auth.memberships m WHERE n.group_id=m.group_id AND n.account_id=m.account_id
            AND n.account_id=%s AND n.id<=%s AND n.read_at IS NULL
            AND (NOT %s OR n.kind<>'chat_message')""",(aid,last,exclude_chat))
        return reply({"unread":count_unread(c,aid,exclude_chat)})

# Only an authenticated device that received this particular job can fetch a preview.
@native_router.post("/notifications/chat-preview")
def native_preview(request:Request,data:dict=Depends(native_json_body)):
    return chat_preview(request,data,True)

@router.post("/notifications/chat-preview")
def web_preview(request:Request,data:dict=Depends(json_body)):
    return chat_preview(request,data,False)

def chat_preview(request,data,native):
    from backend.chat import bump_chat
    job=valid_id(data.get("job"))
    source=("td_auth.android_push_jobs j JOIN td_auth.android_push_devices d USING(registration_token)" if native else
            "td_auth.web_push_jobs j JOIN td_auth.web_push_devices d USING(endpoint)")
    with db() as c:
        aid=account_of(c,request)["id"]
        session=digest(native_token(request) if native else request.cookies[COOKIE])
        row=c.execute("""SELECT n.id,n.group_id,m.author_name,m.body FROM """+source+"""
            JOIN td_auth.notifications n ON n.id=j.notification_id AND n.account_id=d.account_id
            JOIN td_auth.memberships g ON g.group_id=n.group_id AND g.account_id=n.account_id
            JOIN td_auth.group_messages m ON m.group_id=n.group_id AND m.id=(n.payload->>'messageId')::bigint
            LEFT JOIN td_auth.notification_preferences p ON p.account_id=n.account_id
            WHERE j.id=%s AND d.session_hash=%s AND d.account_id=%s AND n.kind='chat_message'
              AND j.attempts>0 AND j.created_at>now()-interval '10 minutes'
              AND COALESCE(p.chat,true) AND m.removed_at IS NULL""",(job,session,aid)).fetchone()
        if not row:fail(404,"Сообщение недоступно.")
        if c.execute("UPDATE td_auth.notifications SET chat_delivered_at=now() WHERE id=%s AND chat_delivered_at IS NULL",
                     (row["id"],)).rowcount:
            bump_chat(c,row["group_id"])
        body=" ".join(row["body"].split())
        return reply({"title":row["author_name"],"body":body[:160]+("…" if len(body)>160 else "")})
