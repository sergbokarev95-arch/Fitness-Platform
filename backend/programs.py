"""Private dated training plans and separate recorded execution; no attendance/billing changes."""
from uuid import UUID
from datetime import date, datetime, timezone, timedelta
import math
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate,text_of
from backend.accounts_db import db
from backend.requests import lock_group
from backend.payments import parse_id,parse_date,client_access,group_today
from backend.exercises import catalogue

def latest(c,gid,aid,day):
    row=c.execute("""SELECT revision,title,plan,actual,started_at AS "startedAt",finished_at AS "finishedAt" FROM td_auth.program_revisions
        WHERE group_id=%s AND account_id=%s AND day=%s ORDER BY revision DESC LIMIT 1""",(gid,aid,day)).fetchone()
    return dict(row) if row else {"revision":0,"title":"","plan":[],"actual":None,"startedAt":None,"finishedAt":None}

def view(c,gid,aid,day,trainer):
    today=group_today(c,gid)
    day=day or today
    rows=c.execute("""SELECT DISTINCT day FROM td_auth.program_revisions WHERE group_id=%s AND account_id=%s
        ORDER BY day DESC LIMIT 101""",(gid,aid)).fetchall()
    record=latest(c,gid,aid,day)
    for key in ("startedAt","finishedAt"):
        if record[key] is not None:record[key]=record[key].isoformat()
    return {"clientId":str(aid),"date":day.isoformat(),"today":today.isoformat(),**record,
        "dates":[r["day"].isoformat() for r in rows[:100]],"hasOlder":len(rows)>100,
        "exercises":catalogue(c,gid)["exercises"] if trainer else []}

def number(v,lo,hi):
    return type(v) in (int,float) and math.isfinite(v) and lo<=v<=hi

def values(item,unit,actual=False):
    sets=item.get("sets");amount=item.get("amount");load=item.get("load")
    if type(sets) is not int or not (0 if actual else 1)<=sets<=100:
        fail(400,"Проверь количество подходов.")
    if type(amount) is not int or not (0 if actual and sets==0 else 1)<=amount<=3600:
        fail(400,"Проверь повторения или длительность.")
    if actual and sets==0 and (amount!=0 or load is not None):fail(400,"Для невыполненного упражнения укажи ноль подходов и повторений.")
    if unit in ("kg","machine") and sets:
        if not number(load,0,10000):fail(400,"Проверь рабочую нагрузку.")
    elif load is not None:fail(400,"Для этого упражнения нагрузка не требуется.")
    note=item.get("note")
    if not isinstance(note,str) or len(note)>300 or any(ord(x)<32 or ord(x)==127 or 0xD800<=ord(x)<=0xDFFF for x in note):
        fail(400,"Комментарий — до 300 символов.")
    return {"sets":sets,"amount":amount,"load":load,"note":note.strip()}

def actual_values(row,unit):
    if not isinstance(row,dict) or set(row)-{"setDetails"}!={"sets","amount","load","note"}:
        fail(400,"Проверь поля выполнения.")
    clean=values(row,unit,True)
    if "setDetails" not in row:return clean
    details=row["setDetails"]
    if not isinstance(details,list) or len(details)!=clean["sets"]:
        fail(400,"Проверь количество подходов.")
    for item in details:
        if not isinstance(item,dict) or set(item)!={"amount","load"}:
            fail(400,"Проверь поля подхода.")
        values({**item,"sets":1,"note":""},unit,True)
    # Legacy clients and progress charts read the maximum observed load.
    return {**clean,"amount":max((i["amount"] for i in details),default=0),
            "load":max((i["load"] for i in details),default=None) if unit in ("kg","machine") else None,
            "setDetails":details}

