"""Group chat with authenticated photo access, captions and replies."""
from uuid import UUID
import asyncio
import threading
import time
import base64
import hashlib
from io import BytesIO
from PIL import Image, ImageOps
from fastapi import Depends, Request
from backend.accounts import router,native_router,account_of,member_group,json_body,native_json_body,fail,reply,rate
from backend.accounts_db import db
from backend.requests import lock_group
from backend.notifications import emit_chat,read_chat_notifications,remove_chat_notifications

PAGE=40
MAX_ID=9007199254740991
REACTIONS=('like','heart','fire','laugh','clap')
PHOTO_MAX=524288
PHOTO_QUOTA=32*1024*1024
PHOTO_COUNT=500
CHAT_WAIT_SECONDS=8
CHAT_WAIT_SLOTS=threading.BoundedSemaphore(24)

def chat_revision(c,gid):
    row=c.execute("SELECT revision FROM td_auth.group_chat_revisions WHERE group_id=%s",(gid,)).fetchone()
    return row["revision"] if row else 0

def bump_chat(c,gid):
    c.execute("""INSERT INTO td_auth.group_chat_revisions(group_id,revision) VALUES (%s,1)
        ON CONFLICT(group_id) DO UPDATE SET revision=td_auth.group_chat_revisions.revision+1""",(gid,))

def checked_revision(gid,request):
    with db() as c:
        a=account_of(c,request)
        member_group(c,a,gid)
        return chat_revision(c,gid)

@native_router.get("/groups/{group_id}/chat/wait")
@router.get("/groups/{group_id}/chat/wait")
async def wait_chat(group_id:UUID,request:Request,revision:int):
    if not 0<=revision<=MAX_ID:fail(400,"Некорректная версия чата.")
    if not CHAT_WAIT_SLOTS.acquire(blocking=False):
        fail(503,"Обнови чат чуть позже.")
    try:
        until=time.monotonic()+CHAT_WAIT_SECONDS
        while True:
            current=await asyncio.to_thread(checked_revision,group_id,request)
            if current!=revision or time.monotonic()>=until:
                return reply({"revision":current,"changed":current!=revision})
            await asyncio.sleep(min(0.8,max(0,until-time.monotonic())))
    finally:
        CHAT_WAIT_SLOTS.release()

def message_id(value):
    if type(value) is not int or not 1<=value<=MAX_ID:fail(400,"Некорректное сообщение.")
    return value

def public_message(row,aid):
    result={"id":row["id"],"author":(row.get("current_name") or row["author_name"]),"role":row["author_role"],
            "mine":row["author_id"]==aid,"text":row["body"] or "",
            "createdAt":row["created_at"].isoformat(),"removed":row["removed_at"] is not None}
    if row.get("has_photo") and not result["removed"]:result["hasPhoto"]=True
    if row.get("reply_to_id") is not None and not result["removed"]:
        available=row.get("reply_body") is not None
        result["replyTo"]={"id":row["reply_to_id"],"available":available,
            "author":row["reply_author"] if available else "",
            "text":row["reply_body"][:160] if available else ""}
    return result

def message_view(c,gid,row,aid):
    if row.get("reply_to_id") is not None and row["removed_at"] is None:
        source=c.execute("""SELECT COALESCE(a.display_name,m.author_name) AS reply_author,m.body AS reply_body
            FROM td_auth.group_messages m LEFT JOIN td_auth.memberships u ON u.group_id=m.group_id AND u.account_id=m.author_id
            LEFT JOIN td_auth.accounts a ON a.id=u.account_id
            WHERE m.group_id=%s AND m.id=%s AND m.removed_at IS NULL""",
            (gid,row["reply_to_id"])).fetchone()
        if source:row={**row,**source}
    if row["removed_at"] is None and c.execute("SELECT 1 FROM td_auth.group_chat_photos WHERE group_id=%s AND message_id=%s",(gid,row["id"])).fetchone():
        row={**row,"has_photo":True}
    return public_message(row,aid)

def add_reactions(c,gid,aid,messages):
    ids=[m["id"] for m in messages if not m["removed"]]
    if not ids:return messages
    rows=c.execute("""SELECT message_id,reaction,count(*) AS n,bool_or(account_id=%s) AS mine
        FROM td_auth.group_message_reactions WHERE group_id=%s AND message_id=ANY(%s::bigint[])
        GROUP BY message_id,reaction""",(aid,gid,ids)).fetchall()
    grouped={}
    for row in rows:
        grouped.setdefault(row["message_id"],[]).append({"kind":row["reaction"],"count":row["n"],"mine":row["mine"]})
    for m in messages:
        if m["id"] in grouped:
            m["reactions"]=sorted(grouped[m["id"]],key=lambda r:REACTIONS.index(r["kind"]))
    return messages

