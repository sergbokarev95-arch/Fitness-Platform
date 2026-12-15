"""Trainer-only versioned draft. No publication or client-facing schedule yet."""
from datetime import timedelta, datetime, timezone
from uuid import UUID
from zoneinfo import ZoneInfo
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate
from backend.accounts_db import db
from backend.calendar import day_availability,settings_for,valid_local,parse_day
from backend.requests import collection_week,week_row,lock_group,future_slots
from backend.optimizer import solve


def draft_for(c,gid,week):
    row=c.execute("""SELECT revision, payload FROM td_auth.schedule_drafts
        WHERE group_id=%s AND week=%s ORDER BY revision DESC LIMIT 1""",(gid,week)).fetchone()
    return {**row["payload"],"revision":row["revision"]} if row else None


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
        row=week_row(c,group_id,week)
        if not row or row["closed_at"] is None:fail(409,"Сначала закрой сбор заявок.")
        settings=settings_for(c,group_id)
        snapshot=row["snapshot"]
        if not settings or settings["timezone"]!=snapshot["timezone"] or settings["duration"]!=snapshot["duration"]:
            fail(409,"Часовой пояс или длительность изменились после сбора.")
        prev=draft_for(c,group_id,week)
        revision=prev["revision"] if prev else 0
        if type(data.get("revision")) is not int or data["revision"]!=revision:fail(409,"Черновик изменился. Обнови данные.")
        if revision>=100:fail(429,"Лимит версий черновика.")
        tz=ZoneInfo(settings["timezone"])
        today=datetime.now(tz).date()
        if week+timedelta(days=6)<today:fail(409,"Неделя уже закончилась.")
        requests=c.execute("""SELECT DISTINCT ON (r.account_id)
            r.account_id,a.display_name,r.training_type,r.selections,r.no_training
            FROM td_auth.request_revisions r JOIN td_auth.memberships m
            ON m.group_id=r.group_id AND m.account_id=r.account_id AND m.role='client'
            JOIN td_auth.accounts a ON a.id=r.account_id
            WHERE r.group_id=%s AND r.week=%s ORDER BY r.account_id,r.revision DESC""",(group_id,week)).fetchall()
        visits=[{"id":str(r["account_id"]),"name":r["display_name"],"date":d,"times":times,"trainingType":r["training_type"]}
                for r in requests if not r["no_training"] for d,times in sorted(r["selections"].items()) if times]
        overrides={r["day"]:r["settings"] for r in c.execute("""SELECT day,settings FROM td_auth.work_exceptions
            WHERE group_id=%s AND day BETWEEN %s AND %s""",(group_id,week,week+timedelta(days=6))).fetchall()}
        allowed={d["date"]:{s["start"] for s in d["slots"]} for d in future_slots(snapshot)}
        slots=[];windows=[]
        now=int(datetime.now(timezone.utc).timestamp()//60)
        personal_dates=[(week+timedelta(days=i)).isoformat() for i in sorted(personal)]
        for i in range(7):
            day=week+timedelta(days=i)
            for s in day_availability(day,settings,overrides.get(day))["slots"]:
                if s["start"] in allowed.get(day.isoformat(),set()):
                    v=stamp(day,s,tz)
                    if v["a"]>now:slots.append(v)
            if i in personal and settings["days"][i]["enabled"]:
                for s in day_availability(day,{**settings,"duration":duration},overrides.get(day))["slots"]:
                    v=stamp(day,s,tz)
                    if v["a"]>now:windows.append(v)
        occupied=[]
        # Latest drafts in other groups, including different time zones.
        # Do not expose their identities or contents to this group.
        for other in c.execute("""SELECT DISTINCT ON (d.group_id,d.week) d.payload,g.owner_id
            FROM td_auth.schedule_drafts d JOIN td_auth.groups g ON g.id=d.group_id
            WHERE d.group_id<>%s AND d.week BETWEEN %s AND %s
            ORDER BY d.group_id,d.week,d.revision DESC""",(group_id,week-timedelta(days=8),week+timedelta(days=8))).fetchall():
            for s in other["payload"]["sessions"]:
                occupied.append({"a":s["a"],"b":s["b"],"people":{str(other["owner_id"]),*(m["id"] for m in s["members"])}})
        try:result=solve(visits,slots,windows,personal_dates,occupied,str(a["id"]),capacity)
        except ValueError:fail(422,"Слишком много вариантов для текущего тестового режима.")
        if result is None:fail(503,"Не удалось получить решение за отведённое время. Черновик не изменён.")
        payload={**result,"week":week.isoformat(),"timezone":settings["timezone"],"capacity":capacity,
                 "personalDays":sorted(personal),"windowDuration":duration,"createdAt":datetime.now(timezone.utc).isoformat()}
        c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,%s,%s)",
                  (group_id,week,revision+1,Jsonb(payload)))
        return reply({"draft":{**payload,"revision":revision+1}})
