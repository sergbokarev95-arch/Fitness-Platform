"""Append-only regular session debits and reversals. Caller holds the group lock."""
from datetime import date
from uuid import UUID
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
from backend.accounts import fail

from backend.entitlements import balance

def charged_for_week(c,gid,week):
    rows=c.execute("""SELECT session_id,account_id FROM td_auth.attendance_charge_events
        WHERE group_id=%s AND week=%s GROUP BY session_id,account_id HAVING SUM(delta)=1""",(gid,week)).fetchall()
    result={}
    for row in rows:result.setdefault(str(row["session_id"]),{})[str(row["account_id"])]=True
    return result

def changes_for(c,gid,week,sid,session,old,new,changes,explicit,*,separate=False):
    """Return old/new true-only charge maps and verify that new debits are funded."""
    before=charged_for_week(c,gid,week).get(sid,{})
    after=dict(before)
    unfunded=[]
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
                if separate:
                    unfunded.append(aid)
                    continue
                fail(422,"На эту дату нет оплаченных занятий. Выбери вариант без списания или внеси оплату в карточке клиента.")
            after[aid]=True
        else:after.pop(aid,None)
    return before,after,unfunded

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


def charge_event(row):
    event={"week":row["week"].isoformat(),"sessionId":str(row["session_id"]),
           "attendanceRevision":row["attendance_revision"],"delta":row["delta"],
           "createdAt":row["created_at"].isoformat(),"markAtEvent":row["mark"] or "unmarked"}
    if row["day"] and row["start_time"] and row["end_time"]:
        event.update(date=row["day"],start=row["start_time"],end=row["end_time"])
    if row["zone"]:
        try:
            local=row["created_at"].astimezone(ZoneInfo(row["zone"]))
        except (ValueError,ZoneInfoNotFoundError):
            return event
        event.update(timezone=row["zone"],operationLocal=local.strftime("%Y-%m-%d %H:%M"))
    return event


def charge_page(c,gid,aid,before=None):
    # The timestamp alone is not unique. Resolve the last row of the previous
    # page using the client's composite key, then seek in display order.
    boundary=""
    params=(gid,aid)
    if before is not None:
        try:
            week,sid,rev=before.split(".")
            key=(date.fromisoformat(week),UUID(sid),int(rev))
            if not 0<key[2]<=2147483647:raise ValueError()
        except ValueError:
            fail(400,"Некорректная граница истории.")
        anchor=c.execute("""SELECT created_at FROM td_auth.attendance_charge_events
            WHERE group_id=%s AND account_id=%s AND week=%s AND session_id=%s
            AND attendance_revision=%s""",params+key).fetchone()
        if not anchor:fail(400,"Обнови историю списаний.")
        boundary=" AND (created_at,week,session_id,attendance_revision)<(%s,%s,%s,%s)"
        params+=(anchor["created_at"],*key)
    # Keep the original attendance revision on each event, even after a correction.
    rows=c.execute(f"""WITH recent AS (
        SELECT * FROM td_auth.attendance_charge_events WHERE group_id=%s AND account_id=%s{boundary}
        ORDER BY created_at DESC,week DESC,session_id,attendance_revision DESC LIMIT 101
    )
    SELECT e.week,e.session_id,e.attendance_revision,e.delta,e.created_at,
           a.statuses->>(e.account_id::text) AS mark,p.payload->>'timezone' AS zone,
           s->>'date' AS day,s->>'start' AS start_time,s->>'end' AS end_time
    FROM recent e
    JOIN td_auth.attendance_revisions a ON a.group_id=e.group_id AND a.week=e.week
        AND a.session_id=e.session_id AND a.revision=e.attendance_revision
    LEFT JOIN LATERAL (
        SELECT payload FROM td_auth.schedule_publications
        WHERE group_id=e.group_id AND week=e.week ORDER BY revision DESC LIMIT 1
    ) p ON true
    LEFT JOIN LATERAL jsonb_array_elements(p.payload->'sessions') s
        ON s->>'id'=e.session_id::text
    ORDER BY e.created_at DESC,e.week DESC,e.session_id,e.attendance_revision DESC""",params).fetchall()
    cursor=None
    if len(rows)>100:
        last=rows[99]
        cursor=f"{last['week']}.{last['session_id']}.{last['attendance_revision']}"
    return {"items":[charge_event(r) for r in rows[:100]],"next":cursor}


def summary(c,gid,aid,today):
    stats=attendance_stats(c,gid,aid)
    page=charge_page(c,gid,aid)
    return {**balance(c,gid,aid,today),**stats,"chargeEvents":page["items"],
            "hasOlderCharges":bool(page["next"]),"chargesBefore":page["next"]}