def pinned_message(c,gid):
    row=c.execute("""SELECT m.id,COALESCE(a.display_name,m.author_name) AS author_name,m.body,EXISTS(SELECT 1 FROM td_auth.group_chat_photos f
        WHERE f.group_id=m.group_id AND f.message_id=m.id) AS has_photo FROM td_auth.group_chat_pins p
        JOIN td_auth.group_messages m ON m.group_id=p.group_id AND m.id=p.message_id
        LEFT JOIN td_auth.memberships u ON u.group_id=m.group_id AND u.account_id=m.author_id
        LEFT JOIN td_auth.accounts a ON a.id=u.account_id
        WHERE p.group_id=%s AND m.removed_at IS NULL""",(gid,)).fetchone()
    if not row:return None
    result={"id":row["id"],"author":row["author_name"],"text":row["body"]}
    if row["has_photo"]:result["hasPhoto"]=True
    return result

def cursor(c,gid,aid):
    row=c.execute("SELECT last_id FROM td_auth.group_message_reads WHERE group_id=%s AND account_id=%s",(gid,aid)).fetchone()
    return row["last_id"] if row else 0

def unread(c,gid,aid,last):
    return c.execute("""SELECT count(*) AS n FROM td_auth.group_messages
        WHERE group_id=%s AND id>%s AND author_id<>%s AND removed_at IS NULL""",(gid,last,aid)).fetchone()["n"]

@native_router.get("/groups/{group_id}/chat")
@router.get("/groups/{group_id}/chat")
def history(group_id:UUID,request:Request,before:str=""):
    if before:
        if not before.isascii() or not before.isdigit() or len(before)>16:fail(400,"Некорректная страница.")
        bound=message_id(int(before))
    else:bound=MAX_ID
    with db() as c:
        a=account_of(c,request)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR SHARE",(group_id,))
        g=member_group(c,a,group_id)
        # A supplied cursor must belong to this group; no foreign message probing.
        if before and not c.execute("SELECT 1 FROM td_auth.group_messages WHERE group_id=%s AND id=%s",(group_id,bound)).fetchone():
            fail(404,"Сообщение не найдено.")
        rows=c.execute("""SELECT m.*, a.display_name AS current_name, COALESCE(ra.display_name,r.author_name) AS reply_author,r.body AS reply_body,
            EXISTS(SELECT 1 FROM td_auth.group_chat_photos f WHERE f.group_id=m.group_id AND f.message_id=m.id) AS has_photo
            FROM td_auth.group_messages m LEFT JOIN td_auth.group_messages r
            ON r.group_id=m.group_id AND r.id=m.reply_to_id AND r.removed_at IS NULL
            LEFT JOIN td_auth.memberships u ON u.group_id=m.group_id AND u.account_id=m.author_id
            LEFT JOIN td_auth.accounts a ON a.id=u.account_id
            LEFT JOIN td_auth.memberships ru ON ru.group_id=r.group_id AND ru.account_id=r.author_id
            LEFT JOIN td_auth.accounts ra ON ra.id=ru.account_id
            WHERE m.group_id=%s AND m.id<%s ORDER BY m.id DESC LIMIT %s""",(group_id,bound,PAGE+1)).fetchall()
        last=cursor(c,group_id,a["id"])
        # The notification recipients are the audience at send time. Never expose their IDs.
        own=[f"chat:{m['id']}" for m in rows[:PAGE] if m["author_id"]==a["id"] and not m["removed_at"]]
        receipts={}
        if own:
            states=c.execute("""SELECT n.event_key,
                    bool_and(COALESCE(r.last_id,0)>=(n.payload->>'messageId')::bigint) AS seen,
                    bool_and(n.chat_delivered_at IS NOT NULL OR COALESCE(r.last_id,0)>=(n.payload->>'messageId')::bigint) AS delivered
                FROM td_auth.notifications n LEFT JOIN td_auth.group_message_reads r
                ON r.group_id=n.group_id AND r.account_id=n.account_id
                WHERE n.group_id=%s AND n.kind='chat_message' AND n.event_key=ANY(%s)
                GROUP BY n.event_key""",(group_id,own)).fetchall()
            receipts={r["event_key"][5:]:"read" if r["seen"] else "delivered" if r["delivered"] else "sent" for r in states}
        return reply({"receipts":receipts,"messages":add_reactions(c,group_id,a["id"],[public_message(row,a["id"]) for row in reversed(rows[:PAGE])]),
                      "hasOlder":len(rows)>PAGE,"unread":unread(c,group_id,a["id"],last),"lastRead":last,
                      "canModerate":g["role"]=="trainer","pinned":pinned_message(c,group_id),"revision":chat_revision(c,group_id)})

