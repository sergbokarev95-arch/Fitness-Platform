"""Manual external receipts, no automatic consumption or payment gateway."""
from datetime import date, datetime, timezone
from uuid import UUID
from zoneinfo import ZoneInfo
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate
from backend.accounts_db import db
from backend.requests import lock_group
from backend.tariffs import current_tariff,MAX_PRICE_MINOR
from backend.personal_payments import personal_view,record_personal,completed_page
from backend.charge_ledger import summary,charge_page,attendance_stats
from backend.entitlements import balance
from backend.client_cards import card_view,save_profile,training_page

def parse_id(value):
    try:return UUID(value)
    except (ValueError,TypeError,AttributeError):fail(400,"Некорректный идентификатор.")

def parse_date(value):
    try:
        d=date.fromisoformat(value)
        if d.isoformat()!=value:raise ValueError()
        return d
    except (ValueError,TypeError):fail(400,"Укажи дату в формате ГГГГ-ММ-ДД.")

def client_access(c,gid,aid):
    if not c.execute("SELECT 1 FROM td_auth.memberships WHERE group_id=%s AND account_id=%s AND role='client'",(gid,aid)).fetchone():
        fail(404,"Клиент недоступен.")

def group_today(c,gid):
    row=c.execute("SELECT settings FROM td_auth.group_work_settings WHERE group_id=%s",(gid,)).fetchone()
    return datetime.now(ZoneInfo(row["settings"]["timezone"]) if row else timezone.utc).date()

def payment_page(c,gid,aid,personal=False,before=None):
    params=(gid,aid)
    if before is not None:
        if not before.isascii() or not before.isdigit() or not 1<=int(before)<=2147483647:
            fail(400,"Некорректная граница истории.")
        params+=(int(before),)
    # Both table and ID column are constants, never supplied by the request.
    table,column,key=("personal_payment_events","session_id","sessionId") if personal else ("payment_events","receipt_id","receiptId")
    boundary=" AND revision<%s" if before is not None else ""
    rows=c.execute(f"""SELECT revision,{column},kind,payload,created_at
        FROM td_auth.{table} WHERE group_id=%s AND account_id=%s{boundary}
        ORDER BY revision DESC LIMIT 101""",params).fetchall()
    events=[{"revision":r["revision"],key:str(r[column]),"kind":r["kind"],
             "createdAt":r["created_at"].isoformat(),**r["payload"]} for r in rows[:100]]
    return {"items":events,"next":str(rows[99]["revision"]) if len(rows)>100 else None}


def receipt_view(c,gid,aid,trainer):
    page=payment_page(c,gid,aid)
    events=page["items"]
    totals=c.execute("""SELECT COALESCE(SUM(CASE WHEN kind='receipt' THEN (payload->>'amountMinor')::bigint
        ELSE -(payload->>'amountMinor')::bigint END),0) AS money,
        COALESCE(SUM(CASE WHEN kind='receipt' THEN (payload->>'units')::bigint
        ELSE -(payload->>'units')::bigint END),0) AS units
        FROM td_auth.payment_events WHERE group_id=%s AND account_id=%s""",(gid,aid)).fetchone()
    today=group_today(c,gid).isoformat()
    return {"revision":events[0]["revision"] if events else 0,"paidMinor":int(totals["money"]),"purchasedUnits":int(totals["units"]),
        "events":events,"hasOlder":bool(page["next"]),"paymentsBefore":page["next"],"tariff":current_tariff(c,gid) if trainer else None,
        "today":today,"personal":personal_view(c,gid,aid,trainer),
        **summary(c,gid,aid,today),"card":card_view(c,gid,aid)}

@native_router.get("/groups/{group_id}/payments")
@router.get("/groups/{group_id}/payments")
def get_payments(group_id:UUID,request:Request,clientId:UUID|None=None,
                 history:str|None=None,before:str|None=None,balanceOnly:bool=False):
    with db() as c:
        account=account_of(c,request)
        g=lock_group(c,group_id,account)
        trainer=g["role"]=="trainer"
        aid=clientId if trainer else account["id"]
        if aid is None or (not trainer and clientId is not None and clientId!=aid):
            fail(404,"Клиент недоступен.")
        client_access(c,group_id,aid)
        if balanceOnly:
            units=balance(c,group_id,aid,group_today(c,group_id).isoformat())
            stats=attendance_stats(c,group_id,aid)
            # All unreversed credits, including expired and not-yet-active ones.
            purchased=sum(units[k] for k in ("remainingUnits","usedUnits","expiredUnits","futureUnits"))
            if units["unmatchedUnits"]:
                return reply({"remainingUnits":0,"needsReview":True})
            return reply({"remainingUnits":units["remainingUnits"],"needsReview":False,
                          "purchasedUnits":purchased,"chargedPresent":stats["chargedPresent"],
                          "chargedAbsent":stats["chargedAbsent"]})
        if history is not None or before is not None:
            if history not in ("charges","payments","personal","training","completed") or not before or len(before)>80:
                fail(400,"Некорректная страница истории.")
            if history=="training":return reply(training_page(c,group_id,aid,before))
            if history=="completed":return reply(completed_page(c,group_id,aid,before))
            if history=="charges":return reply(charge_page(c,group_id,aid,before))
            return reply(payment_page(c,group_id,aid,history=="personal",before))
        return reply(receipt_view(c,group_id,aid,trainer))

