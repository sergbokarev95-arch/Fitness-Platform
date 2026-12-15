"""Append-only regular session debits and reversals. Caller holds the group lock."""
from backend.accounts import fail

def purchased(c,gid,aid):
    row=c.execute("""SELECT COALESCE(SUM(CASE WHEN kind='receipt' THEN (payload->>'units')::bigint
        ELSE -(payload->>'units')::bigint END),0) AS units
        FROM td_auth.payment_events WHERE group_id=%s AND account_id=%s""",(gid,aid)).fetchone()
    return int(row["units"])

def consumed(c,gid,aid):
    row=c.execute("""SELECT COALESCE(SUM(delta),0) AS units FROM td_auth.attendance_charge_events
        WHERE group_id=%s AND account_id=%s""",(gid,aid)).fetchone()
    return int(row["units"])

def charged_for_week(c,gid,week):
    rows=c.execute("""SELECT session_id,account_id FROM td_auth.attendance_charge_events
        WHERE group_id=%s AND week=%s GROUP BY session_id,account_id HAVING SUM(delta)=1""",(gid,week)).fetchall()
    result={}
    for row in rows:result.setdefault(str(row["session_id"]),{})[str(row["account_id"])]=True
    return result

def changes_for(c,gid,week,sid,session,old,new,changes,explicit):
    """Return old/new true-only charge maps and verify that new debits are funded."""
    before=charged_for_week(c,gid,week).get(sid,{})
    after=dict(before)
    for aid,status in changes.items():
        if aid not in explicit:
            if before.get(aid) and old.get(aid)!=new.get(aid):
                fail(409,"Обнови приложение, чтобы изменить отметку со списанием.")
            continue
        charge=explicit[aid]
        if charge and (session["trainingType"]!="regular" or status=="unmarked"):
            fail(400,"Списание доступно только для отмеченной обычной тренировки.")
        if charge:
            if not before.get(aid) and purchased(c,gid,aid)<=consumed(c,gid,aid):
                fail(422,"Недостаточно оплаченных занятий. Сними списание, чтобы сохранить факт посещения.")
            after[aid]=True
        else:after.pop(aid,None)
    return before,after

def append_changes(c,gid,week,sid,revision,before,after,actor):
    for aid in sorted(set(before)^set(after)):
        delta=1 if aid in after else -1
        c.execute("""INSERT INTO td_auth.attendance_charge_events(group_id,week,session_id,attendance_revision,account_id,delta,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s)""",(gid,week,sid,revision,aid,delta,actor))

def summary(c,gid,aid,purchased_units):
    used=consumed(c,gid,aid)
    counts=c.execute("""WITH latest AS (
        SELECT DISTINCT ON (week,session_id) statuses FROM td_auth.attendance_revisions
        WHERE group_id=%s ORDER BY week,session_id,revision DESC
        )
        SELECT COUNT(*) FILTER(WHERE statuses->>%s='present') AS present,
        COUNT(*) FILTER(WHERE statuses->>%s='absent') AS absent FROM latest""",(gid,str(aid),str(aid))).fetchone()
    rows=c.execute("""SELECT week,session_id,attendance_revision,delta,created_at
        FROM td_auth.attendance_charge_events WHERE group_id=%s AND account_id=%s
        ORDER BY created_at DESC,week DESC,session_id,attendance_revision DESC LIMIT 101""",(gid,aid)).fetchall()
    return {"usedUnits":used,"remainingUnits":purchased_units-used,
        "presentCount":int(counts["present"]),"absentCount":int(counts["absent"]),
        "chargeEvents":[{"week":r["week"].isoformat(),"sessionId":str(r["session_id"]),
            "attendanceRevision":r["attendance_revision"],"delta":r["delta"],"createdAt":r["created_at"].isoformat()} for r in rows[:100]],
        "hasOlderCharges":len(rows)>100}