def parse_send(data):
    if set(data) not in ({"text","clientId"},{"text","clientId","replyToId"}):fail(400,"Неизвестные поля сообщения.")
    text=data.get("text")
    if not isinstance(text,str) or not 1<=len(text.strip())<=1000 or any(ord(ch)<32 and ch not in "\n\t" or 0xD800<=ord(ch)<=0xDFFF for ch in text):
        fail(400,"Сообщение должно содержать от 1 до 1000 символов.")
    try:key=UUID(data.get("clientId"))
    except (ValueError,TypeError,AttributeError):fail(400,"Некорректный идентификатор отправки.")
    target=data.get("replyToId")
    return text.strip(),key,message_id(target) if target is not None else None

@native_router.post("/groups/{group_id}/chat/send")
def native_send(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return send(group_id,request,data)

@router.post("/groups/{group_id}/chat/send")
def send(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    text,key,target=parse_send(data)
    with db() as c:
        a=account_of(c,request)
        g=lock_group(c,group_id,a)
        old=c.execute("SELECT * FROM td_auth.group_messages WHERE group_id=%s AND author_id=%s AND client_id=%s",(group_id,a["id"],key)).fetchone()
        if old:
            if old["reply_to_id"]!=target or (old["removed_at"] is None and (old["body"]!=text or c.execute("SELECT 1 FROM td_auth.group_chat_photos WHERE group_id=%s AND message_id=%s",(group_id,old["id"])).fetchone())):fail(409,"Эта отправка уже использована.")
            return reply({"message":message_view(c,group_id,old,a["id"])})
        if target is not None and not c.execute("""SELECT 1 FROM td_auth.group_messages
            WHERE group_id=%s AND id=%s AND removed_at IS NULL""",(group_id,target)).fetchone():
            fail(409,"Сообщение для ответа недоступно.")
        rate(("chat-send:"+str(a["id"]),60))
        row=c.execute("""INSERT INTO td_auth.group_messages(group_id,author_id,author_name,author_role,client_id,body,reply_to_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s) RETURNING *""",(group_id,a["id"],a["display_name"],g["role"],key,text,target)).fetchone()
        emit_chat(c,group_id,a["id"],row["id"])
        bump_chat(c,group_id)
        return reply({"message":message_view(c,group_id,row,a["id"])})

def clean_jpeg(raw):
    # Only the JPEG decoder is allowed; never open SVG, PDF, EPS or arbitrary formats.
    try:
        with Image.open(BytesIO(raw),formats=["JPEG"]) as original:
            if original.width>1600 or original.height>1600 or original.width*original.height>2560000:
                raise ValueError()
            original.load()
            image=ImageOps.exif_transpose(original).convert("RGB")
            image.thumbnail((1280,1280))
            # New pixel-only image prevents metadata/ICC/EXIF inheritance.
            clean=Image.new("RGB",image.size)
            clean.paste(image)
            for quality in (82,70,55,40):
                out=BytesIO();clean.save(out,format="JPEG",quality=quality)
                if out.tell()<=PHOTO_MAX:return out.getvalue()
    except (OSError,ValueError,Image.DecompressionBombError,SyntaxError):
        pass
    fail(400,"Не удалось обработать JPEG.")

@native_router.post("/groups/{group_id}/chat/photo")
def native_photo(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return send_photo(group_id,request,data)

@router.post("/groups/{group_id}/chat/photo")
def send_photo(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if not {"clientId","jpeg"}<=set(data) or set(data)-{"clientId","jpeg","text","replyToId"}:
        fail(400,"Неизвестные поля фотографии.")
    caption=data.get("text","")
    if isinstance(caption,str) and not caption.strip():caption="Фотография"
    text,key,target=parse_send({"clientId":data["clientId"],"text":caption,"replyToId":data.get("replyToId")})
    encoded=data["jpeg"]
    if not isinstance(encoded,str) or not 1<=len(encoded)<=699052:
        fail(400,"Фотография слишком большая.")
    try:raw=base64.b64decode(encoded,validate=True)
    except (ValueError,TypeError):fail(400,"Некорректная фотография.")
    if not 1<=len(raw)<=PHOTO_MAX:fail(400,"Фотография слишком большая.")
    source_hash=hashlib.sha256(raw).hexdigest()
    with db() as c:
        a=account_of(c,request);g=lock_group(c,group_id,a)
        old=c.execute("SELECT * FROM td_auth.group_messages WHERE group_id=%s AND author_id=%s AND client_id=%s",(group_id,a["id"],key)).fetchone()
        if old:
            photo=c.execute("SELECT source_hash FROM td_auth.group_chat_photos WHERE group_id=%s AND message_id=%s",(group_id,old["id"])).fetchone()
            if old["reply_to_id"]!=target or (old["removed_at"] is None and
                    (not photo or photo["source_hash"]!=source_hash or old["body"]!=text)):
                fail(409,"Эта отправка уже использована.")
            return reply({"message":message_view(c,group_id,old,a["id"])})
        if target is not None and not c.execute("""SELECT 1 FROM td_auth.group_messages
            WHERE group_id=%s AND id=%s AND removed_at IS NULL""",(group_id,target)).fetchone():
            fail(409,"Сообщение для ответа недоступно.")
        rate(("chat-photo:"+str(a["id"]),10),("chat-photo:global",60))
        jpeg=clean_jpeg(raw)
        usage=c.execute("SELECT count(*) AS n,COALESCE(sum(octet_length(jpeg)),0) AS size FROM td_auth.group_chat_photos WHERE group_id=%s",(group_id,)).fetchone()
        if usage["n"]>=PHOTO_COUNT or usage["size"]+len(jpeg)>PHOTO_QUOTA:
            fail(409,"Хранилище фотографий группы заполнено. Обратись к тренеру.")
        row=c.execute("""INSERT INTO td_auth.group_messages(group_id,author_id,author_name,author_role,client_id,body,reply_to_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s) RETURNING *""",(group_id,a["id"],a["display_name"],g["role"],key,text,target)).fetchone()
        c.execute("INSERT INTO td_auth.group_chat_photos(group_id,message_id,jpeg,source_hash) VALUES (%s,%s,%s,%s)",(group_id,row["id"],jpeg,source_hash))
        emit_chat(c,group_id,a["id"],row["id"])
        bump_chat(c,group_id)
        return reply({"message":message_view(c,group_id,row,a["id"])})

@native_router.get("/groups/{group_id}/chat/photo")
@router.get("/groups/{group_id}/chat/photo")
def get_photo(group_id:UUID,request:Request,id:int):
    mid=message_id(id)
    with db() as c:
        a=account_of(c,request)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR SHARE",(group_id,))
        member_group(c,a,group_id)
        row=c.execute("""SELECT f.jpeg FROM td_auth.group_chat_photos f JOIN td_auth.group_messages m
            ON m.group_id=f.group_id AND m.id=f.message_id
            WHERE f.group_id=%s AND f.message_id=%s AND m.removed_at IS NULL""",(group_id,mid)).fetchone()
        if not row:fail(404,"Фотография недоступна.")
        return reply({"jpeg":base64.b64encode(row["jpeg"]).decode("ascii")})

@native_router.post("/groups/{group_id}/chat/reaction")
def native_reaction(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return set_reaction(group_id,request,data)

@router.post("/groups/{group_id}/chat/reaction")
def set_reaction(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if set(data)!={"id","reaction"}:fail(400,"Неизвестные поля реакции.")
    mid=message_id(data["id"])
    kind=data["reaction"]
    if kind is not None and (not isinstance(kind,str) or kind not in REACTIONS):
        fail(400,"Недопустимая реакция.")
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a)
        if not c.execute("""SELECT 1 FROM td_auth.group_messages
            WHERE group_id=%s AND id=%s AND removed_at IS NULL""",(group_id,mid)).fetchone():
            fail(409,"Сообщение для реакции недоступно.")
        rate(("chat-reaction:"+str(a["id"]),120))
        if kind is None:
            c.execute("""DELETE FROM td_auth.group_message_reactions
                WHERE group_id=%s AND message_id=%s AND account_id=%s""",(group_id,mid,a["id"]))
        else:
            c.execute("""INSERT INTO td_auth.group_message_reactions(group_id,message_id,account_id,reaction)
                VALUES (%s,%s,%s,%s) ON CONFLICT(group_id,message_id,account_id)
                DO UPDATE SET reaction=EXCLUDED.reaction""",(group_id,mid,a["id"],kind))
        bump_chat(c,group_id)
        return reply({"id":mid,"reaction":kind})

@native_router.post("/groups/{group_id}/chat/pin")
def native_pin(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return set_pin(group_id,request,data)

@router.post("/groups/{group_id}/chat/pin")
def set_pin(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if set(data)!={"id","expectedId"}:fail(400,"Неизвестные поля закрепления.")
    target=message_id(data["id"]) if data["id"] is not None else None
    expected=message_id(data["expectedId"]) if data["expectedId"] is not None else None
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        rate(("chat-pin:"+str(a["id"]),60))
        current=pinned_message(c,group_id)
        current_id=current["id"] if current else None
        if current_id==target:return reply({"pinned":current})
        if current_id!=expected:fail(409,"Закрепление изменилось. Обнови чат.")
        if target is None:
            c.execute("DELETE FROM td_auth.group_chat_pins WHERE group_id=%s",(group_id,))
        else:
            if not c.execute("""SELECT 1 FROM td_auth.group_messages
                WHERE group_id=%s AND id=%s AND removed_at IS NULL""",(group_id,target)).fetchone():
                fail(409,"Сообщение для закрепления недоступно.")
            c.execute("""INSERT INTO td_auth.group_chat_pins(group_id,message_id)
                VALUES (%s,%s) ON CONFLICT(group_id) DO UPDATE SET message_id=EXCLUDED.message_id""",(group_id,target))
        bump_chat(c,group_id)
        return reply({"pinned":pinned_message(c,group_id)})

@native_router.post("/groups/{group_id}/chat/read")
def native_read(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return read(group_id,request,data)

@router.post("/groups/{group_id}/chat/read")
def read(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    last=message_id(data.get("id"))
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a)
        if not c.execute("SELECT 1 FROM td_auth.group_messages WHERE group_id=%s AND id=%s",(group_id,last)).fetchone():
            fail(404,"Сообщение не найдено.")
        previous=cursor(c,group_id,a["id"])
        if data.get("deliveredOnly") is True:
            ids=data.get("ids",[last])
            if not isinstance(ids,list) or not 1<=len(ids)<=PAGE or any(type(i) is not int or not 0<i<=last for i in ids):
                fail(400,"Некорректный список сообщений.")
            if c.execute("""UPDATE td_auth.notifications SET chat_delivered_at=now()
                    WHERE group_id=%s AND account_id=%s AND kind='chat_message' AND chat_delivered_at IS NULL
                    AND event_key=ANY(%s)""",(group_id,a["id"],[f"chat:{i}" for i in ids if i>previous])).rowcount:
                bump_chat(c,group_id)
            return reply({"delivered":True})
        row=c.execute("""INSERT INTO td_auth.group_message_reads(group_id,account_id,last_id) VALUES (%s,%s,%s)
            ON CONFLICT(group_id,account_id) DO UPDATE SET last_id=GREATEST(td_auth.group_message_reads.last_id,EXCLUDED.last_id)
            RETURNING last_id""",(group_id,a["id"],last)).fetchone()
        if row["last_id"]>previous:bump_chat(c,group_id)
        read_chat_notifications(c,group_id,a["id"],row["last_id"])
        return reply({"lastRead":row["last_id"],"unread":unread(c,group_id,a["id"],row["last_id"])})

@native_router.post("/groups/{group_id}/chat/remove")
def native_remove(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return remove(group_id,request,data)

@router.post("/groups/{group_id}/chat/remove")
def remove(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    mid=message_id(data.get("id"))
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        rate(("chat-moderate:"+str(a["id"]),60))
        row=c.execute("""UPDATE td_auth.group_messages SET body=NULL,removed_at=COALESCE(removed_at,now())
            WHERE group_id=%s AND id=%s RETURNING *""",(group_id,mid)).fetchone()
        if not row:fail(404,"Сообщение не найдено.")
        c.execute("DELETE FROM td_auth.group_message_reactions WHERE group_id=%s AND message_id=%s",(group_id,mid))
        c.execute("DELETE FROM td_auth.group_chat_pins WHERE group_id=%s AND message_id=%s",(group_id,mid))
        c.execute("DELETE FROM td_auth.group_chat_photos WHERE group_id=%s AND message_id=%s",(group_id,mid))
        remove_chat_notifications(c,group_id,mid)
        bump_chat(c,group_id)
        return reply({"message":public_message(row,a["id"])})
