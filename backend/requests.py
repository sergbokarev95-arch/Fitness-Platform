"""Weekly availability collection, with immutable offered windows and revision history."""
from datetime import datetime, timedelta, timezone
from uuid import UUID
from zoneinfo import ZoneInfo

from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router, native_router, account_of, member_group, json_body, native_json_body, fail, reply, rate
from backend.accounts_db import db
from backend.notifications import emit
from backend.calendar import parse_day, settings_for, day_availability, valid_local


def monday(day):
    return day-timedelta(days=day.weekday())


def collection_week(value):
    day = parse_day(value)
    if day.weekday():
        fail(400,"Выбери понедельник недели.")
    return day


def local_today(tz):
    return datetime.now(ZoneInfo(tz)).date()


def active_collection(row):
    return row is not None and row["closed_at"] is None and (
        local_today(row["snapshot"]["timezone"]) <= row["week"]+timedelta(days=6))


def week_row(c, gid, week):
    return c.execute("SELECT * FROM td_auth.request_weeks WHERE group_id=%s AND week=%s",
                     (gid,week)).fetchone()


def lock_group(c, gid, account, trainer=False):
    # Recheck access after acquiring the group lock (membership can change).
    c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE",(gid,))
    return member_group(c, account, gid, trainer)


def format_for(c,gid,aid):
    row=c.execute("SELECT training_type FROM td_auth.client_training_formats WHERE group_id=%s AND account_id=%s",
                  (gid,aid)).fetchone()
    return row["training_type"] if row else "regular"


def latest(c,gid,week,aid):
    return c.execute("""SELECT revision,training_type,no_training,selections,submitted_at
        FROM td_auth.request_revisions WHERE group_id=%s AND week=%s AND account_id=%s
        ORDER BY revision DESC LIMIT 1""",(gid,week,aid)).fetchone()


def public_request(row):
    if row is None:
        return None
    return {"revision":row["revision"],"trainingType":row["training_type"],
            "noTraining":row["no_training"],"selections":row["selections"],
            "submittedAt":row["submitted_at"].isoformat()}


# Only active, unblocked clients without a response or an earlier reminder.
# Shared by the preview count and the transactional mutation.
REMINDABLE = """FROM td_auth.memberships m JOIN td_auth.accounts a ON a.id=m.account_id
    WHERE m.group_id=%s AND m.role='client' AND NOT a.blocked
    AND NOT EXISTS (SELECT 1 FROM td_auth.request_revisions r
        WHERE r.group_id=m.group_id AND r.account_id=m.account_id AND r.week=%s)
    AND NOT EXISTS (SELECT 1 FROM td_auth.notifications n
        WHERE n.group_id=m.group_id AND n.account_id=m.account_id AND n.event_key=%s)"""


def request_reminder_key(week):
    return f"requests:{week}:remind"


def future_slots(snapshot):
    now=datetime.now(timezone.utc)
    tz=ZoneInfo(snapshot["timezone"])
    result=[]
    for day in snapshot["days"]:
        d=parse_day(day["date"])
        slots=[]
        for slot in day["slots"]:
            h,m=map(int,slot["start"].split(":"))
            dt=valid_local(d,h*60+m,tz)
            if dt is not None and dt.astimezone(timezone.utc)>now:
                slots.append(slot)
        result.append({"date":day["date"],"slots":slots})
    return result


