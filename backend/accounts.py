"""Restricted synthetic-account pilot. Server-owned roles and cookie sessions."""
import base64
import binascii
import io
import hashlib
import hmac
import json
import re
import secrets
import threading
import time
from uuid import UUID, uuid4
from datetime import timedelta
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
from psycopg.types.json import Jsonb

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import JSONResponse

from backend.accounts_db import db
from backend.push_probe import valid_code

router = APIRouter(prefix="/api/accounts", include_in_schema=False)
native_router = APIRouter(prefix="/api/native/v1", include_in_schema=False)
COOKIE = "__Host-trenday_session"
ORIGINS = {"https://trenday.ru", "https://www.trenday.ru"}
TOKEN = re.compile(r"[A-Za-z0-9_-]{43}")
EMAIL = re.compile(r"[a-z0-9][a-z0-9._+-]{0,62}@[a-z0-9][a-z0-9.-]{0,95}\.test")
KDF_SLOTS = threading.BoundedSemaphore(2)
SESSION_SECONDS = 14 * 86400


def fail(status, message):
    raise HTTPException(status, message, headers={"Cache-Control": "no-store"})


def reply(data, status=200):
    return JSONResponse(data, status_code=status, headers={"Cache-Control": "no-store"})


async def json_body(request: Request):
    if request.headers.get("origin") not in ORIGINS:
        fail(403, "Недопустимый источник запроса.")
    return await read_json(request)


async def read_json(request: Request):
    if request.headers.get("content-type", "").split(";")[0].strip().lower() != "application/json":
        fail(415, "Требуется JSON.")
    limit = 720000 if request.url.path.endswith(("/chat/photo","/group-profile")) else 196608 if request.url.path.endswith("/programs") else 32768 if request.url.path.endswith(("/requests/submit","/training-templates")) else 8192
    raw = bytearray()
    async for chunk in request.stream():
        if len(raw) + len(chunk) > limit:
            fail(413, "Слишком большой запрос.")
        raw.extend(chunk)
    try:
        data = json.loads(raw)
        if not isinstance(data, dict):
            raise ValueError()
    except (ValueError, RecursionError):
        fail(400, "Некорректный запрос.")
    return data


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def email_of(value):
    if not isinstance(value, str) or len(value) > 160 or not EMAIL.fullmatch(value.strip().lower()):
        fail(400, "Пока доступны только тестовые адреса, например coach@example.test.")
    return value.strip().lower()


def text_of(value, limit, label):
    if not isinstance(value, str) or not (1 <= len(value.strip()) <= limit):
        fail(400, label)
    value = value.strip()
    if any(ord(c) < 32 or ord(c) == 127 or 0xD800 <= ord(c) <= 0xDFFF for c in value):
        fail(400, label)
    return value


def password_of(value):
    if not isinstance(value, str) or not (12 <= len(value) <= 128):
        fail(400, "Пароль: от 12 до 128 символов.")
    try:
        value.encode("utf-8")
    except UnicodeError:
        fail(400, "Некорректный пароль.")
    return value


def derive(password, salt):
    if not KDF_SLOTS.acquire(blocking=False):
        fail(429, "Слишком много попыток. Попробуй позже.")
    try:
        return hashlib.scrypt(password.encode(), salt=salt, n=32768, r=8, p=3,
                              dklen=32, maxmem=64 * 1024 * 1024)
    finally:
        KDF_SLOTS.release()


def password_hash(password):
    salt = secrets.token_bytes(16)
    return salt.hex() + ":" + derive(password, salt).hex()


def password_matches(password, stored):
    salt, expected = (bytes(16), bytes(32)) if stored is None else (
        bytes.fromhex(stored.split(":")[0]), bytes.fromhex(stored.split(":")[1]))
    actual = derive(password, salt)
    return hmac.compare_digest(actual, expected) and stored is not None


def rate(*buckets):
    # Fixed five-minute windows, persisted across process restarts. Global limits
    # intentionally conservative for this small pilot; revisit before public use.
    window = int(time.time()) // 300 * 300
    blocked = False
    with db() as c:
        c.execute("DELETE FROM td_auth.rate_limits WHERE window_start < %s", (window - 3600,))
        for key, limit in sorted(buckets):
            row = c.execute(
                """INSERT INTO td_auth.rate_limits(bucket, window_start, attempts)
                VALUES (%s,%s,1) ON CONFLICT(bucket,window_start)
                DO UPDATE SET attempts=LEAST(td_auth.rate_limits.attempts+1,1000000)
                RETURNING attempts""", (key, window)).fetchone()
            blocked |= row["attempts"] > limit
            if blocked:
                break
    if blocked:
        fail(429, "Слишком много попыток. Попробуй через несколько минут.")


