"""Separate trainer/owner support conversations. Never query group content."""
from uuid import UUID
import re
from psycopg.types.json import Jsonb
from fastapi import Depends, Request
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate,text_of
from backend.accounts_db import db
from backend.owner import router as owner_router,owner_of
from backend.payments import parse_id
from backend.support_push import enqueue

STATUSES=("new","in_progress","resolved","closed")
CATEGORIES=("login","schedule","notifications","application","other")

def trainer_of(c,request):
    a=account_of(c,request)
    if not a["can_create_group"]:fail(404,"Поддержка доступна тренерам.")
    return a["id"]

def list_tickets(c,aid=None):
    actor="trainer" if aid is None else "owner"
    rows=c.execute("""SELECT t.id,t.account_id,t.category,t.status,t.revision,t.created_at,t.updated_at,
        (SELECT count(*) FROM td_auth.support_events e WHERE e.ticket_id=t.id AND e.actor=%s
        AND e.revision>CASE WHEN %s THEN t.owner_seen ELSE t.trainer_seen END) AS unread
        FROM td_auth.support_tickets t WHERE (%s::uuid IS NULL OR account_id=%s)
        ORDER BY updated_at DESC,id LIMIT 101""",(actor,aid is None,aid,aid)).fetchall()
    return {"tickets":[{**ticket_dto(r,aid is None),"unread":r["unread"]} for r in rows[:100]],"hasOlder":len(rows)>100,
        "unread":unread_count(c,aid)}

def unread_count(c,aid=None):
    return c.execute("""SELECT count(*) AS n FROM td_auth.support_events e
        JOIN td_auth.support_tickets t ON t.id=e.ticket_id
        WHERE (%s::uuid IS NULL OR t.account_id=%s) AND e.actor=%s
        AND e.revision>CASE WHEN %s THEN t.owner_seen ELSE t.trainer_seen END""",
        (aid,aid,"trainer" if aid is None else "owner",aid is None)).fetchone()["n"]

def diagnostics_of(data):
    if data is None:return None
    if not isinstance(data,dict) or set(data)!={"platform","version","issue"}:
        fail(400,"Недопустимые поля диагностики.")
    if data["platform"] not in ("android","web") or not isinstance(data["version"],str) or not re.fullmatch(r"[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}(?:-preview)?",data["version"]) or data["issue"] not in ("unknown","network","server","authentication","notifications","display"):
        fail(400,"Некорректный диагностический отчёт.")
    return data

@router.get("/support-unread")
@native_router.get("/support-unread")
def trainer_unread(request:Request):
    with db() as c:return reply({"unread":unread_count(c,trainer_of(c,request))})

@owner_router.get("/support-unread")
def owner_unread(request:Request):
    with db() as c:
        owner_of(c,request)
        return reply({"unread":unread_count(c)})


def ticket_dto(row,owner=False):
    result={"id":str(row["id"]),"category":row["category"],"status":row["status"],"revision":row["revision"],
        "createdAt":row["created_at"].isoformat(),"updatedAt":row["updated_at"].isoformat()}
    if owner:result["accountId"]=str(row["account_id"])
    return result

def get_ticket(c,tid,aid=None,lock=False):
    row=c.execute("""SELECT id,account_id,category,status,revision,created_at,updated_at,diagnostics,trainer_seen,owner_seen FROM td_auth.support_tickets
        WHERE id=%s AND (%s::uuid IS NULL OR account_id=%s)"""+(" FOR UPDATE" if lock else ""),(tid,aid,aid)).fetchone()
    if not row:fail(404,"Обращение недоступно.")
    return row

def detail(c,tid,aid=None):
    row=get_ticket(c,tid,aid)
    events=c.execute("""SELECT revision,actor,kind,body,status,created_at FROM td_auth.support_events
        WHERE ticket_id=%s ORDER BY revision DESC LIMIT 201""",(tid,)).fetchall()
    return {"ticket":ticket_dto(row,aid is None),"diagnostics":row["diagnostics"],"events":[{"revision":e["revision"],"actor":e["actor"],"kind":e["kind"],
        "body":e["body"],"status":e["status"],"createdAt":e["created_at"].isoformat()} for e in reversed(events[:200])],"hasOlder":len(events)>200}

@router.get("/support")
@native_router.get("/support")
def trainer_list(request:Request):
    with db() as c:return reply(list_tickets(c,trainer_of(c,request)))

@owner_router.get("/support")
def owner_list(request:Request):
    with db() as c:
        owner_of(c,request)
        return reply(list_tickets(c))

@router.get("/support/{tid}")
@native_router.get("/support/{tid}")
def trainer_detail(tid:UUID,request:Request):
    with db() as c:return reply(detail(c,tid,trainer_of(c,request)))

@owner_router.get("/support/{tid}")
def owner_detail(tid:UUID,request:Request):
    with db() as c:
        owner_of(c,request)
        return reply(detail(c,tid))

@native_router.post("/support")
def native_create(request:Request,data:dict=Depends(native_json_body)):
    return create(request,data)