@native_router.get("/groups/{group_id}/requests")
@router.get("/groups/{group_id}/requests")
def requests_view(group_id: UUID, request: Request, week: str=""):
    with db() as c:
        a=account_of(c,request)
        g=lock_group(c,group_id,a)
        settings=settings_for(c,group_id)
        tz=settings["timezone"] if settings else "UTC"
        today=local_today(tz)
        if week:
            chosen=collection_week(week)
        else:
            candidates=c.execute("""SELECT week,snapshot,closed_at,excluded_clients FROM td_auth.request_weeks
                WHERE group_id=%s AND closed_at IS NULL AND week>=%s ORDER BY week LIMIT 14""",
                (group_id,monday(today)-timedelta(days=7))).fetchall()
            chosen=next((r["week"] for r in candidates if active_collection(r) and a["id"] not in r["excluded_clients"]),
                        monday(today)+timedelta(days=7))
        row=week_row(c,group_id,chosen)
        excluded=set(row["excluded_clients"]) if row else set()
        opened=active_collection(row) and a["id"] not in excluded
        state="open" if opened else ("closed" if row else "not_open")
        if row:
            tz=row["snapshot"]["timezone"]
        result={"week":chosen.isoformat(),"timezone":tz,"role":g["role"],"state":state,
                "configured":settings is not None}
        if g["role"]=="trainer":
            rows=c.execute("""SELECT a.id,a.display_name,a.blocked,COALESCE(f.training_type,'regular') AS training_type
                FROM td_auth.memberships m JOIN td_auth.accounts a ON a.id=m.account_id
                LEFT JOIN td_auth.client_training_formats f ON f.group_id=m.group_id AND f.account_id=m.account_id
                WHERE m.group_id=%s AND m.role='client' ORDER BY a.display_name,a.id""",(group_id,)).fetchall()
            eligible=set(); reminders={}
            if opened and any(d["slots"] for d in future_slots(row["snapshot"])):
                reminders={n["account_id"]:str(n["last_id"]) for n in c.execute("""SELECT account_id,max(id) AS last_id
                    FROM td_auth.notifications WHERE group_id=%s AND week=%s AND kind='requests_reminder'
                    GROUP BY account_id""",(group_id,chosen)).fetchall()}
                eligible={r["account_id"] for r in c.execute("SELECT m.account_id "+REMINDABLE,
                    (group_id,chosen,request_reminder_key(chosen))).fetchall()}-excluded
            result["clients"]=[{"id":str(r["id"]),"name":r["display_name"],"trainingType":r["training_type"],
                                "excluded":r["id"] in excluded,"canRemind":r["id"] in eligible,"reminderId":reminders.get(r["id"],""),
                                "response":public_request(latest(c,group_id,chosen,r["id"])) if row else None}
                               for r in rows if not r["blocked"]]
            from backend.schedules import draft_for,publication_for,publication_summary
            result["publication"]=publication_summary(publication_for(c,group_id,chosen)) if row else None
            result["draft"]=draft_for(c,group_id,chosen) if row else None
            result["remindableCount"]=len(eligible)
            result["canOpen"]=settings is not None and row is None and monday(today)<=chosen<=monday(today)+timedelta(weeks=12)
        else:
            mine=public_request(latest(c,group_id,chosen,a["id"])) if row else None
            result["response"]=mine
            result["trainingType"]=mine["trainingType"] if mine else format_for(c,group_id,a["id"])
            if opened:
                result["days"]=future_slots(row["snapshot"])
                result["duration"]=row["snapshot"]["duration"]
        return reply(result)


@native_router.get("/groups/{group_id}/weeks")
@router.get("/groups/{group_id}/weeks")
def saved_weeks(group_id: UUID, request: Request, kind: str, before: str=""):
    """List only weeks with actual records the current member may discover."""
    if kind not in ("calendar","requests"):
        fail(400,"Неизвестный раздел.")
    boundary=collection_week(before) if before else None
    with db() as c:
        account=account_of(c,request)
        g=lock_group(c,group_id,account)
        query="SELECT w.week FROM td_auth.request_weeks w WHERE w.group_id=%s"
        args=[group_id]
        if g["role"]!="trainer":
            aid=account["id"]
            if kind=="requests":
                query+=""" AND EXISTS (SELECT 1 FROM td_auth.request_revisions r
                    WHERE r.group_id=w.group_id AND r.week=w.week AND r.account_id=%s)"""
                args.append(aid)
            else:
                # Any immutable published snapshot containing this client's
                # session (even if later cancelled/withdrawn); never drafts.
                query+=""" AND EXISTS (SELECT 1 FROM td_auth.schedule_publications p
                    WHERE p.group_id=w.group_id AND p.week=w.week AND
                    (p.payload @> %s OR p.payload @> %s))"""
                member={"members":[{"id":str(aid)}]}
                args.extend((Jsonb({"sessions":[member]}),Jsonb({"cancelledSessions":[member]})))
        # Trainer may discover any real collection; its calendar can show
        # requests, draft or publication using the existing week view.
        if boundary is not None:
            query+=" AND w.week<%s"
            args.append(boundary)
        rows=c.execute(query+" ORDER BY w.week DESC LIMIT 21",args).fetchall()
        return reply({"items":[{"week":r["week"].isoformat()} for r in rows[:20]],
                      "next":rows[19]["week"].isoformat() if len(rows)>20 else None})