@native_router.get("/groups/{group_id}/workouts")
@router.get("/groups/{group_id}/workouts")
def workout_index(group_id:UUID,request:Request,month:str|None=None):
    """Monthly client/day index, no financial data or other clients' plans."""
    from backend.schedules import publication_for
    from backend.attendance import records
    with db() as c:
        account=account_of(c,request);g=lock_group(c,group_id,account)
        trainer=g["role"]=="trainer"
        today=group_today(c,group_id)
        first=parse_date((month or today.isoformat()[:7])+"-01")
        if not 1900<=first.year<=9998:fail(400,"Некорректный месяц.")
        following=(first+timedelta(days=31)).replace(day=1)
        roster={str(r["account_id"]):r["display_name"] for r in c.execute("""
            SELECT m.account_id,a.display_name FROM td_auth.memberships m
            JOIN td_auth.accounts a ON a.id=m.account_id
            WHERE m.group_id=%s AND m.role='client' AND (%s OR m.account_id=%s)
            """,(group_id,trainer,account["id"])).fetchall()}
        days={}
        def item(day,aid):
            return days.setdefault(day,{}).setdefault(aid,{"clientId":aid,"name":roster[aid],"times":[],"planned":False,"completed":False,"absent":False})
        week=first-timedelta(days=first.weekday())
        while week<following:
            pub=publication_for(c,group_id,week)
            if pub and pub["state"]=="published":
                marks=records(c,group_id,week)
                for session in pub["sessions"]:
                    day=session["date"]
                    if not first.isoformat()<=day<following.isoformat() or session["trainingType"]=="window":continue
                    for member in session["members"]:
                        aid=member["id"]
                        if aid not in roster:continue
                        row=item(day,aid)
                        row["times"].append({"start":session["start"],"end":session["end"]})
                        status=marks.get(session["id"],{}).get("statuses",{}).get(aid)
                        row["completed"]|=status=="present"
                        row["absent"]|=status=="absent"
            week+=timedelta(days=7)
        for record in c.execute("""
            SELECT DISTINCT ON (account_id,day) account_id,day,plan,finished_at
            FROM td_auth.program_revisions WHERE group_id=%s AND day>=%s AND day<%s
            AND (%s OR account_id=%s) ORDER BY account_id,day,revision DESC
            """,(group_id,first,following,trainer,account["id"])).fetchall():
            aid=str(record["account_id"])
            if aid not in roster or not record["plan"]:continue
            row=item(record["day"].isoformat(),aid)
            row["planned"]=True
            row["completed"]|=record["finished_at"] is not None
        return reply({"month":first.isoformat()[:7],"today":today.isoformat(),
            "clients":sorted(({"clientId":aid,"name":name} for aid,name in roster.items()),key=lambda x:x["name"].casefold()) if trainer else [],"days":{
            day:sorted(rows.values(),key=lambda x:(x["times"][0]["start"] if x["times"] else "99",x["name"].casefold(),x["clientId"]))
            for day,rows in days.items()}})

@native_router.get("/groups/{group_id}/programs")
@router.get("/groups/{group_id}/programs")
def get_program(group_id:UUID,request:Request,clientId:UUID|None=None,day:date|None=None):
    with db() as c:
        account=account_of(c,request);g=lock_group(c,group_id,account)
        trainer=g["role"]=="trainer"
        aid=clientId if trainer else account["id"]
        if aid is None or (not trainer and clientId is not None and clientId!=aid):fail(404,"Клиент недоступен.")
        client_access(c,group_id,aid)
        return reply(view(c,group_id,aid,day,trainer))