def token_of(value):
    if not isinstance(value, str) or not TOKEN.fullmatch(value):
        fail(400, "Некорректное приглашение.")
    return value


def native_transport(request):
    # Native tokens are never accepted as cookies or on browser-origin requests.
    if "origin" in request.headers or "cookie" in request.headers:
        fail(403, "Недопустимый источник запроса.")


def native_token(request):
    native_transport(request)
    headers = request.headers.getlist("authorization")
    if len(headers) != 1 or not headers[0].startswith("Bearer "):
        fail(401, "Войди в аккаунт.")
    token = headers[0][7:]
    if not TOKEN.fullmatch(token):
        fail(401, "Войди в аккаунт.")
    return token


def native_account_of(c, request):
    token = native_token(request)
    account = c.execute("""SELECT a.id,a.email,a.display_name,a.can_create_group
        FROM td_auth.native_sessions s JOIN td_auth.accounts a ON a.id=s.account_id
        WHERE s.token_hash=%s AND s.expires_at>now() AND NOT a.blocked""", (digest(token),)).fetchone()
    if account is None:
        fail(401, "Сессия истекла. Войди снова.")
    return account


def account_of(c, request):
    # Explicit native routes reuse the very same membership/role checks.
    # Existing web endpoints still use cookie sessions only.
    if request.url.path.startswith("/api/native/v1/"):
        return native_account_of(c, request)
    token = request.cookies.get(COOKIE, "")
    if not TOKEN.fullmatch(token):
        fail(401, "Войди в аккаунт.")
    account = c.execute(
        """SELECT a.id,a.email,a.display_name,a.can_create_group
        FROM td_auth.sessions s JOIN td_auth.accounts a ON a.id=s.account_id
        WHERE s.token_hash=%s AND s.expires_at>now() AND NOT a.blocked""", (digest(token),)).fetchone()
    if account is None:
        fail(401, "Сессия истекла. Войди снова.")
    return account


def public_account(a):
    return {"id": str(a["id"]), "email": a["email"], "name": a["display_name"],
            "canCreateGroup": a["can_create_group"]}


def require_active_account(c, aid):
    # Serialize session issuance against owner access changes on the account row.
    row=c.execute("SELECT blocked FROM td_auth.accounts WHERE id=%s FOR UPDATE",(aid,)).fetchone()
    if not row or row["blocked"]:
        fail(401,"Доступ к аккаунту ограничен.")


def issue_session(c, account, request):
    require_active_account(c, account["id"])
    token = secrets.token_urlsafe(32)
    previous = request.cookies.get(COOKIE, "")
    if TOKEN.fullmatch(previous):
        c.execute("DELETE FROM td_auth.sessions WHERE token_hash=%s", (digest(previous),))
    c.execute("DELETE FROM td_auth.sessions WHERE expires_at<=now()")
    # Keep at most five sessions per test account, including the new one.
    c.execute("""DELETE FROM td_auth.sessions WHERE token_hash IN (
        SELECT token_hash FROM td_auth.sessions WHERE account_id=%s
        ORDER BY expires_at DESC OFFSET 4)""", (account["id"],))
    c.execute("INSERT INTO td_auth.sessions VALUES (%s,%s,now()+interval '14 days')",
              (digest(token), account["id"]))
    response = reply({"account": public_account(account)})
    response.set_cookie(COOKIE, token, max_age=SESSION_SECONDS, secure=True,
                        httponly=True, samesite="strict", path="/")
    return response


def invitation(c, token):
    row = c.execute(
        """SELECT i.id,i.group_id FROM td_auth.invitations i
        WHERE i.token_hash=%s AND i.expires_at>now()
        AND i.used_at IS NULL AND i.revoked_at IS NULL FOR UPDATE""",
        (digest(token),)).fetchone()
    if not row:
        fail(400, "Приглашение недействительно, использовано или истекло.")
    return row