@native_router.post("/groups/{group_id}/payments")
def native_record(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return record(group_id,request,data)

@router.post("/groups/{group_id}/payments")
def record(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if data.get("action") in ("card_profile","card_initial"):return save_profile(group_id,request,data)
    if data.get("action") in ("personal_receipt","personal_reverse"):
        return record_personal(group_id,request,data)
    aid=parse_id(data.get("clientId"))
    op=parse_id(data.get("operationId"))
    revision=data.get("revision")
    action=data.get("action")
    if type(revision) is not int or revision<0 or action not in ("receipt","reverse"):
        fail(400,"Некорректная операция.")
    with db() as c:
        account=account_of(c,request)
        lock_group(c,group_id,account,True)
        client_access(c,group_id,aid)
        rate(("payments:"+str(account["id"]),60))
        existing=c.execute("""SELECT request_body FROM td_auth.payment_events
            WHERE group_id=%s AND account_id=%s AND operation_id=%s""",(group_id,aid,op)).fetchone()
        if existing:
            if existing["request_body"]!=data:fail(409,"Этот идентификатор уже использован.")
            return reply(receipt_view(c,group_id,aid,True))
        current=c.execute("SELECT COALESCE(MAX(revision),0) AS revision FROM td_auth.payment_events WHERE group_id=%s AND account_id=%s",(group_id,aid)).fetchone()["revision"]
        if revision!=current:fail(409,"История оплат изменилась. Обнови данные.")
        if action=="receipt":
            tariff=current_tariff(c,group_id)
            if not tariff or type(data.get("tariffRevision")) is not int or data["tariffRevision"]!=tariff["revision"]:
                fail(409,"Тариф не настроен или изменился.")
            amount=data.get("amountMinor")
            units=data.get("units")
            if type(amount) is not int or not 1<=amount<=MAX_PRICE_MINOR or type(units) is not int or not 1<=units<=10000:
                fail(400,"Проверь сумму и количество занятий.")
            paid=parse_date(data.get("paidOn"))
            if paid>group_today(c,group_id):fail(400,"Дата оплаты ещё не наступила.")
            start=end=None
            if tariff["mode"]=="per_session":
                if amount!=units*tariff["priceMinor"] or data.get("periodStart") is not None or data.get("periodEnd") is not None:
                    fail(400,"Сумма должна точно соответствовать числу занятий по тарифу.")
            else:
                if amount!=tariff["priceMinor"] or units!=tariff["sessionCount"]:
                    fail(400,"Укажи точную стоимость одного абонемента.")
                start=parse_date(data.get("periodStart"));end=parse_date(data.get("periodEnd"))
                if end<start:fail(400,"Конец периода раньше начала.")
            payload={"amountMinor":amount,"units":units,"paidOn":paid.isoformat(),"tariff":tariff,
                "periodStart":start.isoformat() if start else None,"periodEnd":end.isoformat() if end else None}
            receipt=op
        else:
            receipt=parse_id(data.get("receiptId"))
            original=c.execute("""SELECT kind,payload FROM td_auth.payment_events
                WHERE group_id=%s AND account_id=%s AND receipt_id=%s ORDER BY revision DESC LIMIT 1""",(group_id,aid,receipt)).fetchone()
            if not original or original["kind"]!="receipt":fail(409,"Оплата не найдена или уже отменена.")
            payload=original["payload"]
            if balance(c,group_id,aid,group_today(c,group_id).isoformat(),exclude=receipt)["unmatchedUnits"]:
                fail(409,"Сначала исправь связанные списания: после отмены оплаты не хватит оплаченных занятий.")
        c.execute("""INSERT INTO td_auth.payment_events(group_id,account_id,revision,operation_id,receipt_id,kind,payload,request_body,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)""",(group_id,aid,current+1,op,receipt,action,Jsonb(payload),Jsonb(data),account["id"]))
        return reply(receipt_view(c,group_id,aid,True))