@router.post("/support")
def create(request:Request,data:dict=Depends(json_body)):
    if set(data)-{"diagnostics"}!={"id","category","body","privacyConfirmed"} or data["category"] not in CATEGORIES or data["privacyConfirmed"] is not True:
        fail(400,"Выбери категорию и подтверди, что сообщение не содержит чужих личных данных.")
    tid=parse_id(data["id"]);body=text_of(data["body"],1000,"Сообщение — от 1 до 1000 символов.");diagnostics=diagnostics_of(data.get("diagnostics"))
    with db() as c:
        aid=trainer_of(c,request);rate(("support:"+str(aid),30))
        c.execute("SELECT id FROM td_auth.accounts WHERE id=%s FOR UPDATE",(aid,))
        old=c.execute("SELECT account_id,category,diagnostics FROM td_auth.support_tickets WHERE id=%s",(tid,)).fetchone()
        if old:
            if old["account_id"]!=aid:fail(404,"Обращение недоступно.")
            first=c.execute("SELECT body FROM td_auth.support_events WHERE ticket_id=%s AND revision=1",(tid,)).fetchone()
            if old["category"]!=data["category"] or first["body"]!=body or old["diagnostics"]!=diagnostics:fail(409,"Идентификатор обращения уже использован.")
            return reply(detail(c,tid,aid))
        if c.execute("SELECT count(*) AS n FROM td_auth.support_tickets WHERE account_id=%s AND status<>'closed'",(aid,)).fetchone()["n"]>=20:
            fail(409,"Слишком много открытых обращений.")
        c.execute("INSERT INTO td_auth.support_tickets(id,account_id,category,diagnostics) VALUES (%s,%s,%s,%s)",(tid,aid,data["category"],Jsonb(diagnostics) if diagnostics is not None else None))
        c.execute("""INSERT INTO td_auth.support_events(ticket_id,revision,operation_id,actor,kind,body,status)
            VALUES (%s,1,%s,'trainer','message',%s,'new')""",(tid,tid,body))
        return reply(detail(c,tid,aid))

def append(c,tid,data,aid=None):
    actor="owner" if aid is None else "trainer"
    if set(data)!={"operationId","revision","action","body","status","privacyConfirmed"}:
        fail(400,"Неизвестные поля обращения.")
    op=parse_id(data["operationId"]);revision=data["revision"];action=data["action"]
    if type(revision) is not int or revision<1 or action not in ("message","status"):fail(400,"Некорректная операция.")
    row=get_ticket(c,tid,aid,True)
    if action=="message":
        if data["privacyConfirmed"] is not True or data["status"] is not None:fail(400,"Подтверди отсутствие чужих личных данных.")
        body=text_of(data["body"],1000,"Сообщение — от 1 до 1000 символов.")
        status=row["status"]
    else:
        if actor!="owner":fail(403,"Статус изменяет поддержка.")
        if data["body"]!="" or data["status"] not in STATUSES:fail(400,"Некорректный статус.")
        body="";status=data["status"]
    previous=c.execute("SELECT revision,actor,kind,body,status FROM td_auth.support_events WHERE ticket_id=%s AND operation_id=%s",(tid,op)).fetchone()
    if previous:
        if previous["revision"]!=revision+1 or previous["actor"]!=actor or previous["kind"]!=action or previous["body"]!=body or (action=="status" and previous["status"]!=status):
            fail(409,"Идентификатор операции уже использован.")
        return reply(detail(c,tid,aid))
    if revision!=row["revision"]:fail(409,"Обращение изменилось. Обнови переписку.")
    if action=="message" and status=="closed":fail(409,"Обращение закрыто.")
    if action=="status" and status==row["status"]:fail(409,"Статус уже установлен.")
    if revision>=1000:fail(409,"Достигнут предел истории обращения.")
    c.execute("UPDATE td_auth.support_tickets SET revision=%s,status=%s,updated_at=now() WHERE id=%s",(revision+1,status,tid))
    c.execute("""INSERT INTO td_auth.support_events(ticket_id,revision,operation_id,actor,kind,body,status)
        VALUES (%s,%s,%s,%s,%s,%s,%s)""",(tid,revision+1,op,actor,action,body,status))
    if actor=="owner":
        enqueue(c,tid,revision+1)
    return reply(detail(c,tid,aid))

@native_router.post("/support/{tid}")
def native_append(tid:UUID,request:Request,data:dict=Depends(native_json_body)):
    return trainer_append(tid,request,data)

@router.post("/support/{tid}")
def trainer_append(tid:UUID,request:Request,data:dict=Depends(json_body)):
    with db() as c:
        aid=trainer_of(c,request);rate(("support:"+str(aid),30))
        return append(c,tid,data,aid)

@owner_router.post("/support/{tid}")
def owner_append(tid:UUID,request:Request,data:dict=Depends(json_body)):
    with db() as c:
        owner_of(c,request,lock=True);rate(("owner-support:global",60))
        return append(c,tid,data)


def seen(c,tid,data,aid=None):
    if set(data)!={"revision"} or type(data["revision"]) is not int or data["revision"]<1:fail(400,"Некорректная версия просмотра.")
    row=get_ticket(c,tid,aid,True)
    if data["revision"]>row["revision"]:fail(409,"Обнови обращение.")
    if aid is None:
        c.execute("UPDATE td_auth.support_tickets SET owner_seen=GREATEST(owner_seen,%s) WHERE id=%s",(data["revision"],tid))
    else:
        c.execute("UPDATE td_auth.support_tickets SET trainer_seen=GREATEST(trainer_seen,%s) WHERE id=%s",(data["revision"],tid))
    return reply({"unread":unread_count(c,aid)})

@router.post("/support/{tid}/seen")
def trainer_seen(tid:UUID,request:Request,data:dict=Depends(json_body)):
    with db() as c:return seen(c,tid,data,trainer_of(c,request))

@native_router.post("/support/{tid}/seen")
def native_seen(tid:UUID,request:Request,data:dict=Depends(native_json_body)):
    return trainer_seen(tid,request,data)

@owner_router.post("/support/{tid}/seen")
def owner_seen(tid:UUID,request:Request,data:dict=Depends(json_body)):
    with db() as c:
        owner_of(c,request,lock=True)
        return seen(c,tid,data)