def join(c, account_id, invite):
    c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE", (invite["group_id"],))
    inactive = c.execute("SELECT status FROM td_auth.inactive_members WHERE group_id=%s AND account_id=%s",
                         (invite["group_id"], account_id)).fetchone()
    if inactive and inactive["status"] == "blocked":
        fail(403, "Доступ к этой группе заблокирован тренером.")
    row = c.execute("""INSERT INTO td_auth.memberships VALUES (%s,%s,'client')
        ON CONFLICT(group_id,account_id) DO NOTHING RETURNING account_id""",
        (invite["group_id"], account_id)).fetchone()
    if not row:
        fail(409, "Ты уже состоишь в этой группе.")
    c.execute("DELETE FROM td_auth.inactive_members WHERE group_id=%s AND account_id=%s",
              (invite["group_id"], account_id))
    c.execute("UPDATE td_auth.invitations SET used_at=now() WHERE id=%s", (invite["id"],))


def member_group(c, account, group_id, trainer_only=False):
    row = c.execute("""SELECT g.id,g.name,m.role FROM td_auth.groups g
        JOIN td_auth.memberships m ON m.group_id=g.id
        WHERE g.id=%s AND m.account_id=%s""", (group_id, account["id"])).fetchone()
    if row is None or (trainer_only and row["role"] != "trainer"):
        fail(404, "Группа не найдена.")
    return row


def public_group(row):
    return {"id": str(row["id"]), "name": row["name"], "role": row["role"]}


@router.post("/register")
def register(request: Request, data: dict = Depends(json_body)):
    return register_account(request, data, issue_session)


def register_account(request, data, session_issuer):
    rate(("register:global", 30))
    code = data.get("testCode")
    if not isinstance(code, str) or not re.fullmatch(r"[a-fA-F0-9]{16}", code) or not valid_code(code):
        fail(403, "Нужен действующий тестовый код.")
    email = email_of(data.get("email"))
    name = text_of(data.get("name"), 60, "Укажи ФИО до 60 символов.")
    password = password_of(data.get("password"))
    kind = data.get("kind")
    if kind not in ("trainer", "client"):
        fail(400, "Выбери роль тренера или клиента.")
    invite_token = token_of(data.get("invite")) if kind == "client" else None
    hashed = password_hash(password)
    with db() as c:
        c.execute("SELECT pg_advisory_xact_lock(847120702)")
        if c.execute("SELECT count(*) AS n FROM td_auth.accounts").fetchone()["n"] >= 100:
            fail(429, "Лимит тестовых аккаунтов достигнут.")
        inv = invitation(c, invite_token) if invite_token else None
        a = c.execute("""INSERT INTO td_auth.accounts(id,email,display_name,password_hash,can_create_group)
            VALUES (%s,%s,%s,%s,%s) ON CONFLICT(email) DO NOTHING
            RETURNING id,email,display_name,can_create_group""",
            (uuid4(), email, name, hashed, kind == "trainer")).fetchone()
        if not a:
            fail(409, "Аккаунт уже существует. Войди в него.")
        if inv:
            join(c, a["id"], inv)
        return session_issuer(c, a, request)


def login_fields(data):
    email = email_of(data.get("email"))
    password = password_of(data.get("password"))
    rate(("login:global", 60), ("login:" + digest(email), 8))
    return email, password


def verified_account(c, email, password):
    a = c.execute("SELECT * FROM td_auth.accounts WHERE email=%s FOR UPDATE", (email,)).fetchone()
    if not password_matches(password, a["password_hash"] if a else None):
        fail(401, "Неверная почта или пароль.")
    return a


@router.post("/login")
def login(request: Request, data: dict = Depends(json_body)):
    email, password = login_fields(data)
    with db() as c:
        return issue_session(c, verified_account(c, email, password), request)


async def native_json_body(request: Request):
    native_transport(request)
    return await read_json(request)


@native_router.post("/login")
def native_login(request: Request, data: dict = Depends(native_json_body)):
    # Password re-authentication creates a fresh opaque session; no web cookies.
    email, password = login_fields(data)
    previous = native_token(request) if "authorization" in request.headers else None
    with db() as c:
        a = verified_account(c, email, password)
        return issue_native_session(c, a, request, previous)


