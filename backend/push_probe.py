"""Temporary, restricted Web Push probe. No persistent device registrations."""
import base64
import hashlib
import hmac
import json
import logging
import os
import re
import secrets
import tempfile
import threading
import time
from collections import deque
from pathlib import Path
from urllib.parse import urlsplit

import fcntl
import requests
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
from fastapi import APIRouter, BackgroundTasks, HTTPException, Request
from fastapi.responses import JSONResponse
from pywebpush import WebPushException, webpush

router = APIRouter(prefix="/api/push-test", include_in_schema=False)
LOG = logging.getLogger("trenday.push_test")
KEY_DIR = Path.home() / ".trenday-push"
# SHA-256 verifier of a random temporary test code, not the code itself.
CODE_HASH = "cfcb913f7165c6ec80ea292e87806b09df51e67da599f15880946e662edd1cc4"
CODE_EXPIRES = 1797724800  # 2026-12-20 00:00 UTC
ORIGINS = {"https://trenday.ru", "https://www.trenday.ru"}
DELAY = 15
LOCK = threading.Lock()
JOBS = {}
RECENT = deque()
MAX_REQUEST = 8192
HEADERS = {"Cache-Control": "no-store"}


def reply(body, status=200):
    return JSONResponse(body, status_code=status, headers=HEADERS)


def key_material(directory=None):
    """Keep the P-256 VAPID key across release directories and restarts."""
    directory = KEY_DIR if directory is None else Path(directory)
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    directory.chmod(0o700)
    path = directory / "vapid.pem"
    with (directory / "key.lock").open("a") as lockfile:
        os.chmod(lockfile.name, 0o600)
        fcntl.flock(lockfile, fcntl.LOCK_EX)
        if not path.exists():
            key = ec.generate_private_key(ec.SECP256R1())
            data = key.private_bytes(serialization.Encoding.PEM,
                                     serialization.PrivateFormat.TraditionalOpenSSL,
                                     serialization.NoEncryption())
            fd, temp = tempfile.mkstemp(dir=directory, prefix=".vapid-")
            try:
                with os.fdopen(fd, "wb") as stream:
                    stream.write(data)
                    stream.flush()
                    os.fsync(stream.fileno())
                os.replace(temp, path)
            finally:
                if os.path.exists(temp):
                    os.unlink(temp)
        path.chmod(0o600)
        key = serialization.load_pem_private_key(path.read_bytes(), password=None)
        if not isinstance(key, ec.EllipticCurvePrivateKey) or not isinstance(key.curve, ec.SECP256R1):
            raise ValueError("Invalid VAPID key")
        public = key.public_key().public_bytes(serialization.Encoding.X962,
                                               serialization.PublicFormat.UncompressedPoint)
    return path, base64.urlsafe_b64encode(public).decode().rstrip("=")


def valid_code(code):
    return (time.time() < CODE_EXPIRES and isinstance(code, str) and
            len(code) == 16 and hmac.compare_digest(
                hashlib.sha256(code.lower().encode()).hexdigest(), CODE_HASH))


def endpoint_allowed(endpoint):
    if not isinstance(endpoint, str) or not (20 <= len(endpoint) <= 2048):
        return False
    if not endpoint.isascii() or any(ord(c) <= 32 for c in endpoint):
        return False
    try:
        url = urlsplit(endpoint)
        host = url.hostname
        if url.scheme != "https" or not host or url.netloc != host or url.query or url.fragment:
            return False
        if not re.fullmatch(r"/[A-Za-z0-9._~+/:=-]+", url.path):
            return False
        if any(part in ("", ".", "..") for part in url.path[1:].split("/")):
            return False
        if host == "fcm.googleapis.com":
            return url.path.startswith(("/fcm/send/", "/wp/"))
        if host == "updates.push.services.mozilla.com":
            return url.path.startswith("/push/")
        return bool(re.fullmatch(r"[a-z0-9-]+(?:\.[a-z0-9-]+)*\.push\.apple\.com", host))
    except ValueError:
        return False


def decode_key(value, size):
    if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9_-]+={0,2}", value) or len(value) > 100:
        raise ValueError("Invalid key")
    data = base64.b64decode(value + "=" * (-len(value) % 4), altchars=b"-_", validate=True)
    if len(data) != size:
        raise ValueError("Invalid key size")
    return data


def subscription_of(value):
    if not isinstance(value, dict) or not endpoint_allowed(value.get("endpoint")):
        raise ValueError("Unsupported push endpoint")
    keys = value.get("keys")
    if not isinstance(keys, dict):
        raise ValueError("Invalid subscription")
    public = decode_key(keys.get("p256dh"), 65)
    ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), public)
    decode_key(keys.get("auth"), 16)
    return {"endpoint": value["endpoint"],
            "keys": {"p256dh": keys["p256dh"], "auth": keys["auth"]}}


