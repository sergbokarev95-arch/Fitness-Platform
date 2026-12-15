"""One-hour reminders from the latest published schedule, never from drafts.

The notification row is the durable idempotency record. Existing insert triggers
enqueue Web Push and FCM atomically. No separate in-memory timers per session.
"""
import asyncio
import logging
from datetime import datetime, timezone, timedelta
from psycopg.types.json import Jsonb
from backend.accounts_db import db

LOG=logging.getLogger("trenday.reminders")
LEAD_MINUTES=60
MIN_NOTICE=5

# n is a notification row; only internal callers use this SQL expression.
# The latest revision is chosen BEFORE testing the state or looking at sessions.
CURRENT_REMINDER = """EXISTS (
    SELECT 1 FROM LATERAL (
        SELECT p.payload FROM td_auth.schedule_publications p
        WHERE p.group_id=n.group_id AND p.week=n.week
        ORDER BY p.revision DESC LIMIT 1
    ) latest
    CROSS JOIN LATERAL jsonb_array_elements(latest.payload->'sessions') AS session(value)
    WHERE latest.payload->>'state'='published'
      AND session.value->>'trainingType' IN ('regular','personal')
      AND session.value->>'id'=n.payload->>'sessionId'
      AND session.value->>'a'=n.payload->>'utcMinute'
      AND jsonb_array_length(COALESCE(session.value->'changes','[]'::jsonb))=(n.payload->>'changeNo')::integer
      AND EXISTS (
        SELECT 1 FROM td_auth.memberships m
        WHERE m.group_id=n.group_id AND m.account_id=n.account_id
          AND (m.role='trainer' OR (session.value->'members') @> jsonb_build_array(jsonb_build_object('id',m.account_id::text)))
      )
)"""

# The provider worker checks again immediately before sending. The last minute
# is excluded because the provider TTL is 60 seconds.
DELIVERY_GUARD = """ AND (n.kind<>'session_reminder' OR (
    (n.payload->>'utcMinute')::bigint > extract(epoch FROM clock_timestamp())/60 + 1
    AND """+CURRENT_REMINDER+"))"

def invalidate(c,gid,week):
    """Call after append of a publication revision, under its group row lock.
    Preserve historical inbox rows but mark obsolete reminders read and cancel
    all unsent provider jobs through their existing read eligibility check.
    """
    c.execute("""UPDATE td_auth.notifications n SET read_at=now()
        WHERE n.group_id=%s AND n.week=%s AND n.kind='session_reminder' AND n.read_at IS NULL
          AND NOT """+CURRENT_REMINDER,(gid,week))

def event_key(session):
    return f"reminder:{session['id']}:{session['a']}:{len(session.get('changes',[]))}"

def emit_due(c,gid,week,now_minute):
    """Return inserted recipient count. Recheck publication after group lock."""
    if not c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE",(gid,)).fetchone():
        return 0
    row=c.execute("""SELECT payload FROM td_auth.schedule_publications
        WHERE group_id=%s AND week=%s ORDER BY revision DESC LIMIT 1""",(gid,week)).fetchone()
    if not row or row["payload"]["state"]!="published":return 0
    pub=row["payload"]
    inserted=0
    for session in pub["sessions"]:
        if session["trainingType"] not in ("regular","personal") or not now_minute+MIN_NOTICE<=session["a"]<=now_minute+LEAD_MINUTES:
            continue
        members=sorted({m["id"] for m in session["members"]})
        if not members:continue
        details={"date":session["date"],"start":session["start"],"timezone":pub["timezone"],
                 "sessionId":session["id"],"utcMinute":session["a"],"changeNo":len(session.get("changes",[]))}
        result=c.execute("""INSERT INTO td_auth.notifications(group_id,account_id,event_key,kind,week,payload)
            SELECT m.group_id,m.account_id,%s,'session_reminder',%s,%s
            FROM td_auth.memberships m
            WHERE m.group_id=%s AND (m.role='trainer' OR (m.role='client' AND m.account_id=ANY(%s::uuid[])))
            AND EXISTS (SELECT 1 FROM td_auth.memberships participant
                WHERE participant.group_id=m.group_id AND participant.role='client'
                  AND participant.account_id=ANY(%s::uuid[]))
            ON CONFLICT(group_id,account_id,event_key) DO NOTHING""",
            (event_key(session),week,Jsonb(details),gid,members,members))
        inserted+=result.rowcount
    return inserted

def scan(now=None):
    now=now or datetime.now(timezone.utc)
    minute=int(now.timestamp()//60)
    # Only recent local weeks could contain a session starting within an hour.
    # Bounded batches skip all already-notified recipients to avoid starvation.
    with db() as c:
        candidates=c.execute("""WITH latest AS (
            SELECT DISTINCT ON (group_id,week) group_id,week,payload
            FROM td_auth.schedule_publications
            WHERE week BETWEEN %s AND %s ORDER BY group_id,week,revision DESC
        )
        SELECT DISTINCT p.group_id,p.week FROM latest p
        CROSS JOIN LATERAL jsonb_array_elements(p.payload->'sessions') AS session(value)
        JOIN td_auth.memberships m ON m.group_id=p.group_id
        WHERE p.payload->>'state'='published' AND session.value->>'trainingType' IN ('regular','personal')
          AND (session.value->>'a')::bigint BETWEEN %s AND %s
          AND (m.role='trainer' OR (session.value->'members') @> jsonb_build_array(jsonb_build_object('id',m.account_id::text)))
          AND EXISTS (SELECT 1 FROM td_auth.memberships participant
              WHERE participant.group_id=p.group_id AND participant.role='client'
                AND (session.value->'members') @> jsonb_build_array(jsonb_build_object('id',participant.account_id::text)))
          AND NOT EXISTS (SELECT 1 FROM td_auth.notifications n
              WHERE n.group_id=p.group_id AND n.account_id=m.account_id
              AND n.event_key='reminder:'||(session.value->>'id')||':'||(session.value->>'a')||':'||
                    jsonb_array_length(COALESCE(session.value->'changes','[]'::jsonb))::text)
        ORDER BY p.group_id,p.week LIMIT 100""",
        (now.date()-timedelta(days=8),now.date()+timedelta(days=2),minute+MIN_NOTICE,minute+LEAD_MINUTES)).fetchall()
    count=0
    for row in candidates:
        try:
            with db() as c:count+=emit_due(c,row["group_id"],row["week"],minute)
        except Exception:LOG.warning("Reminder group temporarily unavailable")
    return count

async def reminder_loop():
    while True:
        try:await asyncio.to_thread(scan)
        except asyncio.CancelledError:raise
        except Exception:LOG.warning("Reminder scan temporarily unavailable")
        await asyncio.sleep(30)
