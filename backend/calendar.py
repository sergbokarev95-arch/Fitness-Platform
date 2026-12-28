"""Trainer availability, private drafts and filtered published client sessions."""
from datetime import date, datetime, time, timedelta, timezone
from uuid import UUID
from zoneinfo import ZoneInfo
import re

from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import native_router, router, account_of, member_group, json_body, native_json_body, fail, reply, minutes, ensure_no_open_requests
from backend.accounts_db import db


def parse_day(value):
    if not isinstance(value, str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", value):
        fail(400, "Укажи дату в формате ГГГГ-ММ-ДД.")
    try:
        result = date.fromisoformat(value)
    except ValueError:
        fail(400, "Некорректная дата.")
    if not 2000 <= result.year <= 2099:
        fail(400, "Дата вне поддерживаемого диапазона.")
    return result


def clock(value):
    return f"{value//60:02d}:{value%60:02d}"


def valid_local(day, minute, tz):
    # Reject nonexistent and ambiguous wall times during DST transitions.
    local = datetime.combine(day, time(minute//60, minute%60))
    a = local.replace(tzinfo=tz, fold=0)
    b = local.replace(tzinfo=tz, fold=1)
    if a.utcoffset() != b.utcoffset():
        return None
    if a.astimezone(timezone.utc).astimezone(tz).replace(tzinfo=None) != local:
        return None
    return a


def day_availability(day, settings, exception=None, extra=()):
    work = (exception or {}).get("work") or settings["days"][day.weekday()]
    result = {"date":day.isoformat(),"working":work["enabled"],"slots":[],
              "start":None,"end":None,"breaks":[],"exception":exception}
    if not work["enabled"] or (exception and exception["closed"]):
        result["working"] = False
        return result
    start, end = minutes(work["start"]), minutes(work["end"])
    blocked = ([] if (exception or {}).get("replaceBreaks") else work["breaks"]) + (exception["breaks"] if exception else [])
    intervals = [(minutes(b["start"]),minutes(b["end"])) for b in blocked]
    result.update(start=work["start"],end=work["end"],breaks=blocked)
    duration, step = settings["duration"],settings["step"]
    tz = ZoneInfo(settings["timezone"])
    for t in sorted(set(range(start,end-duration+1,step)) | {minutes(x) for x in extra}):
        if t<start or t+duration>end:continue
        if any(t < e and t+duration > s for s,e in intervals):
            continue
        a,b = valid_local(day,t,tz),valid_local(day,t+duration,tz)
        if a is None or b is None:
            continue
        if b.astimezone(timezone.utc)-a.astimezone(timezone.utc)!=timedelta(minutes=duration):
            continue
        result["slots"].append({"start":clock(t),"end":clock(t+duration)})
    return result


def settings_for(c, group_id):
    row = c.execute("SELECT settings FROM td_auth.group_work_settings WHERE group_id=%s",
                    (group_id,)).fetchone()
    return row["settings"] if row else None


def waiting_options(draft,days,trainer,tz,now,occupied):
    """Trainer-only choices. Session indices are valid only for this draft revision."""
    from backend.schedules import stamp,overlap
    by_date={d["date"]:d for d in days}
    for visit in draft["unassigned"]:
        date=visit["date"]
        day=by_date.get(date)
        if not day:
            continue
        choices=[]
        day.setdefault("waiting",[]).append({"id":visit["id"],"choices":choices})
        for start in sorted(visit["times"]):
            choice={"start":start}
            choices.append(choice)
            slot=next((s for s in day["slots"] if s["start"]==start),None)
            if (date,start)<=(now.date().isoformat(),now.strftime("%H:%M")):
                choice["reason"]="Время прошло"
                continue
            if not day["working"] or not slot:
                choice["reason"]="Выходной" if not day["working"] else "Вне графика или перерыв"
                continue
            person=next((m for m in slot["requests"] if m["id"]==visit["id"]),None)
            if not person:
                choice["reason"]="Заявка недоступна"
                continue
            timed=stamp(parse_day(date),slot,tz)
            if any({trainer,visit["id"]}.intersection(o["people"]) and overlap(timed,o) for o in occupied):
                choice["reason"]="Время занято"
                continue
            kind=person["trainingType"]
            conflict=next(((i,s) for i,s in enumerate(draft["sessions"])
                           if s["date"]==date and start<s["end"] and s["start"]<slot["end"]),None)
            if conflict:
                index,session=conflict
                if kind!="regular" or session["trainingType"]!="regular" or session["start"]!=start or session["end"]!=slot["end"]:
                    choice["reason"]="Время занято"
                    continue
                if len(session["members"])>=draft["capacity"]:
                    choice["reason"]="Нет мест"
                    continue
                choice["index"]=index
            choice["trainingType"]=kind


@native_router.get("/groups/{group_id}/calendar")
@router.get("/groups/{group_id}/calendar")
def calendar(group_id: UUID, request: Request, week: str = "", attendance: bool = False):
    with db() as c:
        account = account_of(c, request)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR SHARE", (group_id,))
        group = member_group(c, account, group_id)
        settings = settings_for(c,group_id)
        tz = settings["timezone"] if settings else "UTC"
        today = datetime.now(ZoneInfo(tz)).date()
        start = parse_day(week) if week else today
        start -= timedelta(days=start.weekday())
        dates = [start+timedelta(days=i) for i in range(7)]
        base = {"week":start.isoformat(),"today":today.isoformat(),"timezone":tz,
                "role":group["role"],"configured":bool(settings)}
        from backend.schedules import publication_for,publication_summary,client_sessions
        pub=publication_for(c,group_id,start)
        from backend.attendance import records,projection,active_clients
        marks=records(c,group_id,start) if attendance and pub and pub["state"]=="published" else {}
        if group["role"] == "client":
            # Never return trainer's availability, exceptions or unpublished data.
            sessions=[];cancelled=[]
            if pub and pub["state"]=="published":
                active={str(r["account_id"]) for r in c.execute("SELECT account_id FROM td_auth.memberships WHERE group_id=%s AND role='client'",(group_id,)).fetchall()}
                sessions=client_sessions(pub,str(account["id"]),active)
                cancelled=client_sessions(pub,str(account["id"]),active,cancelled=True)
                prices={}
                aid=str(account["id"])
                if any(m.get("charges",{}).get(aid) for m in marks.values()):
                    from backend.entitlements import balance
                    balance(c,group_id,account["id"],today.isoformat(),prices=prices)
                personal=[s["id"] for s in sessions if s["trainingType"]=="personal" and attendance]
                if personal:
                    events=c.execute("""SELECT DISTINCT ON (session_id) session_id,kind,payload
                        FROM td_auth.personal_payment_events WHERE group_id=%s AND account_id=%s
                        AND session_id=ANY(%s::uuid[]) ORDER BY session_id,revision DESC""",
                        (group_id,account["id"],personal)).fetchall()
                    prices.update({str(e["session_id"]):e["payload"]["amountMinor"] for e in events if e["kind"]=="receipt"})
                for s in sessions:
                    if s["id"] in prices:s["paidMinor"]=prices[s["id"]]
                    status=marks.get(s["id"],{}).get("statuses",{}).get(str(account["id"]))
                    if status:s["attendanceStatus"]=status
                base["timezone"]=pub["timezone"]
                base["today"]=datetime.now(ZoneInfo(pub["timezone"])).date().isoformat()
            return reply({**base,"days":[{"date":d.isoformat(),"sessions":[s for s in sessions if s["date"]==d.isoformat()],
                **({"cancelledSessions":[s for s in cancelled if s["date"]==d.isoformat()]} if any(s["date"]==d.isoformat() for s in cancelled) else {})} for d in dates]})
        base["publication"]=publication_summary(pub)
        if pub and pub["state"]=="published":
            base["publishedSessions"]=pub["sessions"]
            base["cancelledSessions"]=pub.get("cancelledSessions",[])
            from backend.schedules import replacement_clients
            base["replacementClients"]=replacement_clients(c,group_id)
            if attendance:
                from backend.attendance import attach_personal_payments
                base["attendance"]=projection(pub,marks,active_clients(c,group_id))
                attach_personal_payments(c,group_id,pub["sessions"],base["attendance"])
                from backend.entitlements import diary_credits
                base["diaryCredits"]=diary_credits(c,group_id,pub["sessions"],base["attendance"])
        if not settings:
            return reply({**base,"days":[{"date":d.isoformat(),"working":False,"slots":[]} for d in dates]})
        rows = c.execute("""SELECT day,settings FROM td_auth.work_exceptions
            WHERE group_id=%s AND day BETWEEN %s AND %s""",(group_id,dates[0],dates[-1])).fetchall()
        overrides = {r["day"]:r["settings"] for r in rows}
        days = [day_availability(d,settings,overrides.get(d)) for d in dates]
        collection = c.execute("""SELECT snapshot,closed_at FROM td_auth.request_weeks
            WHERE group_id=%s AND week=%s""",(group_id,start)).fetchone()
        state = "not_open"
        if collection:
            snapshot = collection["snapshot"]
            state = "closed" if collection["closed_at"] is not None or (
                datetime.now(ZoneInfo(snapshot["timezone"])).date()>dates[-1]) else "open"
            base["requestTimezone"] = snapshot["timezone"]
            base["requestDuration"] = snapshot["duration"]
            compatible = snapshot["timezone"] == tz and snapshot["duration"] == settings["duration"]
            requests = c.execute("""SELECT DISTINCT ON (r.account_id)
                r.account_id,a.display_name,r.training_type,r.selections,r.no_training
                FROM td_auth.request_revisions r
                JOIN td_auth.memberships m ON m.group_id=r.group_id
                  AND m.account_id=r.account_id AND m.role='client'
                JOIN td_auth.accounts a ON a.id=r.account_id
                WHERE r.group_id=%s AND r.week=%s
                ORDER BY r.account_id,r.revision DESC""",(group_id,start)).fetchall()
            by_date = {d["date"]:d for d in days}
            for d in days:
                d["unavailableRequests"] = []
                for slot in d["slots"]:
                    slot["requests"] = []
            for row in sorted(requests,key=lambda r:(r["display_name"].casefold(),str(r["account_id"]))):
                if row["no_training"]:
                    continue
                person = {"id":str(row["account_id"]),"name":row["display_name"],
                          "trainingType":row["training_type"]}
                for day,times in row["selections"].items():
                    if day not in by_date:
                        continue
                    d=by_date[day]
                    slots={s["start"]:s for s in d["slots"]}
                    for t in times:
                        if compatible and t in slots:
                            slots[t]["requests"].append(person)
                        else:
                            d["unavailableRequests"].append({**person,"start":t})
        from backend.schedules import draft_for,review_state,week_row,personal_roster
        base["draft"]=draft_for(c,group_id,start) if collection else None
        if base["draft"]:
            draft=base["draft"]
            request_week=week_row(c,group_id,start)
            base["personalClients"]=list(personal_roster(c,group_id,request_week).values())
            if pub and pub["state"]=="published" and (draft["unassigned"] or pub.get("cancelledSessions")):
                from backend.schedules import booking_rows,booking_target,other_reservations,current_visits,stamp
                base["bookingRevision"]=pub["revision"]
                roster={p["id"]:p for p in base["personalClients"]}
                occupied=other_reservations(c,group_id,start) if dates[-1]>=today else []
                minute=datetime.now(timezone.utc).timestamp()/60
                for item,old,_ in booking_rows(pub,draft,current_visits(c,group_id,start),roster):
                    when=parse_day(item["date"])
                    target=days[(when-start).days]
                    target.setdefault("bookings",[]).append(item)
                    if when<today or item.get("reason"):continue
                    active=next((s for s in pub["sessions"] if s["id"]==item.get("currentId")),None)
                    if active and active["a"]<=minute:
                        item["reason"]="Занятие уже началось."
                        continue
                    availability=pub
                    if active:
                        item["trainingType"]=active["trainingType"]
                        if len(active["members"])==1:
                            availability={**pub,"sessions":[s for s in pub["sessions"] if s is not active]}
                    extra=[old["start"]] if old else []
                    options=day_availability(when,settings,overrides.get(when),extra)["slots"]
                    duration=(active or old or {}).get("lessonMinutes")
                    if duration:
                        starts={v["start"] for v in options}
                        options=[v for v in day_availability(when,{**settings,"duration":duration},overrides.get(when),extra)["slots"] if v["start"] in starts]
                    for slot in options:
                        timed=stamp(when,slot,ZoneInfo(tz))
                        if timed["a"]<=minute or slot["start"]==item.get("current"):continue
                        join=booking_target(availability,timed,item["trainingType"],draft["capacity"],occupied,str(account["id"]),item["id"])
                        if join is not False:
                            item["choices"].append({"start":slot["start"],"join":bool(join)})
                    item["choices"].sort(key=lambda s:(s["start"]!=item.get("previous"),s["start"] not in item["times"]))
            if not pub or pub["state"]!="published":
                base["review"]=review_state(draft,request_week["saved_days"])
                if draft["unassigned"]:
                    from backend.schedules import other_reservations
                    occupied=other_reservations(c,group_id,start) if dates[-1]>=today else []
                    base["waitingRevision"]=draft["revision"]
                    waiting_options(draft,days,str(account["id"]),ZoneInfo(tz),datetime.now(ZoneInfo(tz)),occupied)
            for i,d in enumerate(days):
                d["windowSlots"]=day_availability(dates[i],{**settings,"duration":draft["windowDuration"]},overrides.get(dates[i]))["slots"] if i in draft["personalDays"] else []
        return reply({**base,"duration":settings["duration"],"step":settings["step"],
                      "requestState":state,"days":days})


@native_router.post("/groups/{group_id}/calendar/exception")
def native_set_exception(group_id: UUID, request: Request, data: dict = Depends(native_json_body)):
    return set_exception(group_id, request, data)


@router.post("/groups/{group_id}/calendar/exception")
def set_exception(group_id: UUID, request: Request, data: dict = Depends(json_body)):
    with db() as c:
        account = account_of(c,request)
        member_group(c,account,group_id,True)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR UPDATE",(group_id,))
        day = parse_day(data.get("date"))
        ensure_no_open_requests(c, group_id, day)
        from backend.schedules import draft_for,publication_for
        week=day-timedelta(days=day.weekday())
        draft=draft_for(c,group_id,week)
        pub=publication_for(c,group_id,week)
        published=pub and pub["state"]=="published"
        settings=settings_for(c,group_id)
        if not settings:fail(409,"Сначала настрой рабочий график.")
        previous=c.execute("SELECT settings FROM td_auth.work_exceptions WHERE group_id=%s AND day=%s",
                           (group_id,day)).fetchone()
        old=previous["settings"] if previous else {}
        base=settings["days"][day.weekday()]
        work=old.get("work") or base
        updated=None
        if data.get("reset") is True:
            pass
        elif data.get("closed") is True:
            updated={**old,"closed":True,"breaks":old.get("breaks",[])}
        elif data.get("reopen") is True:
            if not work["enabled"]:
                # An otherwise disabled weekday has no hours. Copy the nearest working
                # day once, keeping the weekly template and other dates unchanged.
                work=min(((i,d) for i,d in enumerate(settings["days"]) if d["enabled"]),
                         key=lambda item:min(abs(item[0]-day.weekday()),7-abs(item[0]-day.weekday())))[1]
                updated={"closed":False,"breaks":[],"work":work}
            elif old.get("work") or old.get("replaceBreaks") or old.get("breaks"):
                updated={**old,"closed":False}
        else:
            if data.get("closed") is not False:fail(400,"Выбери тип исключения.")
            breaks=data.get("breaks",[])
            replace=data.get("replaceBreaks") is True
            limit=12 if replace else 6
            if not isinstance(breaks,list) or len(breaks)>limit:
                fail(400,f"Можно добавить до {limit} интервалов.")
            if not work["enabled"] or (not breaks and not replace):
                fail(400,"Выбери рабочий день и хотя бы один интервал.")
            start,end = minutes(work["start"]),minutes(work["end"])
            parsed = []
            for item in breaks:
                if not isinstance(item,dict):
                    fail(400,"Некорректный интервал.")
                s,e = minutes(item.get("start")),minutes(item.get("end"))
                if not start<=s<e<=end:
                    fail(400,"Интервал должен находиться внутри рабочего дня.")
                parsed.append((s,e))
            parsed.sort()
            if any(parsed[i][0]<parsed[i-1][1] for i in range(1,len(parsed))):
                fail(400,"Интервалы пересекаются.")
            breaks = [{"start":clock(s),"end":clock(e)} for s,e in parsed]
            updated={"closed":False,"breaks":breaks}
            if replace:updated["replaceBreaks"]=True
            if old.get("work"):updated["work"]=work
        if published or draft:
            effective=day_availability(day,settings,updated)
            for slot in (pub if published else draft)["sessions"]:
                if slot["date"]!=day.isoformat():continue
                if not effective["working"] or any(
                        b["start"]<slot["end"] and slot["start"]<b["end"] for b in effective["breaks"]):
                    fail(409,"Сначала перенеси или убери тренировку в "+slot["start"]+".")
            if not published:
                c.execute("UPDATE td_auth.request_weeks SET saved_days=array_remove(saved_days,%s) WHERE group_id=%s AND week=%s",
                          (day.isoformat(),group_id,week))
        if updated is None:
            c.execute("DELETE FROM td_auth.work_exceptions WHERE group_id=%s AND day=%s",(group_id,day))
            return reply({"ok":True})
        c.execute("""INSERT INTO td_auth.work_exceptions(group_id,day,settings)
            VALUES (%s,%s,%s) ON CONFLICT(group_id,day)
            DO UPDATE SET settings=EXCLUDED.settings,updated_at=now()""",
            (group_id,day,Jsonb(updated)))
        return reply({"ok":True})



def trainer_journal(c,gid,first,following,active,detailed):
    """Online only. Receipts belong to their payment date, charges to the session."""
    from backend.schedules import publication_for
    from backend.attendance import records
    lo,hi=first.isoformat(),following.isoformat()
    days={}
    linked={}
    # A personal receipt can be recorded in a different month than the session.
    # A reversal has the same date and session as its receipt.
    payments=c.execute("""
        WITH latest AS (
            SELECT DISTINCT ON (account_id,session_id) account_id,session_id,kind,payload
            FROM td_auth.personal_payment_events WHERE group_id=%s AND
            payload->>'date'>=%s AND payload->>'date'<%s
            ORDER BY account_id,session_id,revision DESC
        )
        SELECT account_id,session_id,payload FROM latest WHERE kind='receipt'
        """,(gid,lo,hi)).fetchall() if detailed else []
    for r in payments:
        if str(r["account_id"]) in active:
            linked[(str(r["session_id"]),str(r["account_id"]))]=r["payload"]
    now=datetime.now(timezone.utc).timestamp()/60
    week=first-timedelta(days=first.weekday())
    while week<following:
        pub=publication_for(c,gid,week)
        if pub and pub["state"]=="published":
            marks=records(c,gid,week)
            for cancelled,items in ((False,pub["sessions"]),(True,pub.get("cancelledSessions",[]))):
                for session in items:
                    day=session["date"]
                    if not lo<=day<hi:continue
                    kind=session["trainingType"]
                    if not detailed and (cancelled or kind=="window"):continue
                    record=marks.get(session["id"],{})
                    if not detailed:
                        people=[{"name":m["name"],"status":record.get("statuses",{}).get(m["id"])}
                                for m in session["members"]]
                        days.setdefault(day,[]).append({"start":session["start"],"end":session["end"],"people":people})
                        continue
                    event={"start":session["start"],"end":session["end"],"trainingType":kind,
                           "state":"cancelled" if cancelled else "finished" if session["b"]<=now
                           else "ongoing" if session["a"]<=now else "scheduled","people":[]}
                    if session.get("changes"):
                        previous=session["changes"][-1]
                        event["previous"]={k:previous[k] for k in ("date","start")}
                    for m in session["members"]:
                        mid=m["id"]
                        person={"name":m["name"]}
                        if event["state"]=="finished":
                            person["status"]=record.get("statuses",{}).get(mid)
                            if kind=="regular":
                                person["charged"]=bool(record.get("charges",{}).get(mid))
                            elif kind=="personal" and mid in active:
                                receipt=linked.get((session["id"],mid))
                                person["paid"]=bool(receipt)
                                if receipt:
                                    person.update(paidOn=receipt["paidOn"],paidMinor=receipt["amountMinor"])
                        event["people"].append(person)
                    days.setdefault(day,[]).append(event)
        week+=timedelta(days=7)
    for events in days.values():
        events.sort(key=lambda e:(e["start"],e.get("state")=="cancelled",e["end"]))
    # Entries are aggregated per client and type; never attribute a package to
    # one workout. Do not mix a returned receipt with a payment for another day.
    rows=c.execute("""
        WITH events AS (
            SELECT account_id,kind,payload,'regular' AS category FROM td_auth.payment_events WHERE group_id=%s
            UNION ALL
            SELECT account_id,kind,payload,'personal' FROM td_auth.personal_payment_events WHERE group_id=%s
        )
        SELECT e.payload->>'paidOn' AS paid,a.display_name,CASE WHEN %s THEN e.category END AS category,
            SUM((e.payload->>'amountMinor')::bigint * CASE WHEN e.kind='receipt' THEN 1 ELSE -1 END) AS amount,
            SUM((e.payload->>'units')::int * CASE WHEN e.kind='receipt' THEN 1 ELSE -1 END) AS units
        FROM events e JOIN td_auth.accounts a ON a.id=e.account_id
        JOIN td_auth.memberships m ON m.account_id=e.account_id AND m.group_id=%s AND m.role='client'
        WHERE e.payload->>'paidOn'>=%s AND e.payload->>'paidOn'<%s
        GROUP BY 1,a.id,a.display_name,3 ORDER BY 1,a.display_name,3,a.id
    """,(gid,gid,detailed,gid,lo,hi)).fetchall()
    for row in rows:
        if row["amount"]>0:
            payment={"name":row["display_name"],"amountMinor":int(row["amount"])}
            if detailed:payment.update(category=row["category"],units=row["units"])
            days.setdefault(row["paid"],[]).append(payment)
    return {"days":days}


@native_router.get("/groups/{group_id}/calendar/month")
@router.get("/groups/{group_id}/calendar/month")
def month_view(group_id: UUID, request: Request, month: str, journal: bool=False):
    """Read-only published activity. Financial information never enters offline snapshots."""
    from backend.schedules import publication_for, client_sessions
    from backend.attendance import records, active_clients
    first = parse_day(month + "-01")
    following = (first + timedelta(days=31)).replace(day=1)
    days = {}
    with db() as c:
        account = account_of(c, request)
        c.execute("SELECT id FROM td_auth.groups WHERE id=%s FOR SHARE", (group_id,))
        trainer = member_group(c, account, group_id)["role"] == "trainer"
        aid = str(account["id"])
        active = active_clients(c, group_id)
        if trainer:
            return reply(trainer_journal(c,group_id,first,following,active,journal))
        week = first - timedelta(days=first.weekday())
        while week < following:
            pub = publication_for(c, group_id, week)
            if pub and pub["state"] == "published":
                marks = records(c, group_id, week)
                sessions = client_sessions(pub, aid, active)
                for s in sessions:
                    if not s["date"].startswith(month + "-") or s["trainingType"] == "window":
                        continue
                    statuses = marks.get(s["id"], {}).get("statuses", {})
                    people = ([{"name": "Я", "status": statuses.get(aid)}] +
                              [{"name": name} for name in s["partners"]])
                    days.setdefault(s["date"], []).append({"start": s["start"], "end": s["end"], "people": people})
            week += timedelta(days=7)
        return reply({"days": days})
