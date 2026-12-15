"""Separate owner authentication and read-only technical overview. Disabled until provisioned."""
import base64
import hashlib
import hmac
import os
import re
import secrets
import threading
import time
from pathlib import Path
from fastapi import APIRouter, Depends, Request
from fastapi.responses import Response
from backend.accounts import fail,reply,json_body,rate,digest,TOKEN
from backend.accounts_db import db
from backend.version import VERSION

router=APIRouter(prefix="/api/owner",include_in_schema=False)
COOKIE="__Secure-trenday_owner"
SLOTS=threading.BoundedSemaphore(2)
ROUNDS=600000
STATIC=Path(__file__).resolve().parent.parent/"owner"
HEADERS={"Cache-Control":"no-store","X-Content-Type-Options":"nosniff","Referrer-Policy":"no-referrer",
    "Content-Security-Policy":"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"}

def configuration():
    encoded=os.environ.get("TRENDAY_OWNER_PASSWORD_HASH","")
    secret=os.environ.get("TRENDAY_OWNER_TOTP_SECRET","")
    try:
        if not re.fullmatch(r"[a-f0-9]{32}:[a-f0-9]{64}",encoded) or not re.fullmatch(r"[A-Z2-7]{32}",secret):raise ValueError()
        salt,expected=(bytes.fromhex(x) for x in encoded.split(":"))
        key=base64.b32decode(secret)
        return salt,expected,key,digest(encoded+":"+secret)
    except (ValueError,TypeError):
        fail(503,"Панель владельца не настроена.")

def totp(key,counter):
    mac=hmac.new(key,counter.to_bytes(8,"big"),hashlib.sha1).digest()
    offset=mac[-1]&15
    return str((int.from_bytes(mac[offset:offset+4],"big")&0x7fffffff)%1000000).zfill(6)

def owner_of(c,request):
    _,_,_,fingerprint=configuration()
    token=request.cookies.get(COOKIE,"")
    if not TOKEN.fullmatch(token):fail(401,"Войди в панель владельца.")
    row=c.execute("""SELECT GREATEST(0,FLOOR(EXTRACT(EPOCH FROM expires_at-now())))::integer AS seconds FROM td_auth.owner_sessions WHERE token_hash=%s AND config_hash=%s AND expires_at>now()""",
        (digest(token),fingerprint)).fetchone()
    if not row:fail(401,"Сессия владельца истекла.")
    return digest(token),row["seconds"]

@router.get("/")
def index():
    return Response((STATIC/"index.html").read_bytes(),media_type="text/html",headers=HEADERS)

@router.get("/owner.js")
def script():
    return Response((STATIC/"owner.js").read_bytes(),media_type="text/javascript",headers=HEADERS)

@router.get("/owner.css")
def style():
    return Response((STATIC/"owner.css").read_bytes(),media_type="text/css",headers=HEADERS)

@router.post("/login")
def login(request:Request,data:dict=Depends(json_body)):
    salt,expected,key,fingerprint=configuration()
    rate(("owner-login:global",10))
    password=data.get("password");code=data.get("code")
    if set(data)!={"password","code"} or not isinstance(password,str) or not 16<=len(password)<=128 or not isinstance(code,str) or not re.fullmatch(r"[0-9]{6}",code):
        fail(401,"Неверные данные входа.")
    try:raw=password.encode("utf-8")
    except UnicodeError:fail(401,"Неверные данные входа.")
    if not SLOTS.acquire(blocking=False):fail(429,"Повтори позже.")
    try:actual=hashlib.pbkdf2_hmac("sha256",raw,salt,ROUNDS)
    finally:SLOTS.release()
    now=int(time.time())//30
    matches=[i for i in (now-1,now,now+1) if hmac.compare_digest(totp(key,i),code)]
    if not hmac.compare_digest(actual,expected) or not matches:fail(401,"Неверные данные входа.")
    with db() as c:
        # A given or older TOTP counter cannot open another session; serialize across processes.
        accepted=c.execute("""INSERT INTO td_auth.owner_totp(config_hash,last_counter) VALUES (%s,%s)
          ON CONFLICT(config_hash) DO UPDATE SET last_counter=EXCLUDED.last_counter
          WHERE td_auth.owner_totp.last_counter<EXCLUDED.last_counter RETURNING last_counter""",(fingerprint,max(matches))).fetchone()
        if not accepted:fail(401,"Код уже использован. Дождись следующего кода.")
        c.execute("DELETE FROM td_auth.owner_sessions")
        token=secrets.token_urlsafe(32)
        c.execute("""INSERT INTO td_auth.owner_sessions(token_hash,config_hash,expires_at)
            VALUES (%s,%s,now()+interval '30 minutes')""",(digest(token),fingerprint))
        response=reply({"ok":True,"expiresIn":1800})
        response.set_cookie(COOKIE,token,max_age=1800,secure=True,httponly=True,samesite="strict",path="/api/owner/")
        return response

@router.post("/logout")
def logout(request:Request,data:dict=Depends(json_body)):
    with db() as c:
        token,_=owner_of(c,request)
        c.execute("DELETE FROM td_auth.owner_sessions WHERE token_hash=%s",(token,))
    response=reply({"ok":True})
    response.delete_cookie(COOKIE,path="/api/owner/",secure=True,httponly=True,samesite="strict")
    return response

@router.get("/overview")
def overview(request:Request):
    with db() as c:
        _,seconds=owner_of(c,request)
        row=c.execute("""SELECT
            (SELECT count(*) FROM td_auth.accounts) AS accounts,
            (SELECT count(*) FROM td_auth.accounts WHERE can_create_group) AS trainer_accounts,
            (SELECT count(*) FROM td_auth.accounts WHERE NOT can_create_group) AS client_accounts,
            (SELECT count(*) FROM td_auth.groups) AS groups,
            (SELECT count(*) FROM td_auth.sessions WHERE expires_at>now()) AS web_sessions,
            (SELECT count(*) FROM td_auth.native_sessions WHERE expires_at>now()) AS native_sessions,
            (SELECT count(*) FROM td_auth.web_push_devices) AS web_devices,
            (SELECT count(*) FROM td_auth.android_push_devices) AS android_devices,
            (SELECT count(*) FROM td_auth.web_push_jobs WHERE finished_at IS NULL) AS web_pending,
            (SELECT count(*) FROM td_auth.android_push_jobs WHERE finished_at IS NULL) AS android_pending
        """).fetchone()
        return reply({"version":VERSION,"api":"online","database":"connected","counts":dict(row),
            "pushDeliveryVerified":False,"backupStatus":"not_verified","sessionExpiresIn":seconds})

@router.get("/accounts")
def account_list(request:Request,after: str|None=None):
    from uuid import UUID
    try:cursor=UUID(after) if after is not None else None
    except (ValueError,TypeError):fail(400,"Некорректный курсор.")
    with db() as c:
        owner_of(c,request)
        rows=c.execute("""SELECT id,can_create_group,created_at FROM td_auth.accounts
            WHERE (%s::uuid IS NULL OR id>%s::uuid) ORDER BY id LIMIT 51""",(cursor,cursor)).fetchall()
        return reply({"accounts":[{"id":str(r["id"]),"type":"trainer" if r["can_create_group"] else "client",
             "createdAt":r["created_at"].isoformat()} for r in rows[:50]],
             "next":str(rows[49]["id"]) if len(rows)>50 else None})
