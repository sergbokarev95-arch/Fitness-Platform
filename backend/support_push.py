"""Isolated support outbox. The only provider payload is a generic notice."""
import asyncio
import logging
from backend.accounts_db import db
from backend import delivery, android_delivery

LOG = logging.getLogger("trenday.support_push")
KIND = "support_update"
# Only these internal constants are used as SQL identifiers.
PLATFORMS = {
    "web": ("endpoint", "sessions", "d.subscription"),
    "android": ("registration_token", "native_sessions", "d.binding"),
}


def enqueue(c, ticket_id, revision):
    """In the owner event transaction. Never enqueue trainer-authored events."""
    for platform, (key, sessions, _) in PLATFORMS.items():
        c.execute(f"""INSERT INTO td_auth.support_{platform}_push_jobs({key},ticket_id,revision)
            SELECT d.{key},e.ticket_id,e.revision
            FROM td_auth.support_events e
            JOIN td_auth.support_tickets t ON t.id=e.ticket_id
            JOIN td_auth.accounts a ON a.id=t.account_id
            JOIN td_auth.{platform}_push_devices d ON d.account_id=a.id
            JOIN td_auth.{sessions} s ON s.token_hash=d.session_hash AND s.account_id=d.account_id
            WHERE e.ticket_id=%s AND e.revision=%s AND e.actor='owner'
              AND a.can_create_group AND NOT a.blocked AND s.expires_at>now()
              AND e.revision>t.trainer_seen
            ON CONFLICT({key},ticket_id,revision) DO NOTHING""", (ticket_id, revision))


def eligible_sql(platform, final=False):
    key, sessions, _ = PLATFORMS[platform]
    attempts = "<=3" if final else "<3"
    return f""" FROM td_auth.support_{platform}_push_jobs j
        JOIN td_auth.{platform}_push_devices d ON d.{key}=j.{key}
        JOIN td_auth.{sessions} s ON s.token_hash=d.session_hash AND s.account_id=d.account_id
        JOIN td_auth.support_events e ON e.ticket_id=j.ticket_id AND e.revision=j.revision
        JOIN td_auth.support_tickets t ON t.id=e.ticket_id AND t.account_id=d.account_id
        JOIN td_auth.accounts a ON a.id=t.account_id
        WHERE j.finished_at IS NULL AND j.attempts{attempts}
          AND j.created_at>now()-interval '10 minutes' AND s.expires_at>now()
          AND a.can_create_group AND NOT a.blocked
          AND e.actor='owner' AND e.revision>t.trainer_seen"""


def claim(platform, available=True):
    table = "td_auth.support_" + platform + "_push_jobs"
    with db() as c:
        c.execute(f"DELETE FROM {table} WHERE created_at<now()-interval '10 minutes'")
        if not available:
            return None
        row = c.execute("SELECT j.id"+eligible_sql(platform)+
            " AND j.due_at<=now() ORDER BY j.due_at,j.id LIMIT 1 FOR UPDATE OF j SKIP LOCKED").fetchone()
        if not row:
            return None
        c.execute(f"UPDATE {table} SET attempts=attempts+1,due_at=now()+interval '60 seconds' WHERE id=%s", (row["id"],))
        return row["id"]


def process_one(platform, sender=None):
    key, _, extra = PLATFORMS[platform]
    if sender is None:
        sender = delivery.deliver if platform=="web" else android_delivery.deliver
    available = platform=="web" or sender is not android_delivery.deliver or bool(android_delivery.config())
    job_id = claim(platform, available)
    if job_id is None:
        return False
    table = "td_auth.support_" + platform + "_push_jobs"
    with db() as c:
        row = c.execute(f"SELECT d.{key},d.session_hash,{extra}"+eligible_sql(platform,final=True)+
            " AND j.id=%s", (job_id,)).fetchone()
    if not row:
        return True
    try:
        if platform=="web":
            code = sender(row["subscription"], KIND, job_id)
            revoke = code in (404,410)
        else:
            code, revoke = sender(row[key], row["binding"], KIND, job_id)
    except Exception:
        code, revoke = 0, False
    with db() as c:
        if revoke:
            if platform=="web":
                c.execute("DELETE FROM td_auth.web_push_devices WHERE endpoint=%s AND session_hash=%s", (row[key],row["session_hash"]))
            else:
                c.execute("DELETE FROM td_auth.android_push_devices WHERE registration_token=%s AND binding=%s", (row[key],row["binding"]))
        elif 200<=code<300 or (400<=code<500 and code not in (401,403,429)):
            c.execute(f"UPDATE {table} SET finished_at=now() WHERE id=%s", (job_id,))
    LOG.info("Support %s push provider status=%s",platform,code)
    return True


async def loop(platform):
    while True:
        try:
            await asyncio.to_thread(process_one,platform)
        except asyncio.CancelledError:
            raise
        except Exception:
            LOG.warning("Support push queue temporarily unavailable")
        await asyncio.sleep(3)
