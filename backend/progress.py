"""Private, optional measurements and observed training-load history; no medical inference."""
from datetime import date
from uuid import UUID
from decimal import Decimal
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate
from backend.accounts_db import db
from backend.requests import lock_group
from backend.payments import parse_id,parse_date,client_access,group_today

METRICS={"weight":("кг",500),"chest":("см",300),"waist":("см",300),
    "abdomen":("см",300),"hips":("см",300),"thigh":("см",200),"arm":("см",150)}

def measurement(c,gid,aid,day):
    row=c.execute("""SELECT revision,values_json FROM td_auth.measurement_revisions
        WHERE group_id=%s AND account_id=%s AND day=%s ORDER BY revision DESC LIMIT 1""",(gid,aid,day)).fetchone()
    return {"revision":row["revision"],"values":row["values_json"]} if row else {"revision":0,"values":{}}

def view(c,gid,aid,day):
    today=group_today(c,gid);day=day or today
    rows=c.execute("""SELECT DISTINCT ON (day) day,values_json FROM td_auth.measurement_revisions
        WHERE group_id=%s AND account_id=%s AND day<=%s ORDER BY day DESC,revision DESC LIMIT 101""",(gid,aid,today)).fetchall()
    # Read latest program revision per day, then actual observations only.
    programs=c.execute("""WITH latest AS (
        SELECT DISTINCT ON (day) day,plan,actual FROM td_auth.program_revisions
        WHERE group_id=%s AND account_id=%s AND day<=%s ORDER BY day DESC,revision DESC
        ) SELECT day,plan,actual FROM latest WHERE actual IS NOT NULL ORDER BY day DESC LIMIT 101""",(gid,aid,today)).fetchall()
    series={}
    for r in reversed(programs[:100]):
        daily={}
        for p,a in zip(r["plan"],r["actual"]):
            if a["sets"]<=0 or p["unit"] not in ("kg","machine") or a["load"] is None:continue
            key=(p["exerciseId"],p["exerciseRevision"],p["unit"],p["name"])
            daily[key]=max(daily.get(key,0),a["load"])
        for key,value in daily.items():
            series.setdefault(key,[]).append({"date":r["day"].isoformat(),"value":value})
    return {"date":day.isoformat(),"today":today.isoformat(),**measurement(c,gid,aid,day),
        "measurements":[{"date":r["day"].isoformat(),"values":r["values_json"]} for r in rows[:100]],
        "hasOlderMeasurements":len(rows)>100,"hasOlderWorkouts":len(programs)>100,
        "workloads":[{"exerciseId":key[0],"exerciseRevision":key[1],"unit":key[2],"name":key[3],"points":points}
            for key,points in sorted(series.items(),key=lambda x:(x[0][3].casefold(),x[0]))]}

@native_router.get("/groups/{group_id}/progress")
@router.get("/groups/{group_id}/progress")
def get_progress(group_id:UUID,request:Request,clientId:UUID|None=None,day:date|None=None):
    with db() as c:
        account=account_of(c,request);g=lock_group(c,group_id,account)
        trainer=g["role"]=="trainer"
        aid=clientId if trainer else account["id"]
        if aid is None or (not trainer and clientId is not None and clientId!=aid):fail(404,"Клиент недоступен.")
        client_access(c,group_id,aid)
        return reply(view(c,group_id,aid,day))

@native_router.post("/groups/{group_id}/progress")
def native_save(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return save(group_id,request,data)

@router.post("/groups/{group_id}/progress")
def save(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if set(data)!={"clientId","date","revision","values"}:fail(400,"Неизвестные поля замеров.")
    aid=parse_id(data.get("clientId"));day=parse_date(data.get("date"));revision=data.get("revision")
    values=data.get("values")
    if type(revision) is not int or revision<0 or not isinstance(values,dict) or not values or set(values)-set(METRICS):
        fail(400,"Укажи хотя бы один допустимый замер.")
    clean={}
    for key,value in values.items():
        if type(value) not in (int,float) or not 0<value<=METRICS[key][1]:fail(400,"Проверь значение замера.")
        v=Decimal(str(value))
        if v!=v.quantize(Decimal("0.1")):fail(400,"Допустим один знак после запятой.")
        clean[key]=float(v)
    with db() as c:
        account=account_of(c,request);lock_group(c,group_id,account,True)
        client_access(c,group_id,aid);rate(("measurements:"+str(account["id"]),60))
        if day>group_today(c,group_id):fail(400,"Нельзя записать замеры будущей датой.")
        old=measurement(c,group_id,aid,day);current=old["revision"]
        if old["values"]==clean and revision in (current,current-1):return reply(view(c,group_id,aid,day))
        if revision!=current:fail(409,"Замеры изменились. Обнови данные.")
        c.execute("""INSERT INTO td_auth.measurement_revisions(group_id,account_id,day,revision,values_json,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s)""",(group_id,aid,day,current+1,Jsonb(clean),account["id"]))
        return reply(view(c,group_id,aid,day))