@native_router.post("/groups/{group_id}/programs")
def native_save(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return save(group_id,request,data)

@router.post("/groups/{group_id}/programs")
def save(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if set(data)-({"title"} if data.get("action")=="plan" else set())!={"action","clientId","date","revision","rows"}:fail(400,"Неизвестные поля программы.")
    aid=parse_id(data.get("clientId"));day=parse_date(data.get("date"))
    revision=data.get("revision");action=data.get("action");rows=data.get("rows")
    if type(revision) is not int or revision<0 or action not in ("plan","actual","start","finish") or not isinstance(rows,list) or (len(rows)!=0 if action=="start" else not 1<=len(rows)<=30):
        fail(400,"Проверь программу (от 1 до 30 упражнений).")
    with db() as c:
        account=account_of(c,request);g=lock_group(c,group_id,account)
        trainer=g["role"]=="trainer"
        if not trainer and (aid!=account["id"] or action=="plan"):fail(404,"Клиент недоступен.")
        client_access(c,group_id,aid);rate(("programs:"+str(account["id"]),60))
        old=latest(c,group_id,aid,day);current=old["revision"]
        if revision not in (current,current-1):fail(409,"Программа изменилась. Обнови данные.")
        plan=old["plan"];actual=old["actual"];title=old["title"];started=old["startedAt"];finished=old["finishedAt"]
        if action=="plan":
            clean=clean_plan(c,group_id,rows,plan)
            if "title" in data:title=text_of(data["title"],80,"Проверь название.") if data["title"]!="" else ""
            if (actual is not None or started is not None) and (clean!=plan or title!=old["title"]):fail(409,"План зафиксирован после записи выполнения. Исправляй фактические данные отдельно.")
            plan=clean
        elif action=="start":
            if not plan or day>group_today(c,group_id):fail(400,"Нет плана на эту дату.")
            if started is None:started=datetime.now(timezone.utc)
        else:
            if not plan or len(rows)!=len(plan) or day>group_today(c,group_id):fail(400,"Выполнение доступно для сохранённого плана не позднее сегодняшней даты.")
            clean=[]
            for row,planned in zip(rows,plan):
                clean.append(actual_values(row,planned["unit"]))
            if actual and any("setDetails" in before and "setDetails" not in after for before,after in zip(actual,clean)):
                fail(409,"Обнови приложение для редактирования отдельных подходов.")
            actual=clean
            if action=="finish":
                if started is None:fail(409,"Сначала начни тренировку.")
                if finished is None:finished=datetime.now(timezone.utc)
        if title==old["title"] and plan==old["plan"] and actual==old["actual"] and started==old["startedAt"] and finished==old["finishedAt"]:return reply(view(c,group_id,aid,day,trainer))
        if revision!=current:fail(409,"Программа изменилась. Обнови данные.")
        c.execute("""INSERT INTO td_auth.program_revisions(group_id,account_id,day,revision,plan,actual,actor_id,title,started_at,finished_at)
            VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",(group_id,aid,day,current+1,Jsonb(plan),Jsonb(actual) if actual is not None else None,account["id"],title,started,finished))
        return reply(view(c,group_id,aid,day,trainer))

def clean_plan(c,group_id,rows,plan):
    # Keep snapshots already in this plan even after the catalogue is edited.
    previous={(i["exerciseId"],i["exerciseRevision"]):i for i in plan}
    items={i["id"]:i for i in catalogue(c,group_id)["exercises"] if not i["archived"]}
    clean=[]
    for row in rows:
        if not isinstance(row,dict) or set(row)-{"rest"}!={"exerciseId","exerciseRevision","sets","amount","load","note"}:
            fail(400,"Проверь поля упражнения.")
        eid=row["exerciseId"];er=row["exerciseRevision"]
        if not isinstance(eid,str) or type(er) is not int:fail(400,"Некорректное упражнение.")
        prior=previous.get((eid,er));item=items.get(eid)
        if prior:snapshot={k:prior[k] for k in ("exerciseId","exerciseRevision","name","unit")}
        elif item and item["revision"]==er:snapshot={"exerciseId":eid,"exerciseRevision":er,"name":item["name"],"unit":item["unit"]}
        else:fail(409,"Упражнение изменилось или находится в архиве. Выбери его заново.")
        rest=row.get("rest",0)
        if type(rest) is not int or not 0<=rest<=3600:fail(400,"Отдых — от 0 до 3600 секунд.")
        clean.append({**snapshot,**values(row,snapshot["unit"]),**({"rest":rest} if rest else {})})
    return clean

def templates(c,gid):
    rows=c.execute("""SELECT id::text,revision,title,plan,archived FROM td_auth.training_templates
        WHERE group_id=%s ORDER BY archived,lower(title),id""",(gid,)).fetchall()
    return {"templates":rows}

@native_router.get("/groups/{group_id}/training-templates")
@router.get("/groups/{group_id}/training-templates")
def get_templates(group_id:UUID,request:Request):
    with db() as c:
        lock_group(c,group_id,account_of(c,request),True)
        return reply(templates(c,group_id))

@native_router.post("/groups/{group_id}/training-templates")
def native_template(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return save_template(group_id,request,data)

@router.post("/groups/{group_id}/training-templates")
def save_template(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if set(data)!={"id","revision","title","rows","archived"}:fail(400,"Проверь поля комплекса.")
    tid=parse_id(data["id"])
    title=text_of(data["title"],80,"Название комплекса — до 80 символов.")
    rows,revision,archived=data["rows"],data["revision"],data["archived"]
    if type(revision) is not int or type(archived) is not bool or not isinstance(rows,list) or not 1<=len(rows)<=30:
        fail(400,"В комплексе должно быть от 1 до 30 упражнений.")
    with db() as c:
        account=account_of(c,request)
        lock_group(c,group_id,account,True)
        rate(("templates:"+str(account["id"]),60))
        old=c.execute("""SELECT revision,plan,archived,title FROM td_auth.training_templates
            WHERE group_id=%s AND id=%s FOR UPDATE""",(group_id,tid)).fetchone()
        current=old["revision"] if old else 0
        clean=clean_plan(c,group_id,rows,old["plan"] if old else [])
        if old and (old["title"],old["plan"],old["archived"])==(title,clean,archived):
            return reply(templates(c,group_id))
        if current!=revision:fail(409,"Комплекс изменился. Открой его заново.")
        c.execute("""INSERT INTO td_auth.training_templates(group_id,id,revision,title,plan,archived)
            VALUES (%s,%s,%s,%s,%s,%s) ON CONFLICT(group_id,id) DO UPDATE SET
            revision=excluded.revision,title=excluded.title,plan=excluded.plan,archived=excluded.archived""",
            (group_id,tid,current+1,title,Jsonb(clean),archived))
        return reply(templates(c,group_id))