class NoRedirectSession(requests.Session):
    def __init__(self):
        super().__init__()
        self.trust_env = False

    def request(self, method, url, **kwargs):
        if method.upper() != "POST" or not endpoint_allowed(url):
            raise ValueError("Unsupported push target")
        kwargs["allow_redirects"] = False
        return super().request(method, url, **kwargs)


def deliver(subscription, path):
    with NoRedirectSession() as session:
        response = webpush(
            subscription_info=subscription,
            data=json.dumps({"title": "TrenDay", "body": "Тестовое уведомление с сервера."}, ensure_ascii=False),
            vapid_private_key=str(path),
            vapid_claims={"sub": "https://trenday.ru"},
            ttl=120,
            timeout=10,
            headers={"Urgency": "high"},
            requests_session=session,
        )
        return response.status_code


def prune(now):
    for job_id in list(JOBS):
        if JOBS[job_id]["created"] < now - 600:
            del JOBS[job_id]
    while RECENT and RECENT[0] < now - 3600:
        RECENT.popleft()


def reserve(subscription):
    now = time.monotonic()
    fingerprint = hashlib.sha256(subscription["endpoint"].encode()).hexdigest()
    with LOCK:
        prune(now)
        if len(RECENT) >= 20 or sum(j["state"] == "queued" for j in JOBS.values()) >= 3:
            raise HTTPException(429, "Лимит тестовых отправок. Попробуй позже.")
        if any(j["fingerprint"] == fingerprint and j["created"] > now - 30 for j in JOBS.values()):
            raise HTTPException(429, "Повторная отправка доступна через 30 секунд.")
        job_id = secrets.token_urlsafe(24)
        JOBS[job_id] = {"created": now, "state": "queued", "fingerprint": fingerprint}
        RECENT.append(now)
        return job_id


def send_later(job_id, subscription, path):
    time.sleep(DELAY)
    state, code = "error", None
    try:
        code = deliver(subscription, path)
        if 200 <= code <= 202:
            state = "accepted"
    except WebPushException as exc:
        response = getattr(exc, "response", None)
        code = response.status_code if response is not None else None
    except Exception:
        # Never log raw subscription, secret, or exception body.
        pass
    with LOCK:
        if job_id in JOBS:
            JOBS[job_id].update(state=state, provider_status=code)
    LOG.info("Push probe %s provider_status=%s", state, code)


@router.get("/key")
def public_key():
    if time.time() >= CODE_EXPIRES:
        return reply({"detail": "Тест завершён."}, 410)
    try:
        _, key = key_material()
    except Exception:
        return reply({"detail": "Ключ уведомлений недоступен."}, 503)
    return reply({"publicKey": key, "delay": DELAY})


@router.post("/send")
async def queue_push(request: Request, background_tasks: BackgroundTasks):
    if request.headers.get("origin") not in ORIGINS:
        return reply({"detail": "Недопустимый источник."}, 403)
    if request.headers.get("content-type", "").split(";")[0].strip().lower() != "application/json":
        return reply({"detail": "Некорректный запрос."}, 415)
    body = bytearray()
    async for chunk in request.stream():
        if len(body) + len(chunk) > MAX_REQUEST:
            return reply({"detail": "Слишком большой запрос."}, 413)
        body.extend(chunk)
    try:
        data = json.loads(body)
        if not isinstance(data, dict):
            raise ValueError()
    except (ValueError, UnicodeError, RecursionError):
        return reply({"detail": "Некорректный запрос."}, 400)
    if not valid_code(data.get("code")):
        return reply({"detail": "Неверный или просроченный тестовый код."}, 403)
    try:
        subscription = subscription_of(data.get("subscription"))
    except ValueError:
        return reply({"detail": "Подписка или служба Push не поддерживается."}, 400)
    try:
        path, _ = key_material()
    except Exception:
        return reply({"detail": "Ключ уведомлений недоступен."}, 503)
    try:
        job_id = reserve(subscription)
    except HTTPException as exc:
        return reply({"detail": exc.detail}, exc.status_code)
    background_tasks.add_task(send_later, job_id, subscription, path)
    return reply({"id": job_id, "delay": DELAY, "state": "queued"}, 202)


@router.get("/status/{job_id}")
def job_status(job_id: str):
    with LOCK:
        prune(time.monotonic())
        job = JOBS.get(job_id)
        if not job:
            return reply({"detail": "Результат недоступен или истёк."}, 404)
        return reply({"state": job["state"], "provider_status": job.get("provider_status")})
