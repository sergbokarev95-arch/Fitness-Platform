"""Restricted synthetic-account pilot. Server-owned roles and cookie sessions."""
import hashlib
import hmac
import json
import re
import secrets
import threading
import time
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import JSONResponse

from backend.accounts_db import db
from backend.push_probe import valid_code

router = APIRouter(prefix="/api/accounts", include_in_schema=False)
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
    if request.headers.get("content-type", "").split(";")[0].strip().lower() != "application/json":
        fail(415, "Требуется JSON.")
    raw = bytearray()
    async for chunk in request.stream():
        if len(raw) + len(chunk) > 8192:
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


def account_of(c, request):
    token = request.cookies.get(COOKIE, "")
    if not TOKEN.fullmatch(token):
        fail(401, "Войди в аккаунт.")
    account = c.execute(
        """SELECT a.id,a.email,a.display_name,a.can_create_group
        FROM td_auth.sessions s JOIN td_auth.accounts a ON a.id=s.account_id
        WHERE s.token_hash=%s AND s.expires_at>now()""", (digest(token),)).fetchone()
    if account is None:
        fail(401, "Сессия истекла. Войди снова.")
    return account


def public_account(a):
    return {"id": str(a["id"]), "email": a["email"], "name": a["display_name"],
            "canCreateGroup": a["can_create_group"]}


def issue_session(c, account, request):
    token = secrets.token_urlsafe(32)
    previous = request.cookies.get(COOKIE, "")
    if TOKEN.fullmatch(previous):
        c.execute("DELETE FROM td_auth.sessions WHERE token_hash=%s", (digest(previous),))
    c.execute("DELETE FROM td_auth.sessions WHERE expires_at<=now()")
    c.execute("SELECT id FROM td_auth.accounts WHERE id=%s FOR UPDATE", (account["id"],))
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
    rate(("register:global", 30))
    code = data.get("testCode")
    if not isinstance(code, str) or not re.fullmatch(r"[a-fA-F0-9]{16}", code) or not valid_code(code):
        fail(403, "Нужен действующий тестовый код.")
    email = email_of(data.get("email"))
    name = text_of(data.get("name"), 60, "Укажи тестовое имя до 60 символов.")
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
        return issue_session(c, a, request)


@router.post("/login")
def login(request: Request, data: dict = Depends(json_body)):
    email = email_of(data.get("email"))
    password = password_of(data.get("password"))
    rate(("login:global", 60), ("login:" + digest(email), 8))
    with db() as c:
        a = c.execute("SELECT * FROM td_auth.accounts WHERE email=%s", (email,)).fetchone()
        if not password_matches(password, a["password_hash"] if a else None):
            fail(401, "Неверная почта или пароль.")
        return issue_session(c, a, request)


@router.post("/logout")
def logout(request: Request, data: dict = Depends(json_body)):
    token = request.cookies.get(COOKIE, "")
    if TOKEN.fullmatch(token):
        with db() as c:
            c.execute("DELETE FROM td_auth.sessions WHERE token_hash=%s", (digest(token),))
    response = reply({"ok": True})
    response.delete_cookie(COOKIE, secure=True, httponly=True, samesite="strict", path="/")
    return response


@router.get("/me")
def me(request: Request):
    with db() as c:
        a = account_of(c, request)
        groups = c.execute("""SELECT g.id,g.name,m.role FROM td_auth.memberships m
            JOIN td_auth.groups g ON g.id=m.group_id WHERE m.account_id=%s
            ORDER BY g.created_at,g.id""", (a["id"],)).fetchall()
        return reply({"account": public_account(a), "groups": [public_group(g) for g in groups]})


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


@router.get("/groups/{group_id}")
def group_detail(group_id: UUID, request: Request):
    with db() as c:
        a = account_of(c, request)
        g = member_group(c, a, group_id)
        result = {"group": public_group(g)}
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
            invites = c.execute("""SELECT id,expires_at FROM td_auth.invitations
                WHERE group_id=%s AND expires_at>now() AND used_at IS NULL AND revoked_at IS NULL
                ORDER BY created_at DESC""", (group_id,)).fetchall()
            result["invitations"] = [{"id":str(r["id"]),"expiresAt":r["expires_at"].isoformat()} for r in invites]
        return reply(result)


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


@router.post("/join")
def join_existing(request: Request, data: dict = Depends(json_body)):
    token = token_of(data.get("invite"))
    with db() as c:
        a = account_of(c, request)
        inv = invitation(c, token)
        join(c, a["id"], inv)
        return reply({"groupId":str(inv["group_id"])})
