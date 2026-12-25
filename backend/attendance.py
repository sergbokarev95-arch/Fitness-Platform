"""Actual attendance and explicitly confirmed regular-session charges, atomically."""
from datetime import datetime, timezone
from uuid import UUID
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate
from backend.accounts_db import db
from backend.requests import collection_week,lock_group
from backend.schedules import publication_for
from backend.charge_ledger import charged_for_week,changes_for,append_changes

STATUSES={"present","absent","unmarked"}

def records(c,gid,week):
    rows=c.execute("""SELECT DISTINCT ON (session_id) session_id,revision,statuses
        FROM td_auth.attendance_revisions WHERE group_id=%s AND week=%s
        ORDER BY session_id,revision DESC""",(gid,week)).fetchall()
    charges=charged_for_week(c,gid,week)
    return {str(row["session_id"]):{"revision":row["revision"],"statuses":row["statuses"],"charges":charges.get(str(row["session_id"]),{})} for row in rows}

def attach_personal_payments(c,gid,sessions,marks):
    """Trainer only. Resolve receipts and reversals once for the completed personal slots."""
    people={s["id"]:{m["id"] for m in s["members"]} for s in sessions
            if s["trainingType"]=="personal" and s["id"] in marks}
    if not people:return
    rows=c.execute("""SELECT DISTINCT ON (session_id,account_id) session_id,account_id,kind
        FROM td_auth.personal_payment_events WHERE group_id=%s AND session_id=ANY(%s::uuid[])
        ORDER BY session_id,account_id,revision DESC""",(gid,list(people))).fetchall()
    paid={(str(r["session_id"]),str(r["account_id"])) for r in rows if r["kind"]=="receipt"}
    for sid,ids in people.items():
        marks[sid]["personalPaid"]={aid:(sid,aid) in paid for aid in ids}

def active_clients(c,gid):
    return {str(row["account_id"]) for row in c.execute(
        "SELECT account_id FROM td_auth.memberships WHERE group_id=%s AND role='client'",(gid,)).fetchall()}

def projection(pub,stored,active,now=None):
    if not pub or pub["state"]!="published":return {}
    minute=(now if now is not None else datetime.now(timezone.utc).timestamp()/60)
    result={}
    for s in pub["sessions"]:
        if s["trainingType"] not in ("regular","personal") or s["b"]>minute:continue
        row=stored.get(s["id"],{"revision":0,"statuses":{},"charges":{}})
        result[s["id"]]={**row,"editableMembers":[m["id"] for m in s["members"] if m["id"] in active]}
    return result

@native_router.post("/groups/{group_id}/attendance")
def native_mark(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return mark(group_id,request,data)

@router.post("/groups/{group_id}/attendance")
def mark(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    week=collection_week(data.get("week"))
    try:sid=str(UUID(data.get("sessionId")))
    except (ValueError,TypeError,AttributeError):fail(400,"Некорректная тренировка.")
    revision=data.get("revision")
    publication_revision=data.get("publicationRevision")
    changes=data.get("statuses")
    if type(revision) is not int or revision<0 or type(publication_revision) is not int or publication_revision<1:
        fail(400,"Некорректная версия посещаемости.")
    if not isinstance(changes,dict) or not 1<=len(changes)<=3 or any(not isinstance(v,str) or v not in STATUSES for v in changes.values()):
        fail(400,"Выбери отметку для участника.")
    explicit=data.get("charges",{})
    if not isinstance(explicit,dict) or not set(explicit)<=set(changes) or any(type(v) is not bool for v in explicit.values()):
        fail(400,"Некорректное решение о списании.")
    with db() as c:
        account=account_of(c,request)
        lock_group(c,group_id,account,True)
        rate(("attendance:"+str(account["id"]),60))
        pub=publication_for(c,group_id,week)
        if not pub or pub["state"]!="published" or pub["revision"]!=publication_revision:
            fail(409,"Расписание изменилось. Обнови календарь.")
        s=next((s for s in pub["sessions"] if s["id"]==sid and s["trainingType"] in ("regular","personal")),None)
        if s is None or s["b"]>datetime.now(timezone.utc).timestamp()/60:
            fail(409,"Отметка доступна только после окончания неотменённой тренировки.")
        allowed={m["id"] for m in s["members"]}&active_clients(c,group_id)
        if not set(changes)<=allowed:fail(400,"Участник недоступен для этой тренировки.")
        row=c.execute("""SELECT revision,statuses FROM td_auth.attendance_revisions
            WHERE group_id=%s AND week=%s AND session_id=%s ORDER BY revision DESC LIMIT 1""",(group_id,week,sid)).fetchone()
        current=row["revision"] if row else 0
        old=row["statuses"] if row else {}
        new=dict(old)
        for aid,status in changes.items():
            if status=="unmarked":new.pop(aid,None)
            else:new[aid]=status
        # Legacy callers expect the entire request to fail on insufficient funds.
        separate=data.get("saveFundedSeparately") is True
        before,after,unfunded=changes_for(c,group_id,week,sid,s,old,new,changes,explicit,separate=separate)
        for aid in unfunded:
            if aid in old:new[aid]=old[aid]
            else:new.pop(aid,None)
        extra={"unfunded":unfunded} if separate else {}
        personal={}
        if s["trainingType"]=="personal":
            attach_personal_payments(c,group_id,[s],{sid:personal})
        if new==old and before==after and revision in (current,current-1):
            return reply({**extra,"attendance":{"revision":current,"statuses":old,"charges":before,"editableMembers":sorted(allowed),**personal}})
        if revision!=current:fail(409,"Отметки уже изменились. Обнови календарь.")
        c.execute("""INSERT INTO td_auth.attendance_revisions(group_id,week,session_id,revision,statuses,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s)""",(group_id,week,sid,current+1,Jsonb(new),account["id"]))
        append_changes(c,group_id,week,sid,current+1,before,after,account["id"])
        return reply({**extra,"attendance":{"revision":current+1,"statuses":new,"charges":after,"editableMembers":sorted(allowed),**personal}})
