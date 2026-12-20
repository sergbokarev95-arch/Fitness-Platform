"""Opt-in Web Push, session-bound endpoints, persistent short-lived delivery queue."""
import asyncio
import json
import logging
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from pywebpush import WebPushException, webpush
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate,digest,COOKIE
from backend.accounts_db import db
from backend.reminders import DELIVERY_GUARD
from backend.push_probe import subscription_of,key_material,NoRedirectSession

LOG=logging.getLogger("trenday.delivery")

def preferences(c,aid):
    row=c.execute("SELECT chat,schedule FROM td_auth.notification_preferences WHERE account_id=%s",(aid,)).fetchone()
    return dict(row) if row else {"chat":True,"schedule":True}

@native_router.get("/notifications/preferences")
@router.get("/notifications/preferences")
def get_preferences(request:Request):
    with db() as c:
        a=account_of(c,request)
        return reply(preferences(c,a["id"]))

@native_router.post("/notifications/preferences")
def native_preferences(request:Request,data:dict=Depends(native_json_body)):
    return set_preferences(request,data)

@router.post("/notifications/preferences")
def set_preferences(request:Request,data:dict=Depends(json_body)):
    if set(data)!={"chat","schedule"} or any(type(v) is not bool for v in data.values()):
        fail(400,"Проверь настройки уведомлений.")
    with db() as c:
        a=account_of(c,request)
        aid=a["id"]
        c.execute("""INSERT INTO td_auth.notification_preferences(account_id,chat,schedule) VALUES (%s,%s,%s)
          ON CONFLICT(account_id) DO UPDATE SET chat=EXCLUDED.chat,schedule=EXCLUDED.schedule""",
          (aid,data["chat"],data["schedule"]))
        c.execute("""DELETE FROM td_auth.web_push_jobs j USING td_auth.notifications n
          WHERE j.notification_id=n.id AND n.account_id=%s AND j.finished_at IS NULL
          AND NOT CASE WHEN n.kind='chat_message' THEN %s ELSE %s END""",(aid,data["chat"],data["schedule"]))
        c.execute("""DELETE FROM td_auth.android_push_jobs j USING td_auth.notifications n
          WHERE j.notification_id=n.id AND n.account_id=%s AND j.finished_at IS NULL
          AND NOT CASE WHEN n.kind='chat_message' THEN %s ELSE %s END""",(aid,data["chat"],data["schedule"]))
        return reply(data)

@router.get("/notifications/web-push")
def push_state(request:Request):
    with db() as c:
        a=account_of(c,request)
        registered=bool(c.execute("SELECT 1 FROM td_auth.web_push_devices WHERE session_hash=%s AND account_id=%s",
                                 (digest(request.cookies[COOKIE]),a["id"])).fetchone())
    try:_,key=key_material()
    except Exception:fail(503,"Ключ уведомлений недоступен.")
    return reply({"registered":registered,"publicKey":key})

@router.post("/notifications/web-push")
def register_push(request:Request,data:dict=Depends(json_body)):
    enabled=data.get("enabled")
    if type(enabled) is not bool:fail(400,"Проверь настройку устройства.")
    sub=None
    if enabled:
        try:sub=subscription_of(data.get("subscription"))
        except (ValueError,TypeError):fail(400,"Подписка не поддерживается.")
    with db() as c:
        a=account_of(c,request)
        aid=a["id"];session=digest(request.cookies[COOKIE])
        rate(("web-push:"+str(aid),30))
        # The session lock prevents concurrent logout/replacement of its subscription.
        if not c.execute("SELECT 1 FROM td_auth.sessions WHERE token_hash=%s AND account_id=%s AND expires_at>now() FOR UPDATE",(session,aid)).fetchone():
            fail(401,"Сессия истекла.")
        if not enabled:
            c.execute("DELETE FROM td_auth.web_push_devices WHERE session_hash=%s",(session,))
            return reply({"registered":False})
        existing=c.execute("SELECT session_hash,subscription FROM td_auth.web_push_devices WHERE endpoint=%s FOR UPDATE",(sub["endpoint"],)).fetchone()
        if existing and existing["subscription"]!=sub:
            fail(409,"Подписка изменилась. Отключи и включи уведомления заново.")
        if existing and existing["session_hash"]!=session:
            # Browser possession of the complete subscription permits rebind;
            # never transfer queued events from the previous account.
            c.execute("DELETE FROM td_auth.web_push_devices WHERE endpoint=%s",(sub["endpoint"],))
        c.execute("DELETE FROM td_auth.web_push_devices WHERE session_hash=%s AND endpoint<>%s",(session,sub["endpoint"]))
        c.execute("""INSERT INTO td_auth.web_push_devices(endpoint,session_hash,account_id,subscription)
            VALUES (%s,%s,%s,%s) ON CONFLICT(endpoint) DO NOTHING""",(sub["endpoint"],session,aid,Jsonb(sub)))
        if not c.execute("SELECT 1 FROM td_auth.web_push_devices WHERE endpoint=%s AND session_hash=%s",(sub["endpoint"],session)).fetchone():
            fail(409,"Устройство уже зарегистрировано. Повтори попытку.")
        return reply({"registered":True})

