"""Append-only regular session debits and reversals. Caller holds the group lock."""
from backend.accounts import fail

from backend.entitlements import balance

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
            if not before.get(aid) and balance(c,gid,aid,session["date"],extra_day=session["date"])["unmatchedUnits"]:
                fail(422,"Нет оплаченного занятия на эту дату. Сними списание, чтобы сохранить факт посещения.")
            after[aid]=True
        else:after.pop(aid,None)
    return before,after

def append_changes(c,gid,week,sid,revision,before,after,actor):
    for aid in sorted(set(before)^set(after)):
        delta=1 if aid in after else -1
        c.execute("""INSERT INTO td_auth.attendance_charge_events(group_id,week,session_id,attendance_revision,account_id,delta,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s)""",(gid,week,sid,revision,aid,delta,actor))

def attendance_stats(c,gid,aid):
    # Filter by account AFTER selecting the latest revision. Removing a mark
    # deletes the key from statuses and must never resurrect the old value.
    rows=c.execute("""WITH latest AS (
        SELECT DISTINCT ON (week,session_id) week,session_id,statuses->>%s AS mark
        FROM td_auth.attendance_revisions WHERE group_id=%s
        ORDER BY week,session_id,revision DESC
    ), charged AS (
        SELECT week,session_id FROM td_auth.attendance_charge_events
        WHERE group_id=%s AND account_id=%s GROUP BY week,session_id HAVING SUM(delta)=1
    ), publications AS (
        SELECT DISTINCT ON (week) week,payload FROM td_auth.schedule_publications
        WHERE group_id=%s ORDER BY week,revision DESC
    )
    SELECT left(item->>'date',7) AS period,item->>'trainingType' AS kind,
           l.mark, ch.session_id IS NOT NULL AS debited,count(*) AS n
    FROM latest l
    LEFT JOIN charged ch USING (week,session_id)
    LEFT JOIN publications p ON p.week=l.week
    LEFT JOIN LATERAL jsonb_array_elements(p.payload->'sessions') AS item
        ON item->>'id'=l.session_id::text
    WHERE l.mark IN ('present','absent')
    GROUP BY 1,2,3,4""",(str(aid),gid,gid,aid,gid)).fetchall()
    return attendance_totals(rows)


def attendance_totals(rows):
    def empty():
        return dict(presentCount=0,absentCount=0,chargedPresent=0,unchargedPresent=0,
                    chargedAbsent=0,unchargedAbsent=0,personalPresent=0,personalAbsent=0)
    total=empty()
    months={}
    for row in rows:
        mark=row["mark"]
        kind=row["kind"]
        buckets=[total]
        if row["period"]:
            buckets.append(months.setdefault(row["period"],empty()))
        for counts in buckets:
            counts[mark+"Count"]+=row["n"]
            if kind in ("personal","regular"):
                prefix="personal" if kind=="personal" else ("charged" if row["debited"] else "uncharged")
                counts[prefix+mark.capitalize()]+=row["n"]
    return {**total,"attendanceMonths":[{"month":month,**months[month]} for month in sorted(months,reverse=True)]}


def summary(c,gid,aid,today):
    stats=attendance_stats(c,gid,aid)
    rows=c.execute("""SELECT week,session_id,attendance_revision,delta,created_at
        FROM td_auth.attendance_charge_events WHERE group_id=%s AND account_id=%s
        ORDER BY created_at DESC,week DESC,session_id,attendance_revision DESC LIMIT 101""",(gid,aid)).fetchall()
    return {**balance(c,gid,aid,today),
        **stats,
        "chargeEvents":[{"week":r["week"].isoformat(),"sessionId":str(r["session_id"]),
            "attendanceRevision":r["attendance_revision"],"delta":r["delta"],"createdAt":r["created_at"].isoformat()} for r in rows[:100]],
        "hasOlderCharges":len(rows)>100}
