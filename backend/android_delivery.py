"""Optional FCM HTTP v1 delivery. No provider credentials in repository or API."""
import asyncio
import json
import logging
import re
import stat
from functools import lru_cache
from pathlib import Path
from uuid import uuid4

import requests
from google.oauth2 import service_account
from google.auth.transport.requests import Request as GoogleRequest
from fastapi import Depends, Request
from backend.accounts import native_router, account_of, native_json_body, native_token, digest, rate, fail, reply
from backend.accounts_db import db
from backend.reminders import DELIVERY_GUARD

LOG=logging.getLogger("trenday.android_delivery")
CONFIG_DIR=Path.home()/".trenday-fcm"
SCOPE="https://www.googleapis.com/auth/firebase.messaging"
TOKEN=re.compile(r"[A-Za-z0-9_.:\-]{20,4096}")
PROJECT=re.compile(r"[a-z][a-z0-9-]{4,29}")
OAUTH_URL="https://oauth2.googleapis.com/token"

@lru_cache(maxsize=2)
def _load_config(client_path,client_mtime,secret_path,secret_mtime):
    if stat.S_IMODE(Path(secret_path).stat().st_mode)&0o077:
        raise ValueError("Service account permissions")
    client=json.loads(Path(client_path).read_text())
    secret=json.loads(Path(secret_path).read_text())
    project=client["project_info"]["project_id"]
    sender=str(client["project_info"]["project_number"])
    app=next(c for c in client["client"] if c["client_info"]["android_client_info"]["package_name"]=="ru.trenday.app")
    app_id=app["client_info"]["mobilesdk_app_id"]
    api_key=app["api_key"][0]["current_key"]
    if not PROJECT.fullmatch(project) or not re.fullmatch(r"[0-9]{5,20}",sender):
        raise ValueError("Invalid project")
    if not re.fullmatch(r"1:"+sender+r":android:[0-9a-f]{8,128}",app_id):
        raise ValueError("Invalid app id")
    if not isinstance(api_key,str) or not re.fullmatch(r"AIza[A-Za-z0-9_-]{20,80}",api_key):
        raise ValueError("Invalid API key")
    if secret.get("type")!="service_account" or secret.get("project_id")!=project or secret.get("token_uri")!=OAUTH_URL:
        raise ValueError("Service account must match Firebase project")
    creds=service_account.Credentials.from_service_account_info(secret,scopes=[SCOPE])
    return {"projectId":project,"senderId":sender,"appId":app_id,"apiKey":api_key},creds

def config():
    try:
        client=CONFIG_DIR/"google-services.json";secret=CONFIG_DIR/"service-account.json"
        return _load_config(str(client),client.stat().st_mtime_ns,str(secret),secret.stat().st_mtime_ns)
    except Exception:
        # Never log file content, provider key, raw exception or path.
        return None

@native_router.get("/notifications/android-push")
def push_state(request:Request):
    with db() as c:
        a=account_of(c,request)
        row=c.execute("SELECT binding FROM td_auth.android_push_devices WHERE session_hash=%s AND account_id=%s",
                      (digest(native_token(request)),a["id"])).fetchone()
    cfg=config()
    return reply({"configured":bool(cfg),"registered":bool(row),
                  "binding":str(row["binding"]) if row else None,"config":cfg[0] if cfg else None})

@native_router.post("/notifications/android-push")
def register(request:Request,data:dict=Depends(native_json_body)):
    enabled=data.get("enabled")
    if type(enabled) is not bool:fail(400,"Проверь настройку устройства.")
    registration=data.get("registrationToken")
    if enabled and (not isinstance(registration,str) or not TOKEN.fullmatch(registration)):
        fail(400,"Некорректный токен устройства.")
    with db() as c:
        a=account_of(c,request);aid=a["id"];session=digest(native_token(request))
        if enabled and not config():fail(503,"Firebase ещё не настроен.")
        rate(("android-push:"+str(aid),30))
        if not c.execute("SELECT 1 FROM td_auth.native_sessions WHERE token_hash=%s AND account_id=%s AND expires_at>now() FOR UPDATE",(session,aid)).fetchone():
            fail(401,"Сессия истекла.")
        if not enabled:
            c.execute("DELETE FROM td_auth.android_push_devices WHERE session_hash=%s",(session,))
            return reply({"registered":False})
        existing=c.execute("SELECT session_hash,binding FROM td_auth.android_push_devices WHERE registration_token=%s FOR UPDATE",(registration,)).fetchone()
        if existing and existing["session_hash"]==session:
            return reply({"registered":True,"binding":str(existing["binding"])})
        if existing:
            # Rebind only on possession of the complete opaque registration token.
            # Queue and old binding never transfer between sessions.
            c.execute("DELETE FROM td_auth.android_push_devices WHERE registration_token=%s",(registration,))
        c.execute("DELETE FROM td_auth.android_push_devices WHERE session_hash=%s",(session,))
        binding=uuid4()
        c.execute("""INSERT INTO td_auth.android_push_devices(registration_token,session_hash,account_id,binding)
            VALUES (%s,%s,%s,%s) ON CONFLICT(registration_token) DO NOTHING""",(registration,session,aid,binding))
        if not c.execute("SELECT 1 FROM td_auth.android_push_devices WHERE registration_token=%s AND session_hash=%s",(registration,session)).fetchone():
            fail(409,"Повтори регистрацию устройства.")
        return reply({"registered":True,"binding":str(binding)})