@native_router.get("/groups/{group_id}/requests/history")
@router.get("/groups/{group_id}/requests/history")
def request_history(group_id: UUID, request: Request, week: str, clientId: UUID | None = None,
                    before: int = 101):
    """Read immutable submissions, scoped to one current client and week."""
    chosen=collection_week(week)
    if not 1<=before<=101:
        fail(400,"Некорректная граница истории.")
    with db() as c:
        a=account_of(c,request)
        g=lock_group(c,group_id,a)
        if g["role"]=="trainer":
            if clientId is None or not c.execute("""SELECT 1 FROM td_auth.memberships
                WHERE group_id=%s AND account_id=%s AND role='client'""",(group_id,clientId)).fetchone():
                fail(404,"Клиент не найден.")
            aid=clientId
        else:
            if clientId is not None and clientId!=a["id"]:
                fail(404,"Клиент не найден.")
            aid=a["id"]
        row=week_row(c,group_id,chosen)
        if not row:
            return reply({"items":[],"next":None,"timezone":None})
        rows=c.execute("""SELECT revision,training_type,no_training,selections,submitted_at
            FROM td_auth.request_revisions WHERE group_id=%s AND week=%s AND account_id=%s AND revision<%s
            ORDER BY revision DESC LIMIT 11""",(group_id,chosen,aid,before)).fetchall()
        return reply({"items":[public_request(r) for r in rows[:10]],
                      "next":rows[9]["revision"] if len(rows)>10 else None,
                      "timezone":row["snapshot"]["timezone"]})


@native_router.post("/groups/{group_id}/requests/open")
def native_open_requests(group_id: UUID, request: Request, data: dict=Depends(native_json_body)):
    return open_requests(group_id, request, data)


@router.post("/groups/{group_id}/requests/open")
def open_requests(group_id: UUID, request: Request, data: dict=Depends(json_body)):
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        week=collection_week(data.get("week"))
        settings=settings_for(c,group_id)
        if not settings:
            fail(409,"Сначала настрой рабочий график.")
        today=local_today(settings["timezone"])
        if not monday(today)<=week<=monday(today)+timedelta(weeks=12):
            fail(400,"Можно открыть текущую или одну из следующих 12 недель.")
        row=week_row(c,group_id,week)
        if row:
            if active_collection(row):
                return reply({"ok":True})
            fail(409,"Сбор этой недели уже завершён.")
        rows=c.execute("""SELECT day,settings FROM td_auth.work_exceptions
            WHERE group_id=%s AND day BETWEEN %s AND %s""",
            (group_id,week,week+timedelta(days=6))).fetchall()
        overrides={r["day"]:r["settings"] for r in rows}
        days=[]
        for i in range(7):
            day=week+timedelta(days=i)
            d=day_availability(day,settings,overrides.get(day))
            days.append({"date":d["date"],"slots":d["slots"]})
        snapshot={"timezone":settings["timezone"],"duration":settings["duration"],
                  "step":settings["step"],"days":days}
        snapshot["days"]=future_slots(snapshot)
        if not any(d["slots"] for d in snapshot["days"]):
            fail(409,"На выбранную неделю нет доступных начал.")
        c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot) VALUES (%s,%s,%s)",
                  (group_id,week,Jsonb(snapshot)))
        emit(c,group_id,"requests_open",f"requests:{week}:open",week)
        return reply({"ok":True},201)


@native_router.post("/groups/{group_id}/requests/remind")
def native_remind_requests(group_id: UUID, request: Request, data: dict=Depends(native_json_body)):
    return remind_requests(group_id, request, data)