def issue_native_session(c, a, request, previous=None):
    require_active_account(c, a["id"])
    if previous:
        c.execute("DELETE FROM td_auth.native_sessions WHERE token_hash=%s AND account_id=%s",
                  (digest(previous), a["id"]))
    c.execute("DELETE FROM td_auth.native_sessions WHERE expires_at<=now()")
    c.execute("""DELETE FROM td_auth.native_sessions WHERE token_hash IN (
        SELECT token_hash FROM td_auth.native_sessions WHERE account_id=%s
        ORDER BY expires_at DESC,token_hash OFFSET 4)""", (a["id"],))
    token = secrets.token_urlsafe(32)
    c.execute("INSERT INTO td_auth.native_sessions VALUES (%s,%s,now()+make_interval(secs => %s))",
              (digest(token), a["id"], SESSION_SECONDS))
    return reply({"accessToken": token, "expiresIn": SESSION_SECONDS,
                  "account": public_account(a)})


@native_router.post("/register")
def native_register(request: Request, data: dict = Depends(native_json_body)):
    return register_account(request, data, issue_native_session)


@native_router.post("/logout")
def native_logout(request: Request, data: dict = Depends(native_json_body)):
    token = native_token(request)
    with db() as c:
        c.execute("DELETE FROM td_auth.native_sessions WHERE token_hash=%s", (digest(token),))
    return reply({"ok": True})


@router.post("/logout")
def logout(request: Request, data: dict = Depends(json_body)):
    token = request.cookies.get(COOKIE, "")
    if TOKEN.fullmatch(token):
        with db() as c:
            c.execute("DELETE FROM td_auth.sessions WHERE token_hash=%s", (digest(token),))
    response = reply({"ok": True})
    response.delete_cookie(COOKIE, secure=True, httponly=True, samesite="strict", path="/")
    return response


@native_router.post("/recovery/create")
def native_recovery_create(request: Request, data: dict = Depends(native_json_body)):
    return recovery_create(request,data)


@router.post("/recovery/create")
def recovery_create(request: Request, data: dict = Depends(json_body)):
    if set(data)!={"password"}:fail(400,"Некорректный запрос.")
    password=password_of(data["password"])
    with db() as c:
        a=account_of(c,request)
        rate(("recovery-create:"+str(a["id"]),5),("recovery-create:global",30))
        row=c.execute("SELECT password_hash,blocked FROM td_auth.accounts WHERE id=%s FOR UPDATE",(a["id"],)).fetchone()
        # Check the session again after locking, including concurrent resets.
        account_of(c,request)
        if not row or row["blocked"] or not password_matches(password,row["password_hash"]):
            fail(400,"Неверный текущий пароль.")
        code=secrets.token_urlsafe(32)
        c.execute("""INSERT INTO td_auth.account_recovery(account_id,code_hash) VALUES (%s,%s)
            ON CONFLICT(account_id) DO UPDATE SET code_hash=EXCLUDED.code_hash,created_at=now()""",(a["id"],digest(code)))
        return reply({"code":code})


@native_router.post("/recovery/reset")
def native_recovery_reset(request: Request, data: dict = Depends(native_json_body)):
    return recovery_reset(request,data)


@router.post("/recovery/reset")
def recovery_reset(request: Request, data: dict = Depends(json_body)):
    if set(data)!={"email","code","password"}:fail(400,"Некорректный запрос.")
    email=email_of(data["email"])
    password=password_of(data["password"])
    code=data["code"]
    rate(("recovery-reset:global",40),("recovery-reset:"+digest(email),5))
    if not isinstance(code,str) or not TOKEN.fullmatch(code):
        fail(400,"Неверный код восстановления или данные аккаунта.")
    with db() as c:
        row=c.execute("SELECT id,blocked FROM td_auth.accounts WHERE email=%s FOR UPDATE",(email,)).fetchone()
        record=c.execute("SELECT code_hash FROM td_auth.account_recovery WHERE account_id=%s",(row["id"],)).fetchone() if row else None
        expected=record["code_hash"] if record else "0"*64
        valid=hmac.compare_digest(digest(code),expected)
        if not row or row["blocked"] or not record or not valid:
            fail(400,"Неверный код восстановления или данные аккаунта.")
        hashed=password_hash(password)
        c.execute("UPDATE td_auth.accounts SET password_hash=%s WHERE id=%s",(hashed,row["id"]))
        c.execute("DELETE FROM td_auth.account_recovery WHERE account_id=%s",(row["id"],))
        c.execute("DELETE FROM td_auth.sessions WHERE account_id=%s",(row["id"],))
        c.execute("DELETE FROM td_auth.native_sessions WHERE account_id=%s",(row["id"],))
        return reply({"ok":True})


@native_router.post("/me/name")
def native_update_name(request:Request,data:dict=Depends(native_json_body)):
    return update_name(request,data)