@native_router.post("/notifications/android-push/test")
def test_push(request:Request,data:dict=Depends(native_json_body)):
    with db() as c:
        a=account_of(c,request)
        if not config():fail(503,"Firebase ещё не настроен.")
        rate(("android-push-test:"+str(a["id"]),3))
        row=c.execute("""INSERT INTO td_auth.android_push_jobs(registration_token,due_at)
          SELECT registration_token,now()+interval '15 seconds' FROM td_auth.android_push_devices
          WHERE session_hash=%s AND account_id=%s RETURNING id""",(digest(native_token(request)),a["id"])).fetchone()
        if not row:fail(409,"Сначала включи push на этом устройстве.")
        return reply({"queued":True,"delay":15},202)

def eligible_sql():
    return """ FROM td_auth.android_push_jobs j JOIN td_auth.android_push_devices d ON d.registration_token=j.registration_token
      JOIN td_auth.native_sessions s ON s.token_hash=d.session_hash AND s.account_id=d.account_id
      LEFT JOIN td_auth.notifications n ON n.id=j.notification_id
      LEFT JOIN td_auth.notification_preferences p ON p.account_id=d.account_id
      WHERE j.finished_at IS NULL AND j.attempts<3 AND j.created_at>now()-interval '10 minutes'
      AND s.expires_at>now() AND (j.notification_id IS NULL OR
        (n.account_id=d.account_id AND (n.kind='chat_message' OR n.read_at IS NULL)
        AND EXISTS(SELECT 1 FROM td_auth.memberships m WHERE m.group_id=n.group_id AND m.account_id=n.account_id)
        AND CASE WHEN n.kind='chat_message' THEN COALESCE(p.chat,true) ELSE COALESCE(p.schedule,true) END"""+DELIVERY_GUARD+"))"

def claim():
    with db() as c:
        c.execute("DELETE FROM td_auth.android_push_jobs WHERE created_at<now()-interval '10 minutes'")
        c.execute("""DELETE FROM td_auth.android_push_devices d USING td_auth.native_sessions s
          WHERE d.session_hash=s.token_hash AND s.expires_at<=now()""")
        row=c.execute("SELECT j.id"+eligible_sql()+" AND j.due_at<=now() ORDER BY j.due_at,j.id LIMIT 1 FOR UPDATE OF j SKIP LOCKED").fetchone()
        if not row:return None
        c.execute("UPDATE td_auth.android_push_jobs SET attempts=attempts+1,due_at=now()+interval '60 seconds' WHERE id=%s",(row["id"],))
        return row["id"]

class FcmSession(requests.Session):
    def __init__(self,project):
        super().__init__()
        self.trust_env=False
        self.allowed={OAUTH_URL,f"https://fcm.googleapis.com/v1/projects/{project}/messages:send"}
    def request(self,method,url,**kwargs):
        if method.upper()!="POST" or url not in self.allowed:raise ValueError("Unsupported FCM target")
        kwargs["allow_redirects"]=False;kwargs["timeout"]=(4,10)
        return super().request(method,url,**kwargs)

def deliver(registration,binding,kind,job_id):
    cfg=config()
    if not cfg:return 0,False
    client,creds=cfg;project=client["projectId"]
    category="support" if kind=="support_update" else ("chat" if kind=="chat_message" else ("test" if kind is None else "schedule"))
    # Data-only generic event, rendered locally only when binding still matches
    # the active opt-in session. No names, content, dates or account IDs.
    payload={"message":{"token":registration,
        "data":{"category":category,"kind":kind or "test","binding":str(binding),"job":str(job_id)},
        "android":{"priority":"HIGH","ttl":"60s"}}}
    with FcmSession(project) as session:
        if not creds.valid:creds.refresh(GoogleRequest(session=session))
        response=session.post(f"https://fcm.googleapis.com/v1/projects/{project}/messages:send",
            headers={"Authorization":"Bearer "+creds.token},json=payload)
        code=response.status_code
        unregistered=False
        if code==404:
            try:unregistered=any(d.get("errorCode")=="UNREGISTERED" for d in response.json().get("error",{}).get("details",[]))
            except Exception:pass
        return code,unregistered

def process_one(sender=deliver):
    if sender is deliver and not config():return False
    job_id=claim()
    if job_id is None:return False
    with db() as c:
        row=c.execute("SELECT d.registration_token,d.session_hash,d.binding,n.kind"+eligible_sql().replace("j.attempts<3","j.attempts<=3")+" AND j.id=%s",(job_id,)).fetchone()
    if not row:return True
    try:code,unregistered=sender(row["registration_token"],row["binding"],row["kind"],job_id)
    except Exception:code,unregistered=0,False
    with db() as c:
        if unregistered:
            c.execute("DELETE FROM td_auth.android_push_devices WHERE registration_token=%s AND binding=%s",(row["registration_token"],row["binding"]))
        elif 200<=code<300 or (400<=code<500 and code not in (401,403,429)):
            c.execute("UPDATE td_auth.android_push_jobs SET finished_at=now() WHERE id=%s",(job_id,))
    LOG.info("Android push provider status=%s",code)
    return True

async def android_delivery_loop():
    while True:
        sent=False
        try:sent=await asyncio.to_thread(process_one)
        except asyncio.CancelledError:raise
        except Exception:LOG.warning("Android push queue temporarily unavailable")
        await asyncio.sleep(.05 if sent else 1)
