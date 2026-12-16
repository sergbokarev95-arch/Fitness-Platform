"""Private, separately consented questionnaire for the synthetic-only pilot."""
from uuid import UUID
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate,text_of
from backend.accounts_db import db
from backend.requests import lock_group

FIELDS=("contraindications","operations","births","chronic","supplements","medications")
CONSENT_VERSION=1

def access(c,gid,request,client_id):
    actor=account_of(c,request)
    group=lock_group(c,gid,actor)
    trainer=group["role"]=="trainer"
    aid=client_id if trainer else actor["id"]
    if aid is None or (not trainer and client_id is not None and client_id!=aid):
        fail(404,"Анкета недоступна.")
    if not c.execute("""SELECT 1 FROM td_auth.memberships m JOIN td_auth.accounts a ON a.id=m.account_id
        WHERE m.group_id=%s AND m.account_id=%s AND m.role='client' AND NOT a.blocked""",(gid,aid)).fetchone():
        fail(404,"Анкета недоступна.")
    return actor,aid,trainer

def view(c,gid,aid):
    row=c.execute("""SELECT revision,consent_version,fields,consent_at,updated_at FROM td_auth.client_health_forms
        WHERE group_id=%s AND account_id=%s""",(gid,aid)).fetchone()
    active=bool(row and row["consent_version"]==CONSENT_VERSION)
    result={"revision":row["revision"] if row else 0,"consent":active,"consentVersion":CONSENT_VERSION}
    if active:
        result.update(fields=row["fields"],consentAt=row["consent_at"].isoformat(),updatedAt=row["updated_at"].isoformat())
    return result

@router.get("/groups/{group_id}/health-form")
@native_router.get("/groups/{group_id}/health-form")
def get_form(group_id:UUID,request:Request,clientId:UUID|None=None):
    with db() as c:
        _,aid,_=access(c,group_id,request,clientId)
        return reply(view(c,group_id,aid))

@native_router.post("/groups/{group_id}/health-form")
def native_save(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return save(group_id,request,data)

@router.post("/groups/{group_id}/health-form")
def save(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    action=data.get("action");revision=data.get("revision")
    if action not in ("submit","update","revoke") or type(revision) is not int or revision<0:
        fail(400,"Некорректная операция.")
    keys={"action","revision"}
    if action=="submit":keys|={"consentVersion","acceptConsent","fields"}
    elif action=="update":keys|={"fields","clientId"}
    if set(data)!=keys:fail(400,"Некорректные поля анкеты.")
    client_id=None
    if action=="update":
        try:client_id=UUID(data["clientId"])
        except (ValueError,TypeError,AttributeError):fail(400,"Некорректный клиент.")
    fields=None
    if action!="revoke":
        raw=data["fields"]
        if not isinstance(raw,dict) or set(raw)!=set(FIELDS):fail(400,"Проверь поля анкеты.")
        fields={}
        for key in FIELDS:
            value=raw[key]
            if not isinstance(value,str):fail(400,"Проверь поля анкеты.")
            fields[key]=text_of(value,200,"Каждое поле — до 200 символов.") if value.strip() else ""
    if action=="submit" and (type(data["consentVersion"]) is not int or data["consentVersion"]!=CONSENT_VERSION or data["acceptConsent"] is not True):
        fail(400,"Необходимо отдельное согласие.")
    with db() as c:
        actor,aid,trainer=access(c,group_id,request,client_id)
        if trainer!=(action=="update"):fail(404,"Операция недоступна.")
        rate(("health-form:"+str(actor["id"]),30))
        old=view(c,group_id,aid);current=old["revision"]
        if current!=revision:fail(409,"Анкета изменилась. Открой её заново.")
        if action=="submit" and old["consent"]:fail(409,"Анкета уже заполнена.")
        if action=="update" and not old["consent"]:fail(409,"Нет согласия клиента.")
        if action=="revoke" and not old["consent"]:return reply(old)
        if action=="submit":
            c.execute("""INSERT INTO td_auth.client_health_forms(group_id,account_id,revision,consent_version,fields,consent_at)
                VALUES (%s,%s,%s,%s,%s,now()) ON CONFLICT(group_id,account_id) DO UPDATE SET revision=EXCLUDED.revision,
                consent_version=EXCLUDED.consent_version,fields=EXCLUDED.fields,consent_at=now(),updated_at=now()""",
                (group_id,aid,current+1,CONSENT_VERSION,Jsonb(fields)))
        elif action=="update":
            c.execute("UPDATE td_auth.client_health_forms SET revision=%s,fields=%s,updated_at=now() WHERE group_id=%s AND account_id=%s",
                (current+1,Jsonb(fields),group_id,aid))
        else:
            c.execute("""UPDATE td_auth.client_health_forms SET revision=%s,consent_version=NULL,fields=NULL,consent_at=NULL,updated_at=now()
                WHERE group_id=%s AND account_id=%s""",(current+1,group_id,aid))
        return reply(view(c,group_id,aid))