@router.post("/notifications/web-push/test")
def test_push(request:Request,data:dict=Depends(json_body)):
    with db() as c:
        a=account_of(c,request)
        rate(("web-push-test:"+str(a["id"]),3))
        row=c.execute("""INSERT INTO td_auth.web_push_jobs(endpoint,due_at)
          SELECT endpoint,now()+interval '15 seconds' FROM td_auth.web_push_devices
          WHERE session_hash=%s AND account_id=%s RETURNING id""",(digest(request.cookies[COOKIE]),a["id"])).fetchone()
        if not row:fail(409,"Сначала включи push на этом устройстве.")
        return reply({"queued":True,"delay":15},202)

def eligible_sql():
    return """ FROM td_auth.web_push_jobs j JOIN td_auth.web_push_devices d ON d.endpoint=j.endpoint
      JOIN td_auth.sessions s ON s.token_hash=d.session_hash AND s.account_id=d.account_id
      LEFT JOIN td_auth.notifications n ON n.id=j.notification_id
      LEFT JOIN td_auth.notification_preferences p ON p.account_id=d.account_id
      WHERE j.finished_at IS NULL AND j.attempts<3 AND j.created_at>now()-interval '10 minutes'
      AND s.expires_at>now() AND (j.notification_id IS NULL OR
        (n.account_id=d.account_id AND (n.kind='chat_message' OR n.read_at IS NULL)
        AND EXISTS(SELECT 1 FROM td_auth.memberships m WHERE m.group_id=n.group_id AND m.account_id=n.account_id)
        AND CASE WHEN n.kind='chat_message' THEN COALESCE(p.chat,true) ELSE COALESCE(p.schedule,true) END"""+DELIVERY_GUARD+"))"

def claim():
    with db() as c:
        c.execute("DELETE FROM td_auth.web_push_jobs WHERE created_at<now()-interval '10 minutes'")
        c.execute("""DELETE FROM td_auth.web_push_devices d USING td_auth.sessions s
          WHERE d.session_hash=s.token_hash AND s.expires_at<=now()""")
        row=c.execute("SELECT j.id"+eligible_sql()+" AND j.due_at<=now() ORDER BY j.due_at,j.id LIMIT 1 FOR UPDATE OF j SKIP LOCKED").fetchone()
        if not row:return None
        c.execute("UPDATE td_auth.web_push_jobs SET attempts=attempts+1,due_at=now()+interval '60 seconds' WHERE id=%s",(row["id"],))
        return row["id"]

def deliver(subscription,kind,job_id):
    path,_=key_material()
    body="Новое сообщение в TrenDay." if kind=="chat_message" else ("Тестовое уведомление TrenDay." if kind is None else ("Скоро тренировка в TrenDay." if kind=="session_reminder" else "Обновление расписания или заявок в TrenDay."))
    if kind=="requests_reminder":body="Не забудь подать заявку в TrenDay."
    if kind=="support_update":body="Новое событие технической поддержки TrenDay."
    tag=("td-support-" if kind=="support_update" else "td-")+str(job_id)
    with NoRedirectSession() as session:
        try:
            response=webpush(subscription_info=subscription,data=json.dumps({"title":"TrenDay","body":body,"tag":tag,**({"chatJob":job_id} if kind=="chat_message" else {})},ensure_ascii=False),
                vapid_private_key=str(path),vapid_claims={"sub":"https://trenday.ru"},ttl=60,timeout=8,
                headers={"Urgency":"high" if kind=="chat_message" else "normal"},requests_session=session)
            return response.status_code
        except WebPushException as exc:
            response=getattr(exc,"response",None)
            return response.status_code if response is not None else 0

def process_one(sender=deliver):
    job_id=claim()
    if job_id is None:return False
    # Revalidate after claim. The claim increments attempts, so permit attempt 3.
    with db() as c:
        row=c.execute("SELECT d.endpoint,d.session_hash,d.subscription,n.kind"+eligible_sql().replace("j.attempts<3","j.attempts<=3")+" AND j.id=%s",(job_id,)).fetchone()
    if not row:return True
    try:code=sender(row["subscription"],row["kind"],job_id)
    except Exception:code=0
    with db() as c:
        if code in (404,410):
            c.execute("DELETE FROM td_auth.web_push_devices WHERE endpoint=%s AND session_hash=%s",(row["endpoint"],row["session_hash"]))
        elif 200<=code<300 or (400<=code<500 and code!=429):
            c.execute("UPDATE td_auth.web_push_jobs SET finished_at=now() WHERE id=%s",(job_id,))
    # A provider acknowledgement is not proof of device receipt.
    LOG.info("Web push provider status=%s",code)
    return True

async def delivery_loop():
    while True:
        sent=False
        try:sent=await asyncio.to_thread(process_one)
        except asyncio.CancelledError:raise
        except Exception:LOG.warning("Web push queue temporarily unavailable")
        await asyncio.sleep(.05 if sent else 1)
