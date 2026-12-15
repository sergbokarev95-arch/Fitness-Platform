"""Versioned group tariffs, independent of payments and attendance."""
from uuid import UUID
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router, native_router, account_of, json_body, native_json_body, fail, reply, rate
from backend.accounts_db import db
from backend.requests import lock_group

MAX_PRICE_MINOR=1_000_000_000

def validate(data):
    revision=data.get("revision")
    mode=data.get("mode")
    price=data.get("priceMinor")
    count=data.get("sessionCount")
    personal=data.get("personalPriceMinor")
    if type(revision) is not int or not 0<=revision<2_000_000_000:
        fail(400,"Некорректная версия тарифа.")
    if mode not in ("per_session","monthly") or data.get("currency")!="RUB":
        fail(400,"Выбери формат оплаты в рублях.")
    if type(price) is not int or not 1<=price<=MAX_PRICE_MINOR:
        fail(400,"Укажи положительную стоимость.")
    if type(count) is not int or not 1<=count<=100 or (mode=="per_session" and count!=1):
        fail(400,"Проверь количество занятий.")
    if personal is not None and (type(personal) is not int or not 1<=personal<=MAX_PRICE_MINOR):
        fail(400,"Проверь стоимость персональной тренировки.")
    return revision,{"mode":mode,"currency":"RUB","priceMinor":price,"sessionCount":count,"personalPriceMinor":personal}

def current_tariff(c,gid):
    row=c.execute("""SELECT revision,terms FROM td_auth.tariff_revisions
        WHERE group_id=%s ORDER BY revision DESC LIMIT 1""",(gid,)).fetchone()
    return {"revision":row["revision"],**row["terms"]} if row else None

@native_router.post("/groups/{group_id}/tariff")
def native_save(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return save(group_id,request,data)

@router.post("/groups/{group_id}/tariff")
def save(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    revision,terms=validate(data)
    with db() as c:
        account=account_of(c,request)
        lock_group(c,group_id,account,True)
        rate(("tariff:"+str(account["id"]),60))
        current=current_tariff(c,group_id)
        version=current["revision"] if current else 0
        if current and terms=={k:v for k,v in current.items() if k!="revision"} and revision in (version,version-1):
            return reply({"tariff":current})
        if revision!=version:
            fail(409,"Тариф изменился. Открой настройки группы заново.")
        c.execute("""INSERT INTO td_auth.tariff_revisions(group_id,revision,terms,actor_id)
            VALUES (%s,%s,%s,%s)""",(group_id,version+1,Jsonb(terms),account["id"]))
        return reply({"tariff":{"revision":version+1,**terms}})