@router.post("/groups/{group_id}/requests/remind")
def remind_requests(group_id: UUID, request: Request, data: dict=Depends(json_body)):
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        week=collection_week(data.get("week"))
        row=week_row(c,group_id,week)
        if not active_collection(row) or not any(d["slots"] for d in future_slots(row["snapshot"])):
            fail(409,"Сбор заявок не открыт или доступных тренировок больше нет.")
        rate(("requests-remind:"+str(a["id"]),10))
        target=client_id(data) if "clientId" in data else None
        key=request_reminder_key(week)
        if "previousReminderId" in data:
            if not target:fail(400,"Выбери клиента.")
            last=c.execute("""SELECT max(id) AS last_id FROM td_auth.notifications
                WHERE group_id=%s AND week=%s AND account_id=%s AND kind='requests_reminder'""",
                (group_id,week,target)).fetchone()["last_id"]
            if not last or str(last)!=data["previousReminderId"]:return reply({"queued":0})
            key+=f":{last}"
        inserted=c.execute("""INSERT INTO td_auth.notifications(group_id,account_id,event_key,kind,week)
            SELECT m.group_id,m.account_id,%s,'requests_reminder',%s """+REMINDABLE+"""
            AND NOT (m.account_id=ANY(%s::uuid[]))
            AND (%s::uuid IS NULL OR m.account_id=%s)
            ON CONFLICT(group_id,account_id,event_key) DO NOTHING""",
            (key,week,group_id,week,key,row["excluded_clients"],target,target))
        return reply({"queued":inserted.rowcount})


def dismiss_request_reminder(c,gid,week,aid=None):
    # Keep the history, suppress any not-yet-sent delivery for obsolete reminders.
    c.execute("""UPDATE td_auth.notifications SET read_at=now()
        WHERE group_id=%s AND week=%s AND kind='requests_reminder' AND read_at IS NULL
        AND (%s::uuid IS NULL OR account_id=%s::uuid)""",
        (gid,week,aid,aid))


def client_id(data):
    try:
        return UUID(str(data.get("clientId")))
    except ValueError:
        fail(400,"Выбери клиента.")


@native_router.post("/groups/{group_id}/requests/exclude")
def native_exclude(group_id: UUID, request: Request, data: dict=Depends(native_json_body)):
    return exclude(group_id,request,data)


