"""Versioned drafts and explicit, immutable weekly publication history."""
from datetime import timedelta, datetime, timezone
from uuid import UUID,uuid4
from zoneinfo import ZoneInfo
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate
from backend.accounts_db import db
from backend.notifications import emit
from backend.reminders import invalidate
from backend.calendar import day_availability,settings_for,valid_local,parse_day
from backend.requests import collection_week,week_row,lock_group,future_slots,dismiss_request_reminder
from backend.optimizer import solve,overlap


def current_names(c,gid,payload):
    # Resolve the current display names without rewriting historical revisions.
    if not payload:return payload
    names={str(r["id"]):r["display_name"] for r in c.execute("""SELECT a.id,a.display_name
        FROM td_auth.memberships m JOIN td_auth.accounts a ON a.id=m.account_id
        WHERE m.group_id=%s""",(gid,)).fetchall()}
    for key in ("sessions","cancelledSessions"):
        for session in payload.get(key,[]):
            for m in session["members"]:
                if m["id"] in names:m["name"]=names[m["id"]]
    for v in payload.get("unassigned",[]):
        if v["id"] in names:v["name"]=names[v["id"]]
    return payload


def draft_for(c,gid,week):
    row=c.execute("""SELECT revision, payload FROM td_auth.schedule_drafts
        WHERE group_id=%s AND week=%s ORDER BY revision DESC LIMIT 1""",(gid,week)).fetchone()
    return current_names(c,gid,{**row["payload"],"revision":row["revision"]}) if row else None


def review_days(draft):
    return {s["date"] for s in draft["sessions"]+draft["unassigned"]} | set(draft["missingWindows"])


def day_content(draft,date):
    return ([s for s in draft["sessions"] if s["date"]==date],
            [v for v in draft["unassigned"] if v["date"]==date],
            date in draft["missingWindows"])


def save_reviews(c,gid,week,saved):
    c.execute("UPDATE td_auth.request_weeks SET saved_days=%s::text[] WHERE group_id=%s AND week=%s",
              (sorted(saved),gid,week))


def review_state(draft,saved):
    required=review_days(draft)
    return {"required":sorted(required),"saved":sorted(required.intersection(saved)),
            "ready":required.issubset(saved),"revision":draft["revision"]}