@router.post("/me/name")
def update_name(request:Request,data:dict=Depends(json_body)):
    if set(data)!={"name"}:fail(400,"Можно изменить только своё ФИО.")
    name=" ".join(text_of(data["name"],60,"ФИО — до 60 символов.").split())
    if len(name.split())<2:fail(400,"Укажи фамилию и имя.")
    with db() as c:
        a=account_of(c,request)
        rate(("account-name:"+str(a["id"]),10))
        c.execute("UPDATE td_auth.accounts SET display_name=%s WHERE id=%s",(name,a["id"]))
        # A previous group must not learn a former member's new name.
        from backend.chat import bump_chat
        for row in c.execute("SELECT group_id FROM td_auth.memberships WHERE account_id=%s ORDER BY group_id",(a["id"],)).fetchall():
            bump_chat(c,row["group_id"])
        return reply({"account":public_account({**a,"display_name":name})})


@native_router.get("/me")
@router.get("/me")
def me(request: Request):
    with db() as c:
        a = account_of(c, request)
        groups = c.execute("""SELECT g.id,g.name,m.role FROM td_auth.memberships m
            JOIN td_auth.groups g ON g.id=m.group_id WHERE m.account_id=%s
            ORDER BY g.created_at,g.id""", (a["id"],)).fetchall()
        return reply({"account": public_account(a), "groups": [public_group(g) for g in groups]})


@native_router.post("/groups")
def native_create_group(request: Request, data: dict = Depends(native_json_body)):
    return create_group(request, data)


@router.post("/groups")
def create_group(request: Request, data: dict = Depends(json_body)):
    name = text_of(data.get("name"), 80, "Укажи тестовое название до 80 символов.")
    with db() as c:
        a = account_of(c, request)
        if not a["can_create_group"]:
            fail(403, "Создавать группы может только тренер.")
        c.execute("SELECT id FROM td_auth.accounts WHERE id=%s FOR UPDATE", (a["id"],))
        if c.execute("SELECT count(*) AS n FROM td_auth.groups WHERE owner_id=%s",
                     (a["id"],)).fetchone()["n"] >= 20:
            fail(429, "Лимит тестовых групп достигнут.")
        gid = uuid4()
        c.execute("INSERT INTO td_auth.groups(id,name,owner_id) VALUES (%s,%s,%s)", (gid,name,a["id"]))
        c.execute("INSERT INTO td_auth.memberships VALUES (%s,%s,'trainer')", (gid,a["id"]))
        return reply({"group": public_group({"id":gid,"name":name,"role":"trainer"})}, 201)


def group_profile(c,group_id):
    row=c.execute("SELECT revision,gym,address,logo FROM td_auth.group_profiles WHERE group_id=%s",(group_id,)).fetchone()
    if row is None:return None
    return {"revision":row["revision"],"gym":row["gym"],"address":row["address"],
            "logo":base64.b64encode(row["logo"]).decode("ascii") if row["logo"] is not None else None}


def optional_group_text(value,limit,label):
    if isinstance(value,str) and not value.strip():return ""
    return text_of(value,limit,label)


def normalize_group_logo(encoded):
    """Bounded PNG/JPEG input, metadata-free resized PNG output, transparency preserved."""
    from PIL import Image,ImageOps
    if not isinstance(encoded,str) or not 1<=len(encoded)<=699052:
        fail(400,"Выбери логотип PNG или JPEG размером до 512 КБ после обработки.")
    try:raw=base64.b64decode(encoded,validate=True)
    except (ValueError,binascii.Error):fail(400,"Некорректный файл логотипа.")
    if not 1<=len(raw)<=524288:fail(400,"Логотип слишком большой.")
    try:
        with Image.open(io.BytesIO(raw)) as im:
            if im.format not in ("PNG","JPEG") or getattr(im,"n_frames",1)!=1 or not 1<=im.width<=2048 or not 1<=im.height<=2048:
                fail(400,"Нужен обычный PNG или JPEG до 2048 × 2048.")
            im=ImageOps.exif_transpose(im).convert("RGBA")
            im.thumbnail((256,256),Image.Resampling.LANCZOS)
            clean=Image.new("RGBA",im.size)
            clean.paste(im)
            for size in (256,192,128):
                clean.thumbnail((size,size),Image.Resampling.LANCZOS)
                out=io.BytesIO()
                clean.save(out,format="PNG",optimize=True)
                if out.tell()<=131072:return out.getvalue()
    except (OSError,ValueError,Image.DecompressionBombError):
        fail(400,"Не удалось прочитать логотип. Выбери PNG или JPEG.")
    fail(400,"Не удалось уменьшить логотип.")


