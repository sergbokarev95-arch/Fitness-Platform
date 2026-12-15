"""Private dated training plans and separate recorded execution; no attendance/billing changes."""
from uuid import UUID
from datetime import date
import math
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate,text_of
from backend.accounts_db import db
from backend.requests import lock_group
from backend.payments import parse_id,parse_date,client_access,group_today
from backend.exercises import catalogue

def latest(c,gid,aid,day):
    row=c.execute("""SELECT revision,plan,actual FROM td_auth.program_revisions
        WHERE group_id=%s AND account_id=%s AND day=%s ORDER BY revision DESC LIMIT 1""",(gid,aid,day)).fetchone()
    return dict(row) if row else {"revision":0,"plan":[],"actual":None}

def view(c,gid,aid,day,trainer):
    today=group_today(c,gid)
    day=day or today
    rows=c.execute("""SELECT DISTINCT day FROM td_auth.program_revisions WHERE group_id=%s AND account_id=%s
        ORDER BY day DESC LIMIT 101""",(gid,aid)).fetchall()
    return {"date":day.isoformat(),"today":today.isoformat(),**latest(c,gid,aid,day),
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
    if set(data)!={"action","clientId","date","revision","rows"}:fail(400,"Неизвестные поля программы.")
    aid=parse_id(data.get("clientId"));day=parse_date(data.get("date"))
    revision=data.get("revision");action=data.get("action");rows=data.get("rows")
    if type(revision) is not int or revision<0 or action not in ("plan","actual") or not isinstance(rows,list) or not 1<=len(rows)<=30:
        fail(400,"Проверь программу (от 1 до 30 упражнений).")
    with db() as c:
        account=account_of(c,request);lock_group(c,group_id,account,True)
        client_access(c,group_id,aid);rate(("programs:"+str(account["id"]),60))
        old=latest(c,group_id,aid,day);current=old["revision"]
        if revision not in (current,current-1):fail(409,"Программа изменилась. Обнови данные.")
        plan=old["plan"];actual=old["actual"]
        if action=="plan":
            # Keep snapshots already in this plan even after the catalogue is edited.
            previous={(i["exerciseId"],i["exerciseRevision"]):i for i in plan}
            items={i["id"]:i for i in catalogue(c,group_id)["exercises"] if not i["archived"]}
            clean=[]
            for row in rows:
                if not isinstance(row,dict) or set(row)!={"exerciseId","exerciseRevision","sets","amount","load","note"}:
                    fail(400,"Проверь поля упражнения.")
                eid=row["exerciseId"];er=row["exerciseRevision"]
                if not isinstance(eid,str) or type(er) is not int:fail(400,"Некорректное упражнение.")
                prior=previous.get((eid,er));item=items.get(eid)
                if prior:snapshot={k:prior[k] for k in ("exerciseId","exerciseRevision","name","unit")}
                elif item and item["revision"]==er:snapshot={"exerciseId":eid,"exerciseRevision":er,"name":item["name"],"unit":item["unit"]}
                else:fail(409,"Упражнение изменилось или находится в архиве. Выбери его заново.")
                clean.append({**snapshot,**values(row,snapshot["unit"])})
            if actual is not None and clean!=plan:fail(409,"План зафиксирован после записи выполнения. Исправляй фактические данные отдельно.")
            plan=clean
        else:
            if not plan or len(rows)!=len(plan) or day>group_today(c,group_id):fail(400,"Выполнение доступно для сохранённого плана не позднее сегодняшней даты.")
            clean=[]
            for row,planned in zip(rows,plan):
                if not isinstance(row,dict) or set(row)!={"sets","amount","load","note"}:fail(400,"Проверь поля выполнения.")
                clean.append(values(row,planned["unit"],True))
            actual=clean
        if plan==old["plan"] and actual==old["actual"]:return reply(view(c,group_id,aid,day,True))
        if revision!=current:fail(409,"Программа изменилась. Обнови данные.")
        c.execute("""INSERT INTO td_auth.program_revisions(group_id,account_id,day,revision,plan,actual,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s)""",(group_id,aid,day,current+1,Jsonb(plan),Jsonb(actual) if actual is not None else None,account["id"]))
        return reply(view(c,group_id,aid,day,True))