@router.post("/groups/{group_id}/requests/exclude")
def exclude(group_id: UUID, request: Request, data: dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    target=client_id(data)
    remove=data.get("excluded")
    if type(remove) is not bool:
        fail(400,"Укажи действие.")
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        row=week_row(c,group_id,week)
        if not active_collection(row):
            fail(409,"Сбор закрыт.")
        if not c.execute("""SELECT 1 FROM td_auth.memberships
            WHERE group_id=%s AND account_id=%s AND role='client'""",(group_id,target)).fetchone():
            fail(404,"Клиент не найден.")
        if latest(c,group_id,week,target):
            fail(409,"Клиент уже ответил. Обнови список.")
        excluded=set(row["excluded_clients"])
        if remove:
            excluded.add(target)
            dismiss_request_reminder(c,group_id,week,target)
        else:
            excluded.discard(target)
        c.execute("UPDATE td_auth.request_weeks SET excluded_clients=%s::uuid[] WHERE group_id=%s AND week=%s",
                  (sorted(excluded),group_id,week))
        return reply({"excluded":remove})


@native_router.post("/groups/{group_id}/requests/close")
def native_close_requests(group_id: UUID, request: Request, data: dict=Depends(native_json_body)):
    return close_requests(group_id, request, data)


@router.post("/groups/{group_id}/requests/close")
def close_requests(group_id: UUID, request: Request, data: dict=Depends(json_body)):
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        week=collection_week(data.get("week"))
        row=week_row(c,group_id,week)
        if not row:
            fail(404,"Сбор ещё не открывался.")
        updated=c.execute("""UPDATE td_auth.request_weeks SET closed_at=now()
            WHERE group_id=%s AND week=%s AND closed_at IS NULL""",(group_id,week))
        if updated.rowcount:
            dismiss_request_reminder(c,group_id,week)
            emit(c,group_id,"requests_closed",f"requests:{week}:close",week)
        return reply({"ok":True})


@native_router.post("/groups/{group_id}/requests/submit")
def native_submit_request(group_id: UUID, request: Request, data: dict=Depends(native_json_body)):
    return submit_request(group_id, request, data)


@router.post("/groups/{group_id}/requests/submit")
def submit_request(group_id: UUID, request: Request, data: dict=Depends(json_body)):
    with db() as c:
        a=account_of(c,request)
        g=lock_group(c,group_id,a)
        if g["role"]!="client":
            fail(403,"Заявки подают клиенты.")
        week=collection_week(data.get("week"))
        row=week_row(c,group_id,week)
        if not active_collection(row):
            fail(409,"Сбор заявок не открыт или уже завершён.")
        if a["id"] in row["excluded_clients"]:
            fail(409,"Тренер исключил тебя из сбора на эту неделю.")
        prev=latest(c,group_id,week,a["id"])
        revision=prev["revision"] if prev else 0
        if type(data.get("revision")) is not int or data["revision"]!=revision:
            fail(409,"Заявка уже изменилась. Обнови экран.")
        no_training=data.get("noTraining")
        selections=data.get("selections")
        if type(no_training) is not bool or not isinstance(selections,dict) or len(selections)>7:
            fail(400,"Некорректная заявка.")
        allowed={d["date"]:{s["start"] for s in d["slots"]} for d in future_slots(row["snapshot"])}
        clean={}
        for day,times in selections.items():
            if day not in allowed or not isinstance(times,list) or len(times)>288:
                fail(400,"Некорректный день или список времени.")
            if any(not isinstance(t,str) or t not in allowed[day] for t in times):
                fail(400,"Выбранное время больше недоступно. Обнови заявку.")
            if times:
                clean[day]=sorted(set(times))
        if no_training==bool(clean):
            fail(400,"Выбери время или отметь, что не тренируешься на этой неделе.")
        training_type=format_for(c,group_id,a["id"])
        if prev and prev["no_training"]==no_training and prev["selections"]==clean and prev["training_type"]==training_type:
            return reply({"response":public_request(prev)})
        if revision>=100:
            fail(429,"Достигнут лимит изменений заявки.")
        result=c.execute("""INSERT INTO td_auth.request_revisions
            (group_id,week,account_id,revision,training_type,no_training,selections)
            VALUES (%s,%s,%s,%s,%s,%s,%s)
            RETURNING revision,training_type,no_training,selections,submitted_at""",
            (group_id,week,a["id"],revision+1,training_type,no_training,Jsonb(clean))).fetchone()
        dismiss_request_reminder(c,group_id,week,a["id"])
        return reply({"response":public_request(result)})


@native_router.post("/groups/{group_id}/members/{member_id}/training-type")
def native_set_training_type(group_id: UUID, member_id: UUID, request: Request, data: dict=Depends(native_json_body)):
    return set_training_type(group_id, member_id, request, data)


@router.post("/groups/{group_id}/members/{member_id}/training-type")
def set_training_type(group_id: UUID, member_id: UUID, request: Request, data: dict=Depends(json_body)):
    kind=data.get("trainingType")
    if kind not in ("regular","personal"):
        fail(400,"Неизвестный формат тренировки.")
    with db() as c:
        a=account_of(c,request)
        lock_group(c,group_id,a,True)
        member=c.execute("SELECT role FROM td_auth.memberships WHERE group_id=%s AND account_id=%s",
                         (group_id,member_id)).fetchone()
        if not member or member["role"]!="client":
            fail(404,"Клиент не найден.")
        from backend.accounts import ensure_no_open_requests
        ensure_no_open_requests(c,group_id)
        c.execute("""INSERT INTO td_auth.client_training_formats(group_id,account_id,training_type)
            VALUES (%s,%s,%s) ON CONFLICT(group_id,account_id)
            DO UPDATE SET training_type=EXCLUDED.training_type""",(group_id,member_id,kind))
        return reply({"ok":True})