@native_router.post("/groups/{group_id}/group-profile")
def native_update_group_profile(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return update_group_profile(group_id,request,data)


@router.post("/groups/{group_id}/group-profile")
def update_group_profile(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    revision=data.get("revision")
    if type(revision) is not int or not 0<=revision<2147483647:fail(400,"Проверь версию данных группы.")
    gym=optional_group_text(data.get("gym"),100,"Название зала — до 100 символов.")
    address=optional_group_text(data.get("address"),240,"Адрес — до 240 символов.")
    with db() as c:
        a=account_of(c,request)
        member_group(c,a,group_id,True)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE",(group_id,))
        member_group(c,a,group_id,True)
        rate(("group-profile:"+str(a["id"]),30))
        old=c.execute("SELECT revision,logo FROM td_auth.group_profiles WHERE group_id=%s",(group_id,)).fetchone()
        if revision!=(old["revision"] if old else 0):fail(409,"Данные группы изменились. Открой настройки заново.")
        logo=old["logo"] if old else None
        if "logo" in data:logo=None if data["logo"] is None else normalize_group_logo(data["logo"])
        c.execute("""INSERT INTO td_auth.group_profiles(group_id,revision,gym,address,logo) VALUES (%s,%s,%s,%s,%s)
            ON CONFLICT(group_id) DO UPDATE SET revision=EXCLUDED.revision,gym=EXCLUDED.gym,address=EXCLUDED.address,
            logo=EXCLUDED.logo,updated_at=now()""",(group_id,revision+1,gym,address,logo))
        return reply({"profile":group_profile(c,group_id)})


@native_router.get("/groups/{group_id}")
@router.get("/groups/{group_id}")
def group_detail(group_id: UUID, request: Request):
    with db() as c:
        a = account_of(c, request)
        from backend.requests import lock_group
        g = lock_group(c,group_id,a)
        result = {"group": public_group(g)}
        profile=group_profile(c,group_id)
        if profile is not None:result["profile"]=profile
        if g["role"] == "trainer":
            rows = c.execute("""SELECT a.id,a.display_name,m.role FROM td_auth.memberships m
                JOIN td_auth.accounts a ON a.id=m.account_id WHERE m.group_id=%s
                ORDER BY m.role DESC,a.display_name,a.id""", (group_id,)).fetchall()
            result["members"] = [{"id":str(r["id"]),"name":r["display_name"],"role":r["role"],"status":"active"} for r in rows]
            inactive = c.execute("""SELECT a.id,a.display_name,i.status FROM td_auth.inactive_members i
                JOIN td_auth.accounts a ON a.id=i.account_id
                WHERE i.group_id=%s AND NOT EXISTS (SELECT 1 FROM td_auth.memberships m
                  WHERE m.group_id=i.group_id AND m.account_id=i.account_id)
                ORDER BY a.display_name,a.id""", (group_id,)).fetchall()
            result["members"] += [{"id":str(r["id"]),"name":r["display_name"],"role":"client","status":r["status"]} for r in inactive]
            settings = c.execute("SELECT settings FROM td_auth.group_work_settings WHERE group_id=%s",
                                 (group_id,)).fetchone()
            result["workSettings"] = settings["settings"] if settings else None
            from backend.tariffs import current_tariff
            result["tariff"] = current_tariff(c,group_id)
            invites = c.execute("""SELECT id,expires_at FROM td_auth.invitations
                WHERE group_id=%s AND expires_at>now() AND used_at IS NULL AND revoked_at IS NULL
                ORDER BY created_at DESC""", (group_id,)).fetchall()
            result["invitations"] = [{"id":str(r["id"]),"expiresAt":r["expires_at"].isoformat()} for r in invites]
        return reply(result)


@native_router.post("/groups/{group_id}/invitations")
def native_make_invitation(group_id: UUID, request: Request, data: dict = Depends(native_json_body)):
    return make_invitation(group_id, request, data)


@router.post("/groups/{group_id}/invitations")
def make_invitation(group_id: UUID, request: Request, data: dict = Depends(json_body)):
    with db() as c:
        a = account_of(c, request)
        member_group(c, a, group_id, True)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE", (group_id,))
        if c.execute("""SELECT count(*) AS n FROM td_auth.invitations WHERE group_id=%s
            AND created_at>now()-interval '1 day'""", (group_id,)).fetchone()["n"] >= 30:
            fail(429, "Лимит приглашений на сегодня.")
        token = secrets.token_urlsafe(32)
        row = c.execute("""INSERT INTO td_auth.invitations(id,group_id,token_hash,expires_at)
            VALUES (%s,%s,%s,now()+interval '7 days') RETURNING id,expires_at""",
            (uuid4(),group_id,digest(token))).fetchone()
        return reply({"id":str(row["id"]),"token":token,"expiresAt":row["expires_at"].isoformat()}, 201)


@native_router.post("/groups/{group_id}/invitations/{invite_id}/revoke")
def native_revoke(group_id: UUID, invite_id: UUID, request: Request, data: dict = Depends(native_json_body)):
    return revoke(group_id, invite_id, request, data)


@router.post("/groups/{group_id}/invitations/{invite_id}/revoke")
def revoke(group_id: UUID, invite_id: UUID, request: Request, data: dict = Depends(json_body)):
    with db() as c:
        a = account_of(c, request)
        member_group(c, a, group_id, True)
        row = c.execute("""UPDATE td_auth.invitations SET revoked_at=now()
            WHERE id=%s AND group_id=%s AND used_at IS NULL AND revoked_at IS NULL
            RETURNING id""", (invite_id,group_id)).fetchone()
        if not row:
            fail(404, "Активное приглашение не найдено.")
        return reply({"ok": True})


@native_router.post("/join")
def native_join_existing(request: Request, data: dict = Depends(native_json_body)):
    return join_existing(request, data)


@router.post("/join")
def join_existing(request: Request, data: dict = Depends(json_body)):
    token = token_of(data.get("invite"))
    with db() as c:
        a = account_of(c, request)
        inv = invitation(c, token)
        join(c, a["id"], inv)
        return reply({"groupId":str(inv["group_id"])})



@native_router.post("/groups/{group_id}/rename")
def native_rename_group(group_id: UUID, request: Request, data: dict = Depends(native_json_body)):
    return rename_group(group_id, request, data)


@router.post("/groups/{group_id}/rename")
def rename_group(group_id: UUID, request: Request, data: dict = Depends(json_body)):
    name = text_of(data.get("name"), 80, "Укажи название до 80 символов.")
    with db() as c:
        a = account_of(c, request)
        member_group(c, a, group_id, True)
        c.execute("UPDATE td_auth.groups SET name=%s WHERE id=%s", (name,group_id))
        return reply({"ok": True})


@native_router.post("/groups/{group_id}/members/{member_id}/status")
def native_change_member_status(group_id: UUID, member_id: UUID, request: Request, data: dict = Depends(native_json_body)):
    return change_member_status(group_id, member_id, request, data)


@router.post("/groups/{group_id}/members/{member_id}/status")
def change_member_status(group_id: UUID, member_id: UUID, request: Request, data: dict = Depends(json_body)):
    action = data.get("action")
    if action not in ("block","remove","unblock"):
        fail(400, "Неизвестное действие.")
    with db() as c:
        a = account_of(c, request)
        member_group(c, a, group_id, True)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE", (group_id,))
        active = c.execute("SELECT role FROM td_auth.memberships WHERE group_id=%s AND account_id=%s",
                           (group_id,member_id)).fetchone()
        inactive = c.execute("SELECT status FROM td_auth.inactive_members WHERE group_id=%s AND account_id=%s",
                             (group_id,member_id)).fetchone()
        if active and active["role"] != "client":
            fail(403, "Нельзя изменить статус тренера.")
        if not active and not inactive:
            fail(404, "Участник не найден.")
        if action == "unblock":
            if not inactive or inactive["status"] != "blocked" or active:
                fail(409, "Участник не заблокирован.")
            c.execute("DELETE FROM td_auth.inactive_members WHERE group_id=%s AND account_id=%s",
                      (group_id,member_id))
            c.execute("INSERT INTO td_auth.memberships VALUES (%s,%s,'client')", (group_id,member_id))
        else:
            if action == "remove" and not active:
                fail(409, "Сначала разблокируй участника.")
            status = "blocked" if action == "block" else "removed"
            c.execute("""INSERT INTO td_auth.inactive_members(group_id,account_id,status)
                VALUES (%s,%s,%s) ON CONFLICT(group_id,account_id)
                DO UPDATE SET status=EXCLUDED.status,changed_at=now()""", (group_id,member_id,status))
            c.execute("DELETE FROM td_auth.memberships WHERE group_id=%s AND account_id=%s",
                      (group_id,member_id))
        return reply({"ok":True})


def minutes(value):
    if not isinstance(value, str) or not re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", value):
        fail(400, "Укажи время в формате ЧЧ:ММ.")
    h,m = map(int,value.split(":"))
    return h*60+m


def integer(value, low, high, label):
    if type(value) is not int or not low <= value <= high:
        fail(400, label)
    return value


def validate_work_settings(data):
    tz = data.get("timezone")
    if not isinstance(tz,str) or len(tz)>80 or (tz!="UTC" and "/" not in tz) or tz.startswith(("posix/","right/")):
        fail(400, "Укажи часовой пояс, например Asia/Vladivostok.")
    try:
        ZoneInfo(tz)
    except (ZoneInfoNotFoundError,ValueError):
        fail(400, "Неизвестный часовой пояс.")
    duration = integer(data.get("duration"), 15, 180, "Продолжительность: 15–180 минут.")
    step = integer(data.get("step"), 5, 120, "Шаг начала: 5–120 минут.")
    days = data.get("days")
    if not isinstance(days,list) or len(days)!=7:
        fail(400, "Нужны настройки всех семи дней.")
    clean = []
    for day in days:
        if not isinstance(day,dict) or type(day.get("enabled")) is not bool:
            fail(400, "Некорректный рабочий день.")
        if not day["enabled"]:
            clean.append({"enabled":False})
            continue
        start,end = minutes(day.get("start")),minutes(day.get("end"))
        if end-start < duration:
            fail(400, "Рабочий день должен вмещать хотя бы одно занятие.")
        intervals = day.get("breaks",[])
        if not isinstance(intervals,list) or len(intervals)>6:
            fail(400, "Некорректные перерывы.")
        breaks = []
        for interval in intervals:
            if not isinstance(interval,dict):
                fail(400, "Некорректный перерыв.")
            s,e = minutes(interval.get("start")),minutes(interval.get("end"))
            if not start<=s<e<=end:
                fail(400, "Перерыв должен находиться внутри рабочего дня.")
            breaks.append((s,e,interval["start"],interval["end"]))
        breaks.sort()
        if any(breaks[i][0]<breaks[i-1][1] for i in range(1,len(breaks))):
            fail(400, "Перерывы пересекаются.")
        if not any(all(t+duration<=s or t>=e for s,e,_,_ in breaks)
                   for t in range(start,end-duration+1,step)):
            fail(400, "После учёта перерывов не осталось доступных занятий.")
        clean.append({"enabled":True,"start":day["start"],"end":day["end"],
                      "breaks":[{"start":s,"end":e} for _,_,s,e in breaks]})
    if not any(day["enabled"] for day in clean):
        fail(400, "Выбери хотя бы один рабочий день.")
    return {"timezone":tz,"duration":duration,"step":step,"days":clean}


def ensure_no_open_requests(c, group_id, day=None):
    rows = c.execute("""SELECT week FROM td_auth.request_weeks
        WHERE group_id=%s AND closed_at IS NULL
          AND week+6 >= (CURRENT_TIMESTAMP AT TIME ZONE (snapshot->>'timezone'))::date""",
        (group_id,)).fetchall()
    if any(day is None or r["week"] <= day <= r["week"] + timedelta(days=6)
           for r in rows):
        fail(409,"Сначала закрой открытый сбор заявок, чтобы не изменить уже предложенное время.")


@native_router.post("/groups/{group_id}/work-settings")
def native_save_work_settings(group_id: UUID, request: Request, data: dict = Depends(native_json_body)):
    return save_work_settings(group_id, request, data)


@router.post("/groups/{group_id}/work-settings")
def save_work_settings(group_id: UUID, request: Request, data: dict = Depends(json_body)):
    with db() as c:
        a = account_of(c, request)
        member_group(c, a, group_id, True)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE", (group_id,))
        ensure_no_open_requests(c, group_id)
        settings = validate_work_settings(data)
        c.execute("""INSERT INTO td_auth.group_work_settings(group_id,settings)
            VALUES (%s,%s) ON CONFLICT(group_id)
            DO UPDATE SET settings=EXCLUDED.settings,updated_at=now()""",
            (group_id,Jsonb(settings)))
        return reply({"settings":settings})