@native_router.post("/groups/{group_id}/schedule/review")
def native_review(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return review(group_id,request,data)


@router.post("/groups/{group_id}/schedule/review")
def review(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    date=parse_day(data.get("date")).isoformat()
    with db() as c:
        account=account_of(c,request)
        lock_group(c,group_id,account,True)
        require_unpublished(c,group_id,week)
        draft=draft_for(c,group_id,week)
        if not draft or type(data.get("revision")) is not int or data["revision"]!=draft["revision"]:
            fail(409,"Расписание изменилось. Проверь день ещё раз.")
        if date not in review_days(draft):
            fail(409,"На этот день нет заявок и тренировок.")
        saved=set(week_row(c,group_id,week)["saved_days"]) | {date}
        save_reviews(c,group_id,week,saved)
        return reply(review_state(draft,saved))


def stamp(day,slot,tz):
    def minute(t):
        h,m=map(int,t.split(":"))
        return int(valid_local(day,h*60+m,tz).timestamp()//60)
    return {**slot,"date":day.isoformat(),"a":minute(slot["start"]),"b":minute(slot["end"])}


@native_router.post("/groups/{group_id}/schedule/generate")
def native_generate(group_id: UUID,request: Request,data: dict=Depends(native_json_body)):
    return generate(group_id,request,data)


@router.post("/groups/{group_id}/schedule/generate")
def generate(group_id: UUID,request: Request,data: dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    capacity=data.get("capacity")
    duration=data.get("windowDuration")
    personal=data.get("personalDays")
    if type(capacity) is not int or capacity not in (1,2,3) or type(duration) is not int or duration not in (60,90):
        fail(400,"Проверь вместимость и длительность личного окна.")
    if not isinstance(personal,list) or len(personal)>7 or any(type(d) is not int or not 0<=d<=6 for d in personal) or len(set(personal))!=len(personal):
        fail(400,"Выбери дни личной тренировки.")
    with db() as c:
        a=account_of(c,request)
        # One bounded solve at a time; serialize reservations across groups.
        if not c.execute("SELECT pg_try_advisory_xact_lock(847120703) AS ok").fetchone()["ok"]:
            fail(429,"Уже выполняется расчёт. Повтори позже.")
        lock_group(c,group_id,a,True)
        rate(("schedule:"+str(a["id"]),10))
        require_unpublished(c,group_id,week)
        row=week_row(c,group_id,week)
        # Close and generate in the same transaction. An unsuccessful solve
        # leaves collection open, including reminders and all responses.
        if row and row["closed_at"] is None and data.get("finishCollection") is True:
            if c.execute("""SELECT 1 FROM td_auth.memberships m JOIN td_auth.accounts a ON a.id=m.account_id
                WHERE m.group_id=%s AND m.role='client' AND NOT a.blocked
                AND NOT (m.account_id=ANY(%s::uuid[]))
                AND NOT EXISTS (SELECT 1 FROM td_auth.request_revisions r
                    WHERE r.group_id=m.group_id AND r.account_id=m.account_id AND r.week=%s)
                LIMIT 1""",(group_id,row["excluded_clients"],week)).fetchone():
                fail(409,"Есть клиенты без ответа. Дождись ответа или исключи их из недели.")
            c.execute("UPDATE td_auth.request_weeks SET closed_at=now() WHERE group_id=%s AND week=%s",(group_id,week))
            dismiss_request_reminder(c,group_id,week)
            emit(c,group_id,"requests_closed",f"requests:{week}:close",week)
        elif not row or row["closed_at"] is None:
            fail(409,"Сначала закрой сбор заявок.")
        settings=settings_for(c,group_id)
        snapshot=row["snapshot"]
        if not settings or settings["timezone"]!=snapshot["timezone"] or settings["duration"]!=snapshot["duration"]:
            fail(409,"Часовой пояс или длительность изменились после сбора.")
        prev=draft_for(c,group_id,week)
        revision=prev["revision"] if prev else 0
        if type(data.get("revision")) is not int or data["revision"]!=revision:fail(409,"Черновик изменился. Обнови данные.")
        if revision>=100:fail(429,"Лимит версий черновика.")
        visits,slots,windows,personal_dates,occupied=inputs(c,group_id,week,settings,snapshot,personal,duration)
        try:result=solve(visits,slots,windows,personal_dates,occupied,str(a["id"]),capacity)
        except ValueError:fail(422,"Слишком много вариантов расписания. Уменьши их количество.")
        if result is None:fail(503,"Не удалось получить решение за отведённое время. Черновик не изменён.")
        save_reviews(c,group_id,week,[])
        payload={**result,"reviewRequired":data.get("finishCollection") is True or bool(prev and prev.get("reviewRequired")),"week":week.isoformat(),"timezone":settings["timezone"],"capacity":capacity,
                 "personalDays":sorted(personal),"windowDuration":duration,"createdAt":datetime.now(timezone.utc).isoformat()}
        c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,%s,%s)",
                  (group_id,week,revision+1,Jsonb(payload)))
        return reply({"draft":{**payload,"revision":revision+1}})


def manual_starts(prev, date=None, start=None):
    # Revalidate saved exceptions against current working hours on every edit and approval.
    result={}
    for s in prev["sessions"]:
        if s.get("manualStart") or s.get("manualPersonal"):result.setdefault(s["date"],set()).add(s["start"])
    if date:result.setdefault(date,set()).add(start)
    return result


def inputs(c,group_id,week,settings,snapshot,personal,duration,extra=None):
    tz=ZoneInfo(settings["timezone"])
    today=datetime.now(tz).date()
    if week+timedelta(days=6)<today:fail(409,"Неделя уже закончилась.")
    visits=current_visits(c,group_id,week)
    overrides={r["day"]:r["settings"] for r in c.execute("""SELECT day,settings FROM td_auth.work_exceptions
        WHERE group_id=%s AND day BETWEEN %s AND %s""",(group_id,week,week+timedelta(days=6))).fetchall()}
    allowed={d["date"]:{s["start"] for s in d["slots"]} for d in future_slots(snapshot)}
    slots=[];windows=[]
    now=int(datetime.now(timezone.utc).timestamp()//60)
    personal_dates=[(week+timedelta(days=i)).isoformat() for i in sorted(personal)]
    for i in range(7):
        day=week+timedelta(days=i)
        custom=(extra or {}).get(day.isoformat(),set())
        for s in day_availability(day,settings,overrides.get(day),custom)["slots"]:
            if s["start"] in custom or s["start"] in allowed.get(day.isoformat(),set()):
                v=stamp(day,s,tz)
                if v["a"]>now:slots.append(v)
        if i in personal and settings["days"][i]["enabled"]:
            for s in day_availability(day,{**settings,"duration":duration},overrides.get(day))["slots"]:
                v=stamp(day,s,tz)
                if v["a"]>now:windows.append(v)
    return visits,slots,windows,personal_dates,other_reservations(c,group_id,week)


def other_reservations(c,group_id,week):
    occupied=[]
    # Latest drafts in other groups, including different time zones.
    # Do not expose their identities or contents to this group.
    for other in c.execute("""SELECT DISTINCT ON (d.group_id,d.week) d.payload,g.owner_id
        FROM td_auth.schedule_drafts d JOIN td_auth.groups g ON g.id=d.group_id
        WHERE (d.group_id<>%s OR d.week<>%s) AND d.week BETWEEN %s AND %s
        ORDER BY d.group_id,d.week,d.revision DESC""",(group_id,week,week-timedelta(days=8),week+timedelta(days=8))).fetchall():
        for s in other["payload"]["sessions"]:
            occupied.append({"a":s["a"],"b":s["b"],"people":{str(other["owner_id"]),*(m["id"] for m in s["members"])}})
    return occupied


def lesson_length(data,operation):
    value=data.get("lessonMinutes")
    if value is not None and (operation not in ("addPersonal","addRegular") or type(value) is not int or value not in (30,45,60,90,120)):
        fail(400,"Проверь длительность тренировки.")
    return value


def lesson_resolver(c,gid,settings):
    # The start must already have passed the regular availability checks.
    cache={}
    def resolve(slot,length):
        if not length:return slot
        day=parse_day(slot["date"])
        if day not in cache:
            row=c.execute("SELECT settings FROM td_auth.work_exceptions WHERE group_id=%s AND day=%s",(gid,day)).fetchone()
            cache[day]=row["settings"] if row else None
        options=day_availability(day,{**settings,"duration":length},cache[day],[slot["start"]])["slots"]
        target=next((v for v in options if v["start"]==slot["start"]),None)
        if not target:fail(409,"Тренировка выходит за рабочее время или попадает на перерыв.")
        return {**stamp(day,target,ZoneInfo(settings["timezone"])),"lessonMinutes":length}
    return resolve


def manual_payload(prev,visits,slots,windows,personal_dates,occupied,trainer,operation,index,date,start,kind,members,target_index=None,roster=None,manual_time=False,resolve=None,length=None):
    """Validate all assignments against fresh data; a revision identifies the exact list/index."""
    sessions=[{**s} for s in prev["sessions"]]
    def transferred(source,mid):
        person=next((m for m in source["members"] if m["id"]==mid),None)
        if not person:return {"id":mid}
        if manual_time and not source.get("manualPersonal") and not person.get("extraRegular"):
            return {**person,"requestDate":person.get("requestDate",source["date"])}
        return person
    if operation=="clear":
        sessions=[]
    elif operation=="delete":
        sessions.pop(index)
    elif operation in ("addPersonal","addRegular"):
        if len(members)!=1:fail(400,"Выбери одного клиента.")
        if operation=="addRegular":
            sessions.append({"date":date,"start":start,"trainingType":"regular","manualStart":True,
                             "members":[{"id":members[0],"extraRegular":True}]})
        else:
            sessions.append({"date":date,"start":start,"trainingType":"personal","manualPersonal":True,"members":[{"id":members[0]}]})
        if length:sessions[-1]["lessonMinutes"]=length
    elif operation=="removeMember":
        source=sessions[index]
        if members[0] not in [m["id"] for m in source["members"]]:fail(409,"Участник не найден.")
        source["members"]=[m for m in source["members"] if m["id"]!=members[0]]
        if not source["members"]:sessions.pop(index)
    elif operation in ("add","replace"):
        replacement={"date":date,"start":start,"trainingType":kind,"members":[{"id":m} for m in members]}
        if operation=="add":sessions.append(replacement)
        else:
            source=sessions[index]
            if kind==source["trainingType"]:
                if source.get("lessonMinutes"):replacement["lessonMinutes"]=source["lessonMinutes"]
                replacement["members"]=[transferred(source,m) for m in members]
                if source.get("manualPersonal") and members==[m["id"] for m in source["members"]]:
                    replacement["manualPersonal"]=True
            if manual_time or source.get("manualStart"):replacement["manualStart"]=True
            sessions[index]=replacement
    elif operation=="moveMember":
        source=sessions[index]
        kind=source["trainingType"]
        date=date or source["date"]
        if kind not in ("regular","personal") or (date==source["date"] and start==source["start"]) or members[0] not in [m["id"] for m in source["members"]]:
            fail(409,"Выбери участника и другое время.")
        moving=transferred(source,members[0])
        target=next((s for s in sessions if s["date"]==date and s["start"]==start),None)
        if target is not None and (kind!="regular" or target["trainingType"]!="regular"):
            fail(409,"Персональную тренировку или личное окно нельзя объединять.")
        source["members"]=[m for m in source["members"] if m["id"]!=members[0]]
        if not source["members"]:sessions.pop(index)
        if target is None:
            target={"date":date,"start":start,"trainingType":kind,"members":[]}
            if source.get("lessonMinutes"):target["lessonMinutes"]=source["lessonMinutes"]
            if source.get("manualPersonal"):target["manualPersonal"]=True
            sessions.append(target)
        if manual_time:target["manualStart"]=True
        target["members"]=[*target["members"],moving]
    elif operation=="swap":
        if type(target_index) is not int or not 0<=target_index<len(sessions) or target_index==index:
            fail(400,"Выбери другую тренировку.")
        source,target=sessions[index],sessions[target_index]
        if source["date"]!=target["date"] or any(s["trainingType"] not in ("regular","personal") for s in (source,target)):
            fail(409,"Выбери тренировку с участниками в тот же день.")
        if manual_time:
            for item in (source,target):
                item["members"]=[transferred(item,m["id"]) for m in item["members"]]
                item["manualStart"]=True
        source["start"],target["start"]=target["start"],source["start"]
    elif operation in ("merge","split"):
        source=sessions[index]
        if source["trainingType"]!="regular":fail(409,"Объединять и разделять можно только обычные тренировки.")
        if operation=="merge":
            if type(target_index) is not int or not 0<=target_index<len(sessions) or target_index==index:
                fail(400,"Выбери другую тренировку.")
            target=sessions[target_index]
            if target["trainingType"]!="regular" or target["date"]!=source["date"]:
                fail(409,"Выбери обычную тренировку в тот же день.")
            if manual_time:
                source["members"]=[transferred(source,m["id"]) for m in source["members"]]
            target["members"]=[*target["members"],*source["members"]]
            sessions.pop(index)
        else:
            ids=[m["id"] for m in source["members"]]
            if len(members)!=1 or members[0] not in ids or len(ids)<2:
                fail(409,"Выбери одного участника для отдельной тренировки.")
            moving=transferred(source,members[0])
            source["members"]=[m for m in source["members"] if m["id"]!=members[0]]
            sessions.append({"date":source["date"],"start":start,"trainingType":"regular","members":[moving]})
    slotmap={(s["date"],s["start"]):s for s in slots}
    windowmap={(s["date"],s["start"]):s for s in windows}
    requested={(v["id"],v["date"]):v for v in visits}
    assigned=set();seen_windows=set();result=[];actual=set()
    for old in sessions:
        day=old["date"];kind=old["trainingType"]
        slot=(windowmap if kind=="window" else slotmap).get((day,old["start"]))
        if slot is None:fail(409,"Время вне доступного графика или уже прошло. Удали занятие либо выбери другое время.")
        if old.get("lessonMinutes"):slot=resolve(slot,old["lessonMinutes"])
        ids=[m["id"] for m in old["members"]]
        people={trainer,*ids}
        if any(people.intersection(o["people"]) and overlap(slot,o) for o in occupied):
            fail(409,"Пересечение с занятием тренера или клиента в другой группе.")
        if any(overlap(slot,o) for o in result):fail(409,"Тренировки пересекаются по времени.")
        if kind=="window":
            if ids or day not in personal_dates or day in seen_windows:fail(409,"Недопустимое личное окно.")
            seen_windows.add(day)
        elif kind not in ("personal","regular") or not 1<=len(ids)<=(1 if kind=="personal" else prev["capacity"]) or len(set(ids))!=len(ids):
            fail(409,"Проверь формат и вместимость тренировки.")
        names=[]
        for person in old["members"]:
            id=person["id"]
            if person.get("extraRegular") and kind=="regular":
                v=(roster or {}).get(id)
                if not v:fail(409,"Клиент больше недоступен для дополнительной тренировки.")
                names.append({**v,"extraRegular":True})
                continue
            if old.get("manualPersonal") and kind=="personal":
                v=(roster or {}).get(id)
                if not v:fail(409,"Клиент больше не доступен для персональной тренировки.")
                # Extra lessons do not consume the client's weekly request.
                names.append({"id":id,"name":v["name"]})
                continue
            if (id,day) in actual:fail(409,"Клиент уже назначен на этот день.")
            actual.add((id,day))
            key=(id,person.get("requestDate",day));v=requested.get(key)
            if not v or v["trainingType"]!=kind or ("requestDate" not in person and slot["start"] not in v["times"]):
                fail(409,"Клиент не выбирал это время или больше недоступен.")
            if key in assigned:fail(409,"Клиент уже назначен на этот день.")
            assigned.add(key);names.append({"id":id,"name":v["name"]})
            if "requestDate" in person:names[-1]["requestDate"]=key[1]
        result.append({**slot,"trainingType":kind,"members":names,**({"manualPersonal":True} if old.get("manualPersonal") else {})})
        if old.get("manualStart"):result[-1]["manualStart"]=True
    for s in result:
        if s["trainingType"]=="window":
            same=[t for t in result if t["date"]==s["date"] and t["trainingType"]!="window"]
            if not any(t["b"]<=s["a"] for t in same) or not any(t["a"]>=s["b"] for t in same):
                fail(409,"Личное окно должно находиться между занятиями. Сначала убери или перенеси окно.")
    missing=[{"id":v["id"],"name":v["name"],"date":v["date"],"times":v["times"],"reason":"manual"} for v in visits if (v["id"],v["date"]) not in assigned]
    return {**{k:v for k,v in prev.items() if k!="revision"},"status":"manual","provenLevels":0,
            "sessions":sorted(result,key=lambda s:(s["a"],s["b"])),"assigned":len(assigned.intersection(requested)),"requested":len(visits),
            "unassigned":missing,"missingWindows":[d for d in personal_dates if d not in seen_windows],
            "createdAt":datetime.now(timezone.utc).isoformat()}


@native_router.post("/groups/{group_id}/schedule/edit")
def native_edit(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return edit(group_id,request,data)


@router.post("/groups/{group_id}/schedule/edit")
def edit(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    operation=data.get("operation")
    if operation not in ("add","replace","delete","clear","merge","split","swap","moveMember","removeMember","addPersonal","addRegular"):fail(400,"Неизвестное действие.")
    with db() as c:
        a=account_of(c,request)
        if not c.execute("SELECT pg_try_advisory_xact_lock(847120703) AS ok").fetchone()["ok"]:
            fail(429,"Уже выполняется изменение расписания. Повтори позже.")
        lock_group(c,group_id,a,True)
        rate(("schedule-edit:"+str(a["id"]),60))
        require_unpublished(c,group_id,week)
        prev=draft_for(c,group_id,week)
        if not prev or type(data.get("revision")) is not int or data["revision"]!=prev["revision"]:
            fail(409,"Черновик изменился. Обнови данные.")
        if prev["revision"]>=100:fail(429,"Лимит версий черновика.")
        row=week_row(c,group_id,week)
        settings=settings_for(c,group_id)
        if not row or row["closed_at"] is None:fail(409,"Сначала закрой сбор заявок.")
        snapshot=row["snapshot"]
        if operation=="clear":
            # Always allow a trainer to release stale reservations, even after graph/timezone changes.
            dates=[(week+timedelta(days=i)).isoformat() for i in prev["personalDays"]]
            payload=manual_payload(prev,current_visits(c,group_id,week),[],[],dates,[],str(a["id"]),"clear",None,None,None,None,[])
            save_reviews(c,group_id,week,[])
            revision=prev["revision"]+1
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,%s,%s)",(group_id,week,revision,Jsonb(payload)))
            return reply({"draft":{**payload,"revision":revision}})
        if not settings or settings["timezone"]!=snapshot["timezone"] or settings["duration"]!=snapshot["duration"]:
            fail(409,"Часовой пояс или длительность изменились после сбора.")
        if week+timedelta(days=6)<datetime.now(ZoneInfo(settings["timezone"])).date():
            fail(409,"Неделя уже закончилась.")
        index=data.get("index")
        if operation in ("replace","delete","merge","split","swap","moveMember","removeMember") and (type(index) is not int or not 0<=index<len(prev["sessions"])):
            fail(400,"Занятие не найдено.")
        date=start=kind=None;members=[]
        if operation in ("add","replace","addPersonal","addRegular"):
            day=parse_day(data.get("date"))
            if not week<=day<=week+timedelta(days=6):fail(400,"Дата вне выбранной недели.")
            date=day.isoformat();start=data.get("start");kind=data.get("trainingType");members=data.get("members")
            if not isinstance(start,str) or len(start)!=5 or kind not in ("regular","personal","window") or not isinstance(members,list) or len(members)>3 or any(not isinstance(m,str) for m in members):
                fail(400,"Проверь время и участников.")
            try:members=[str(UUID(m)) for m in members]
            except ValueError:fail(400,"Некорректный участник.")
        elif operation in ("split","moveMember","removeMember"):
            if operation=="moveMember" and "date" in data:
                date=parse_day(data["date"]).isoformat()
            start="00:00" if operation=="removeMember" else data.get("start");members=data.get("members")
            if not isinstance(start,str) or len(start)!=5 or not isinstance(members,list) or len(members)!=1 or not isinstance(members[0],str):
                fail(400,"Выбери время и одного участника.")
            try:members=[str(UUID(members[0]))]
            except ValueError:fail(400,"Некорректный участник.")
        manual=data.get("manualTime") is True and operation in ("moveMember","replace","swap","merge")
        extra=manual_starts(prev,date or prev["sessions"][index]["date"],start) if (manual and operation in ("moveMember","replace")) or operation in ("addPersonal","addRegular") else manual_starts(prev)
        visits,slots,windows,personal_dates,occupied=inputs(c,group_id,week,settings,snapshot,prev["personalDays"],prev["windowDuration"],extra)
        payload=manual_payload(prev,visits,slots,windows,personal_dates,occupied,str(a["id"]),operation,index,date,start,kind,members,data.get("targetIndex"),personal_roster(c,group_id,row),manual,lesson_resolver(c,group_id,settings),lesson_length(data,operation))
        saved=[d for d in row["saved_days"] if day_content(prev,d)==day_content(payload,d)]
        save_reviews(c,group_id,week,saved)
        revision=prev["revision"]+1
        c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,%s,%s)",(group_id,week,revision,Jsonb(payload)))
        return reply({"draft":{**payload,"revision":revision}})


def current_visits(c,group_id,week):
    requests=c.execute("""SELECT DISTINCT ON (r.account_id)
        r.account_id,a.display_name,r.training_type,r.selections,r.no_training
        FROM td_auth.request_revisions r JOIN td_auth.memberships m
        ON m.group_id=r.group_id AND m.account_id=r.account_id AND m.role='client'
        JOIN td_auth.accounts a ON a.id=r.account_id
        WHERE r.group_id=%s AND r.week=%s ORDER BY r.account_id,r.revision DESC""",(group_id,week)).fetchall()
    visits=[{"id":str(r["account_id"]),"name":r["display_name"],"date":d,"times":times,"trainingType":r["training_type"]}
            for r in requests if not r["no_training"] for d,times in sorted(r["selections"].items()) if times]
    return visits


def publication_for(c,gid,week):
    row=c.execute("""SELECT revision,draft_revision,payload FROM td_auth.schedule_publications
        WHERE group_id=%s AND week=%s ORDER BY revision DESC LIMIT 1""",(gid,week)).fetchone()
    return current_names(c,gid,{**row["payload"],"revision":row["revision"],"draftRevision":row["draft_revision"]}) if row else None


def can_withdraw(pub,now=None):
    if not pub or pub["state"]!="published":return False
    if now is None:now=int(datetime.now(timezone.utc).timestamp()//60)
    # Once any interval starts, preserve it for future attendance/history.
    return all(s["a"]>now for s in pub["sessions"])


def publication_summary(pub):
    if not pub:return None
    return {k:pub[k] for k in ("state","revision","draftRevision","timezone","publishedAt")} | {"canWithdraw":can_withdraw(pub)}


def publication_result(pub):
    return {"publication":publication_summary(pub),"publishedSessions":pub["sessions"] if pub["state"]=="published" else [],
            "cancelledSessions":pub.get("cancelledSessions",[]) if pub["state"]=="published" else []}


def require_unpublished(c,gid,week):
    pub=publication_for(c,gid,week)
    if pub and pub["state"]=="published":
        fail(409,"Расписание уже утверждено. До начала занятий можно вернуть неделю в черновик.")


def client_sessions(pub,aid,active,cancelled=False):
    # Minimal per-client projection. No IDs of other members, no unassigned visits,
    # other sessions, personal windows, draft stats, or internal UTC reservations.
    if not pub or pub["state"]!="published":return []
    return [{"id":s["id"],"date":s["date"],"start":s["start"],"end":s["end"],
             "trainingType":s["trainingType"],"partners":[m["name"] for m in s["members"] if m["id"]!=aid and m["id"] in active],
             **({"cancelled":True} if cancelled else {}),
             **({"previous":s["changes"][-1]} if s.get("changes") else {})}
            for s in (pub.get("cancelledSessions",[]) if cancelled else pub["sessions"]) if s["trainingType"]!="window" and any(m["id"]==aid for m in s["members"])]


def history_event(row):
    payload=row["payload"]
    changed=payload.get("lastChange")
    if payload["state"]=="withdrawn":
        operation,at="withdrawn",payload["withdrawnAt"]
    elif changed:
        operation,at=changed["operation"],payload["changedAt"]
    else:
        operation,at="published",payload["publishedAt"]
    return {"revision":row["revision"],"operation":operation,"at":at,"timezone":payload["timezone"]}


@native_router.get("/groups/{group_id}/schedule/history")
@router.get("/groups/{group_id}/schedule/history")
def publication_history(group_id: UUID, request: Request, week: str,
                        before: int | None=None, revision: int | None=None):
    """Read published snapshots only; clients receive solely their affected versions."""
    chosen=collection_week(week)
    if (before is not None and not 1<=before<=2147483647 or
        revision is not None and not 1<=revision<=2147483647 or
        before is not None and revision is not None):
        fail(400,"Некорректная версия истории.")
    with db() as c:
        account=account_of(c,request)
        g=lock_group(c,group_id,account)
        trainer=g["role"]=="trainer"
        query="""SELECT p.revision,p.payload FROM td_auth.schedule_publications p
            WHERE p.group_id=%s AND p.week=%s"""
        args=[group_id,chosen]
        if not trainer:
            # Publication/withdrawal affects the participant's active slots only.
            # Amendments affect only the targeted session, including cancellations.
            query+=""" AND (EXISTS (SELECT 1 FROM jsonb_array_elements(
                CASE WHEN p.payload->>'state'='withdrawn' OR NOT (p.payload ? 'lastChange')
                     THEN p.payload->'sessions'
                     ELSE (p.payload->'sessions') || COALESCE(p.payload->'cancelledSessions','[]'::jsonb) END
                ) AS s(value)
                WHERE s.value->'members' @> %s
                AND s.value->>'trainingType'<>'window'
                AND (p.payload->>'state'='withdrawn' OR NOT (p.payload ? 'lastChange')
                     OR s.value->>'id'=p.payload->'lastChange'->>'sessionId'
                     OR s.value->>'id'=p.payload->'lastChange'->>'sourceId'))
                OR (p.payload->>'state'='published' AND p.payload->'lastChange'->>'operation'='replaceMember'
                    AND p.payload->'lastChange'->>'removedMemberId'=%s))"""
            args.extend((Jsonb([{"id":str(account["id"])}]),str(account["id"])))
        if revision is not None:
            row=c.execute(query+" AND p.revision=%s",(*args,revision)).fetchone()
            if not row:fail(404,"Версия расписания не найдена.")
            payload=row["payload"]
            event=history_event(row)
            # A withdrawn snapshot is explicitly shown as the last state before
            # withdrawal, never as an active calendar. No draft or attendance data.
            if trainer:
                def trainer_session(s):
                    result={k:s[k] for k in ("id","date","start","end","trainingType")}
                    result["members"]=[m["name"] for m in s["members"]]
                    if s.get("changes"):result["previous"]=s["changes"][-1]
                    return result
                sessions=[trainer_session(s) for s in payload["sessions"]]
                cancelled=[{**trainer_session(s),"cancelled":True} for s in payload.get("cancelledSessions",[])]
            else:
                active={str(r["account_id"]) for r in c.execute("""SELECT account_id
                    FROM td_auth.memberships WHERE group_id=%s AND role='client'""",(group_id,)).fetchall()}
                snapshot={**payload,"state":"published"}
                sessions=client_sessions(snapshot,str(account["id"]),active)
                cancelled=client_sessions(snapshot,str(account["id"]),active,cancelled=True)
                change=payload.get("lastChange",{})
                if event["operation"]=="replaceMember" and change.get("removedMemberId")==str(account["id"]):
                    former=next((s for s in payload["sessions"] if s["id"]==change.get("sessionId")),None)
                    if former:
                        cancelled.append({**{k:former[k] for k in ("id","date","start","end","trainingType")},
                                          "partners":[],"cancelled":True})
            return reply({"event":event,"sessions":sessions,"cancelledSessions":cancelled,
                          "affectedSessionId":payload.get("lastChange",{}).get("sessionId")
                          if event["operation"] in ("move","cancel","replaceMember","addPersonal","addRegular","book") else None})
        if before is not None:
            query+=" AND p.revision<%s"
            args.append(before)
        rows=c.execute(query+" ORDER BY p.revision DESC LIMIT 21",args).fetchall()
        return reply({"items":[history_event(r) for r in rows[:20]],
                      "next":rows[19]["revision"] if len(rows)>20 else None})


@native_router.post("/groups/{group_id}/schedule/publish")
def native_publish(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return publish(group_id,request,data)


@router.post("/groups/{group_id}/schedule/publish")
def publish(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    expected=data.get("publicationRevision")
    revision=data.get("revision")
    if type(expected) is not int or expected<0 or type(revision) is not int or revision<1 or type(data.get("acceptIncomplete")) is not bool:
        fail(400,"Проверь версию и подтверждение недели.")
    with db() as c:
        a=account_of(c,request)
        if not c.execute("SELECT pg_try_advisory_xact_lock(847120703) AS ok").fetchone()["ok"]:
            fail(429,"Уже выполняется изменение расписания. Повтори позже.")
        lock_group(c,group_id,a,True)
        rate(("schedule-publish:"+str(a["id"]),30))
        pub=publication_for(c,group_id,week)
        current=pub["revision"] if pub else 0
        if pub and pub["state"]=="published":
            if pub["draftRevision"]==revision and expected in (current-1,current):
                return reply(publication_result(pub))
            fail(409,"Расписание уже утверждено.")
        if expected!=current:fail(409,"Расписание изменилось. Обнови данные.")
        prev=draft_for(c,group_id,week)
        if not prev or revision!=prev["revision"]:fail(409,"Черновик изменился. Обнови данные.")
        row=week_row(c,group_id,week)
        if (prev.get("reviewRequired") or data.get("reviewDays") is True) and not review_days(prev).issubset(row["saved_days"]):
            fail(409,"Сначала сохрани дни с красными точками.")
        settings=settings_for(c,group_id)
        if not row or row["closed_at"] is None:fail(409,"Сначала закрой сбор заявок.")
        snapshot=row["snapshot"]
        if not settings or settings["timezone"]!=snapshot["timezone"] or settings["duration"]!=snapshot["duration"]:
            fail(409,"Часовой пояс или длительность изменились после сбора.")
        visits,slots,windows,personal_dates,occupied=inputs(c,group_id,week,settings,snapshot,prev["personalDays"],prev["windowDuration"],manual_starts(prev))
        checked=manual_payload(prev,visits,slots,windows,personal_dates,occupied,str(a["id"]),"validate",None,None,None,None,[],roster=personal_roster(c,group_id,row),resolve=lesson_resolver(c,group_id,settings))
        if {(v["id"],v["date"]) for v in checked["unassigned"]}!={(v["id"],v["date"]) for v in prev["unassigned"]} or checked["missingWindows"]!=prev["missingWindows"]:
            fail(409,"Состав заявок изменился. Проверь черновик перед утверждением.")
        if (checked["unassigned"] or checked["missingWindows"]) and not data["acceptIncomplete"]:
            fail(409,"Остались нераспределённые заявки или личные окна. Подтверди неполное расписание.")
        sessions=[{**s,"id":str(uuid4())} for s in checked["sessions"]]
        payload={"state":"published","timezone":settings["timezone"],"sessions":sessions,
                 "publishedAt":datetime.now(timezone.utc).isoformat()}
        c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,%s,%s,%s)",
                  (group_id,week,current+1,revision,Jsonb(payload)))
        emit(c,group_id,"schedule_published",f"publication:{week}:{current+1}",week)
        return reply(publication_result({**payload,"revision":current+1,"draftRevision":revision}))


@native_router.post("/groups/{group_id}/schedule/withdraw")
def native_withdraw(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return withdraw(group_id,request,data)


@router.post("/groups/{group_id}/schedule/withdraw")
def withdraw(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    expected=data.get("publicationRevision")
    if type(expected) is not int or expected<1:fail(400,"Проверь версию расписания.")
    with db() as c:
        a=account_of(c,request)
        if not c.execute("SELECT pg_try_advisory_xact_lock(847120703) AS ok").fetchone()["ok"]:
            fail(429,"Уже выполняется изменение расписания. Повтори позже.")
        lock_group(c,group_id,a,True)
        rate(("schedule-publish:"+str(a["id"]),30))
        pub=publication_for(c,group_id,week)
        if not pub:fail(409,"Расписание ещё не утверждено.")
        current=pub["revision"]
        if pub["state"]=="withdrawn" and expected in (current-1,current):
            return reply(publication_result(pub))
        if current!=expected or pub["state"]!="published":
            fail(409,"Расписание изменилось. Обнови данные.")
        if not can_withdraw(pub):
            fail(409,"Занятия уже начались. Вернуть всю неделю в черновик нельзя.")
        payload={k:v for k,v in pub.items() if k not in ("revision","draftRevision")}
        payload.update(state="withdrawn",withdrawnAt=datetime.now(timezone.utc).isoformat())
        c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,%s,%s,%s)",
                  (group_id,week,current+1,pub["draftRevision"],Jsonb(payload)))
        invalidate(c,group_id,week)
        emit(c,group_id,"schedule_withdrawn",f"publication:{week}:{current+1}",week)
        return reply(publication_result({**payload,"revision":current+1,"draftRevision":pub["draftRevision"]}))


def personal_roster(c,gid,row):
    return {str(r["id"]):{"id":str(r["id"]),"name":r["display_name"]}
            for r in c.execute("""SELECT a.id,a.display_name FROM td_auth.memberships m
                JOIN td_auth.accounts a ON a.id=m.account_id
                WHERE m.group_id=%s AND m.role='client' AND NOT a.blocked ORDER BY a.display_name,a.id""",
                (gid,)).fetchall() if r["id"] not in row["excluded_clients"]}


def replacement_clients(c,group_id):
    """Live trainer-only roster; current format, never medical or payment data."""
    return [{"id":str(r["account_id"]),"name":r["display_name"],"trainingType":r["training_type"]}
            for r in c.execute("""SELECT m.account_id,a.display_name,COALESCE(f.training_type,'regular') AS training_type
                FROM td_auth.memberships m JOIN td_auth.accounts a ON a.id=m.account_id
                LEFT JOIN td_auth.client_training_formats f ON f.group_id=m.group_id AND f.account_id=m.account_id
                WHERE m.group_id=%s AND m.role='client' ORDER BY a.display_name,m.account_id""",(group_id,)).fetchall()]


def replace_published_member(pub,session_id,removed_id,new_member,confirmed,visits,slots,occupied,trainer,now,capacity):
    """Replace exactly one future participant without changing the interval or tariff."""
    original=next((s for s in pub["sessions"] if s["id"]==session_id),None)
    if not original or original["a"]<=now:fail(409,"Занятие уже началось, отменено или изменилось.")
    kind=original["trainingType"]
    if kind not in ("regular","personal"):fail(409,"Личное окно тренера нельзя редактировать этим действием.")
    old_ids={m["id"] for m in original["members"]}
    if removed_id not in old_ids or not new_member or new_member["id"] in old_ids or new_member["trainingType"]!=kind:
        fail(409,"Выбери другого активного клиента с тем же форматом тренировки.")
    if not 1<=len(old_ids)<=(1 if kind=="personal" else capacity) or len(old_ids)!=len(original["members"]):
        fail(409,"Недопустимая вместимость тренировки.")
    chosen=next((slot for slot in slots if slot["date"]==original["date"] and slot["start"]==original["start"] and
                 slot["a"]==original["a"] and slot["b"]==original["b"]),None)
    if not chosen or chosen["a"]<=now:fail(409,"Время тренировки больше недоступно.")
    new_id=new_member["id"]
    requested=any(v["id"]==new_id and v["date"]==original["date"] and v["trainingType"]==kind and original["start"] in v["times"] for v in visits)
    if not requested and not confirmed:fail(409,"Клиент не выбирал это время. Подтверди замену вне заявки.")
    ids=(old_ids-{removed_id})|{new_id}
    rest=[s for s in pub["sessions"] if s["id"]!=session_id]
    if any(overlap(chosen,s) for s in rest):fail(409,"Тренировки пересекаются по времени.")
    ordinary={new_id if m["id"]==removed_id else m["id"] for m in original["members"] if not m.get("extraRegular")}
    if not original.get("manualPersonal") and any(not s.get("manualPersonal") and s["date"]==original["date"] and ordinary.intersection(m["id"] for m in s["members"] if not m.get("extraRegular")) for s in rest):
        fail(409,"Участник уже назначен на этот день.")
    if any({trainer,*ids}.intersection(o["people"]) and overlap(chosen,o) for o in occupied):
        fail(409,"Пересечение с занятием тренера или клиента в другой группе.")
    replacement={"id":new_id,"name":new_member["name"]}
    if any(m["id"]==removed_id and m.get("extraRegular") for m in original["members"]):
        replacement["extraRegular"]=True
    changed={**original,"members":[replacement if m["id"]==removed_id else m for m in original["members"]]}
    return sorted([*rest,changed],key=lambda s:(s["a"],s["id"])),list(pub.get("cancelledSessions",[]))


def swap_lessons(pub,left,right,slots,occupied,trainer,now,roster):
    # Both original intervals stay occupied, so no window can lose its neighbours.
    if not left or not right or left==right or left["date"]!=right["date"]:
        fail(409,"Выбери две тренировки одного дня.")
    moved=[]
    for src,dst in ((left,right),(right,left)):
        if src["trainingType"] not in ("regular","personal") or src["a"]<=now or src["b"]-src["a"]!=dst["b"]-dst["a"]:
            fail(409,"Можно менять местами только будущие занятия одинаковой длительности.")
        if not any((v["a"],v["b"])==(dst["a"],dst["b"]) for v in slots):
            fail(409,"Время вне доступного графика.")
        ids={m["id"] for m in src["members"]}
        if not ids.issubset(roster) or any({trainer,*ids}.intersection(o["people"]) and overlap(dst,o) for o in occupied):
            fail(409,"Участник недоступен или занят в другой группе.")
        moved.append({**src,**{k:dst[k] for k in ("a","b","start","end")},"manualStart":True,
            "changes":[*src.get("changes",[]),{k:src[k] for k in ("date","start","end")}],
            "members":[m if src.get("manualPersonal") or m.get("extraRegular") else {**m,"requestDate":m.get("requestDate",src["date"])} for m in src["members"]]})
    return sorted([s for s in pub["sessions"] if s not in (left,right)]+moved,key=lambda s:s["a"])


def revise_session(pub,session_id,operation,date,start,visits,slots,windows,occupied,trainer,now,manual_time=False,capacity=None):
    """Only alter the selected future interval; unchanged and started sessions remain immutable."""
    sessions=list(pub["sessions"])
    original=next((s for s in sessions if s["id"]==session_id),None)
    if original is None:fail(409,"Занятие уже отменено или изменилось. Обнови календарь.")
    if original["a"]<=now:fail(409,"Начавшееся занятие нельзя переносить или отменять.")
    rest=[s for s in sessions if s["id"]!=session_id]
    cancelled=list(pub.get("cancelledSessions",[]))
    affected={original["date"]}
    if operation=="cancel":
        cancelled.append({**original,"cancelled":True})
    else:
        kind=original["trainingType"]
        chosen=next((s for s in (windows if kind=="window" else slots) if s["date"]==date and s["start"]==start),None)
        if chosen is None or chosen["a"]<=now:fail(409,"Выбранное время вне доступного графика или уже прошло.")
        ids={m["id"] for m in original["members"]}
        extras={m["id"] for m in original["members"] if m.get("extraRegular")}
        if manual_time and kind!="window":
            original={**original,"manualStart":True,"members":[
                {**m,"requestDate":m.get("requestDate",original["date"])} if not original.get("manualPersonal") and not m.get("extraRegular") else m
                for m in original["members"]]}
        for aid in ids-extras:
            if manual_time:
                if not original.get("manualPersonal") and not any(v["id"]==aid and v["trainingType"]==kind for v in visits):
                    fail(409,"Участник больше недоступен.")
            elif not original.get("manualPersonal") and not any(v["id"]==aid and v["date"]==date and v["trainingType"]==kind and start in v["times"] for v in visits):
                fail(409,"Не все участники выбирали это время или доступны.")
        join=next((s for s in rest if s["a"]==chosen["a"] and s["b"]==chosen["b"]),None)
        if join and capacity and manual_time and kind==join["trainingType"]=="regular":
            if len(join["members"])+len(ids)>capacity:fail(409,"В этой тренировке нет свободных мест.")
            if ids.intersection(m["id"] for m in join["members"]):fail(409,"Клиент уже записан на это время.")
            rest.remove(join)
        else:
            join=None
        if any(overlap(chosen,s) for s in rest):
            fail(409,"Время занято. Для объединения выбери то же начало обычной тренировки.")
        if any({trainer,*ids}.intersection(o["people"]) and overlap(chosen,o) for o in occupied):
            fail(409,"Пересечение с занятием тренера или клиента в другой группе.")
        if not original.get("manualPersonal") and any(not s.get("manualPersonal") and s["date"]==date and (kind=="window" and s["trainingType"]=="window" or (ids-extras).intersection(m["id"] for m in s["members"] if not m.get("extraRegular"))) for s in rest):
            fail(409,"Участник или личное окно уже назначены на этот день.")
        if (original["date"],original["start"],original["a"],original["b"])==(date,start,chosen["a"],chosen["b"]):
            fail(409,"Выбери другое время.")
        previous={k:original[k] for k in ("date","start","end")}
        if join:
            rest.append({**join,"members":[*join["members"],*original["members"]]})
        else:
            rest.append({**original,**chosen,"changes":[*original.get("changes",[]),previous]})
        affected.add(date)
    for s in rest:
        if s["trainingType"]=="window" and s["date"] in affected and s["a"]>now:
            same=[t for t in rest if t["date"]==s["date"] and t["trainingType"]!="window"]
            if not any(t["b"]<=s["a"] for t in same) or not any(t["a"]>=s["b"] for t in same):
                fail(409,"Личное окно должно быть между занятиями. Сначала перенеси или отмени окно.")
    return sorted(rest,key=lambda s:(s["a"],s["id"])),sorted(cancelled,key=lambda s:(s["a"],s["id"]))


def booking_target(pub,slot,kind,capacity,occupied,trainer,member):
    """False means blocked. None is a free interval, a session means join it."""
    if any(overlap(slot,o) and {trainer,member}.intersection(o["people"]) for o in occupied):
        return False
    conflict=next((s for s in pub["sessions"] if overlap(s,slot)),None)
    if not conflict:return None
    if (kind==conflict["trainingType"]=="regular" and slot["a"]==conflict["a"]
        and slot["b"]==conflict["b"] and len(conflict["members"])<capacity):
        return conflict
    return False


def booking_rows(pub,draft,visits,roster):
    """One actionable row per client/day, with the original request when applicable."""
    entries={}
    for s in pub.get("cancelledSessions",[]):
        for m in s["members"]:
            entries[(m["id"],s["date"])]=(s,m)
    for v in draft["unassigned"]:
        entries.setdefault((v["id"],v["date"]),(None,{}))
    assigned={(m["id"],m.get("requestDate",s["date"])) for s in pub["sessions"]
              for m in s["members"] if not s.get("manualPersonal") and not m.get("extraRegular")}
    requests={(v["id"],v["date"]):v for v in visits}
    for (aid,date),(old,m) in entries.items():
        current=next((s for s in pub["sessions"] if s["date"]==date and any(p["id"]==aid for p in s["members"])),None)
        request_day=m.get("requestDate",date)
        visit=requests.get((aid,request_day))
        manual=bool(old and (old.get("manualPersonal") or m.get("extraRegular")))
        kind=old["trainingType"] if old else visit["trainingType"] if visit else None
        if not old and not visit:continue
        row={"id":aid,"date":date,"trainingType":kind,"name":roster.get(aid,m).get("name","Клиент"),
             "times":visit["times"] if visit else [],"choices":[]}
        if old:row.update(cancelledId=old["id"],previous=old["start"])
        if current and old and current["start"]==old["start"]:continue
        if current:
            row.update(current=current["start"],currentId=current["id"])
        elif aid not in roster:row["reason"]="Клиент недоступен для записи."
        elif not manual and (aid,request_day) in assigned:row["reason"]="Заявка уже перенесена на другой день."
        elif not manual and (not visit or visit["trainingType"]!=kind):row["reason"]="Заявка больше недоступна."
        yield row,old,m


def book_member(pub,draft,row,old,person,slot,occupied,trainer):
    aid=row["id"]
    if row.get("currentId") or row.get("reason"):fail(409,"Проверь действующую запись клиента.")
    target=booking_target(pub,slot,row["trainingType"],draft["capacity"],occupied,trainer,aid)
    if target is False:fail(409,"Время занято. Выбери другое время.")
    member={"id":aid,"name":row["name"]}
    if person.get("extraRegular"):member["extraRegular"]=True
    elif not (old and old.get("manualPersonal")):member["requestDate"]=person.get("requestDate",row["date"])
    sessions=[s for s in pub["sessions"] if s is not target]
    if target:
        session={**target,"members":[*target["members"],member]}
    else:
        session={**slot,"id":str(uuid4()),"trainingType":row["trainingType"],"members":[member],"manualStart":True}
        if old and old.get("manualPersonal"):session["manualPersonal"]=True
    sessions.append(session)
    cancelled=[]
    for s in pub.get("cancelledSessions",[]):
        if s is old:
            other=[m for m in s["members"] if m["id"]!=aid]
            if other:cancelled.append({**s,"members":other})
        else:cancelled.append(s)
    return sorted(sessions,key=lambda s:(s["a"],s["id"])),cancelled,session


@native_router.post("/groups/{group_id}/schedule/amend")
def native_amend(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return amend(group_id,request,data)


@router.post("/groups/{group_id}/schedule/amend")
def amend(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    expected=data.get("publicationRevision")
    operation=data.get("operation")
    if type(expected) is not int or expected<1 or operation not in ("swap","move","cancel","replaceMember","addPersonal","addRegular","book"):
        fail(400,"Проверь действие и версию расписания.")
    try:session_id=str(UUID(data.get("sessionId"))) if operation not in ("addPersonal","addRegular","book") else None
    except (ValueError,TypeError,AttributeError):fail(400,"Некорректное занятие.")
    date=start=None
    if operation in ("move","addPersonal","addRegular","book"):
        day=parse_day(data.get("date"))
        if not week<=day<=week+timedelta(days=6):fail(400,"Перенос возможен в пределах выбранной недели.")
        date=day.isoformat()
        start=data.get("start")
        if not isinstance(start,str) or len(start)!=5:fail(400,"Выбери время.")
    command={"operation":operation,"sessionId":session_id,"date":date,"start":start}
    length=lesson_length(data,operation)
    if length:command["lessonMinutes"]=length
    if operation=="swap":
        try:command["targetId"]=str(UUID(str(data.get("targetId"))))
        except ValueError:fail(400,"Выбери другую тренировку.")
    manual=operation=="move" and data.get("manualTime") is True
    if manual:command["manualTime"]=True
    member=None
    if "memberId" in data or operation in ("addPersonal","addRegular","book"):
        if operation in ("swap","replaceMember"):fail(400,"Проверь действие.")
        try:member=str(UUID(str(data.get("memberId"))))
        except ValueError:fail(400,"Выбери клиента.")
        command["memberId"]=member
    if operation=="book":
        command["cancelledId"]=data.get("cancelledId")
    if operation=="replaceMember":
        try:
            removed_id=str(UUID(data.get("removedMemberId")))
            new_id=str(UUID(data.get("newMemberId")))
        except (ValueError,TypeError,AttributeError):fail(400,"Некорректный участник.")
        confirmed=data.get("confirmOutsideRequest")
        if type(confirmed) is not bool or new_id==removed_id:fail(400,"Выбери другого участника и проверь подтверждение.")
        command.update(removedMemberId=removed_id,newMemberId=new_id,confirmOutsideRequest=confirmed)
    with db() as c:
        a=account_of(c,request)
        if not c.execute("SELECT pg_try_advisory_xact_lock(847120703) AS ok").fetchone()["ok"]:
            fail(429,"Уже выполняется изменение расписания. Повтори позже.")
        lock_group(c,group_id,a,True)
        rate(("schedule-amend:"+str(a["id"]),60))
        pub=publication_for(c,group_id,week)
        prev=draft_for(c,group_id,week)
        if not pub or pub["state"]!="published" or not prev:fail(409,"Расписание не утверждено.")
        current=pub["revision"]
        if expected==current-1 and pub.get("lastRequest",pub.get("lastChange"))==command:
            return reply({**publication_result(pub),"draft":prev})
        if expected!=current:fail(409,"Расписание изменилось. Обнови календарь.")
        if prev["revision"]>=100:fail(429,"Лимит версий расписания.")
        now=int(datetime.now(timezone.utc).timestamp()//60)
        visits=current_visits(c,group_id,week)
        slots=[];windows=[];occupied=[]
        if operation in ("swap","move","replaceMember","addPersonal","addRegular","book"):
            row=week_row(c,group_id,week)
            settings=settings_for(c,group_id)
            if not row or row["closed_at"] is None:fail(409,"Сначала закрой сбор заявок.")
            snapshot=row["snapshot"]
            if not settings or settings["timezone"]!=pub["timezone"] or settings["timezone"]!=snapshot["timezone"] or settings["duration"]!=snapshot["duration"]:
                fail(409,"Часовой пояс или длительность изменились после сбора. Перенос недоступен.")
            extra=manual_starts(prev,date,start) if manual or operation in ("addPersonal","addRegular","book") else manual_starts(prev)
            visits,slots,windows,_,occupied=inputs(c,group_id,week,settings,snapshot,prev["personalDays"],prev["windowDuration"],extra)
        # Retain the original group session ID for the remaining participants.
        # The detached participant gets a separate ID and history entry.
        change=dict(command)
        joined=[]
        original=next((s for s in pub["sessions"] if s["id"]==session_id),None)
        if operation=="swap":
            change["sourceId"]=command["targetId"]
            other=next((s for s in pub["sessions"] if s["id"]==command["targetId"]),None)
            if original and other and (original.get("lessonMinutes") or other.get("lessonMinutes")):
                resolve=lesson_resolver(c,group_id,settings)
                durations={v["a"]:v.get("lessonMinutes") for v in (original,other)}
                slots=[resolve(v,durations.get(v["a"])) for v in slots]
            sessions=swap_lessons(pub,original,other,slots,occupied,str(a["id"]),now,personal_roster(c,group_id,row))
            cancelled=pub.get("cancelledSessions",[])
        elif operation=="book":
            roster=personal_roster(c,group_id,row)
            match=next((item for item in booking_rows(pub,prev,visits,roster)
                        if item[0]["id"]==member and item[0]["date"]==date
                        and item[0].get("cancelledId")==command["cancelledId"]),None)
            slot=next((s for s in slots if s["date"]==date and s["start"]==start),None)
            if not match or not slot or slot["a"]<=now:fail(409,"Запись или время недоступны. Обнови дневник.")
            if match[1]:slot=lesson_resolver(c,group_id,settings)(slot,match[1].get("lessonMinutes"))
            sessions,cancelled,original=book_member(pub,prev,*match,slot,occupied,str(a["id"]))
            joined=[m["id"] for m in original["members"] if m["id"]!=member]
            change["sessionId"]=original["id"]
        elif operation in ("addPersonal","addRegular"):
            person=personal_roster(c,group_id,row).get(member)
            slot=next((s for s in slots if s["date"]==date and s["start"]==start),None)
            if not person or not slot or slot["a"]<=now:fail(409,"Клиент или время недоступны.")
            slot=lesson_resolver(c,group_id,settings)(slot,length)
            if any(overlap(slot,s) for s in pub["sessions"]):
                fail(409,"Время занято другой тренировкой.")
            if any({str(a["id"]),member}.intersection(o["people"]) and overlap(slot,o) for o in occupied):
                fail(409,"Пересечение с тренировкой в другой группе.")
            if operation=="addRegular":
                original={**slot,"id":str(uuid4()),"members":[{**person,"extraRegular":True}],
                          "trainingType":"regular","manualStart":True}
            else:
                original={**slot,"id":str(uuid4()),"members":[person],"trainingType":"personal","manualPersonal":True}
            change["sessionId"]=original["id"]
            sessions=sorted([*pub["sessions"],original],key=lambda s:s["a"])
            cancelled=pub.get("cancelledSessions",[])
        elif operation=="replaceMember":
            if original and original.get("lessonMinutes"):
                resolve=lesson_resolver(c,group_id,settings)
                slots=[resolve(v,original["lessonMinutes"]) if v["a"]==original["a"] else v for v in slots]
            candidate=next((m for m in replacement_clients(c,group_id) if m["id"]==new_id),None)
            sessions,cancelled=replace_published_member(pub,session_id,removed_id,candidate,confirmed,visits,slots,occupied,str(a["id"]),now,prev["capacity"])
        else:
            source=pub
            if member:
                if not original or not any(m["id"]==member for m in original["members"]):
                    fail(409,"Участник не найден.")
                if len(original["members"])>1:
                    rest={**original,"members":[m for m in original["members"] if m["id"]!=member]}
                    detached={**original,"id":str(uuid4()),"members":[m for m in original["members"] if m["id"]==member]}
                    source={**pub,"sessions":[s for s in pub["sessions"] if s["id"]!=session_id]+[rest,detached]}
                    change["sessionId"]=detached["id"]
                    change["sourceId"]=session_id
            if operation=="move" and original and original.get("manualPersonal") and original["members"][0]["id"] not in personal_roster(c,group_id,row):
                fail(409,"Клиент недоступен.")
            if operation=="move" and original:
                extra_ids={m["id"] for m in original["members"] if m.get("extraRegular") and (not member or m["id"]==member)}
                if extra_ids and not extra_ids.issubset(personal_roster(c,group_id,row)):
                    fail(409,"Клиент больше недоступен.")
            if operation=="move" and original and original.get("lessonMinutes"):
                resolve=lesson_resolver(c,group_id,settings)
                slots=[resolve(v,original["lessonMinutes"]) if (v["date"],v["start"])==(date,start) else v for v in slots]
            sessions,cancelled=revise_session(source,change["sessionId"],operation,date,start,visits,slots,windows,occupied,str(a["id"]),now,manual,prev["capacity"])
            if operation=="move":
                destination=next(s for s in sessions if s["date"]==date and s["start"]==start)
                if destination["id"]!=change["sessionId"]:
                    change["sessionId"]=destination["id"]
                    joined=[m["id"] for s in pub["sessions"] if s["id"]==destination["id"] for m in s["members"]]
        # Keep the draft reservation mirror in the same transaction. Withdrawal and later
        # republication cannot silently revive a cancelled session or undo a move.
        assigned={(m["id"],m.get("requestDate",s["date"])) for s in sessions if not s.get("manualPersonal") for m in s["members"] if not m.get("extraRegular")}
        requested={(v["id"],v["date"]) for v in visits}
        missing=[{"id":v["id"],"name":v["name"],"date":v["date"],"times":v["times"],"reason":"manual"} for v in visits if (v["id"],v["date"]) not in assigned]
        window_days={s["date"] for s in sessions if s["trainingType"]=="window"}
        timestamp=datetime.now(timezone.utc).isoformat()
        draft_payload={**{k:v for k,v in prev.items() if k!="revision"},"status":"manual","provenLevels":0,
            "sessions":[{k:v for k,v in s.items() if k not in ("id","changes")} for s in sessions],
            "assigned":len(assigned.intersection(requested)),"requested":len(requested),"unassigned":missing,
            "missingWindows":[(week+timedelta(days=i)).isoformat() for i in prev["personalDays"] if (week+timedelta(days=i)).isoformat() not in window_days],
            "createdAt":timestamp}
        revision=prev["revision"]+1
        c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,%s,%s)",
                  (group_id,week,revision,Jsonb(draft_payload)))
        payload={**{k:v for k,v in pub.items() if k not in ("revision","draftRevision")},
                 "sessions":sessions,"cancelledSessions":cancelled,"lastChange":change,"lastRequest":command,"changedAt":timestamp}
        c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,%s,%s,%s)",
                  (group_id,week,current+1,revision,Jsonb(payload)))
        save_reviews(c,group_id,week,[])
        invalidate(c,group_id,week)
        if original["trainingType"]!="window":
            recipients=[m["id"] for m in original["members"]]
            details={"date":original["date"],"start":original["start"],"timezone":pub["timezone"]}
            if operation=="move":
                details.update(previousDate=original["date"],previousStart=original["start"],date=date,start=start)
            event_key=f"publication:{week}:{current+1}"
            if joined:
                emit(c,group_id,"session_members_changed",event_key,week,joined,
                     {"date":date,"start":start,"timezone":pub["timezone"]})
            if operation in ("addPersonal","addRegular","book"):
                emit(c,group_id,"session_added",event_key,week,[member],details)
            elif member:
                emit(c,group_id,"session_moved" if operation=="move" else "session_cancelled",event_key,week,[member],details)
                emit(c,group_id,"session_members_changed",event_key,week,[id for id in recipients if id!=member],
                     {"date":original["date"],"start":original["start"],"timezone":pub["timezone"]})
            elif operation=="swap":
                for src,dst in ((original,other),(other,original)):
                    emit(c,group_id,"session_moved",event_key+":"+src["id"],week,[m["id"] for m in src["members"]],
                         {**details,"previousDate":src["date"],"previousStart":src["start"],"start":dst["start"]})
            elif operation=="replaceMember":
                emit(c,group_id,"session_removed",event_key,week,[removed_id],details)
                emit(c,group_id,"session_added",event_key,week,[new_id],details)
                emit(c,group_id,"session_members_changed",event_key,week,[id for id in recipients if id!=removed_id],details)
            else:
                emit(c,group_id,"session_moved" if operation=="move" else "session_cancelled",event_key,week,recipients,details)
        return reply({**publication_result({**payload,"revision":current+1,"draftRevision":revision}),"draft":{**draft_payload,"revision":revision}})

