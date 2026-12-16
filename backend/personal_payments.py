"""External payments for individual completed personal sessions, not credits."""
from datetime import datetime, timezone
from psycopg.types.json import Jsonb
from backend.accounts import account_of, fail, reply, rate
from backend.accounts_db import db
from backend.session_pages import session_boundary,session_cursor
from backend.requests import lock_group, collection_week
from backend.schedules import publication_for
from backend.tariffs import current_tariff

def personal_view(c,gid,aid,trainer):
    from backend.payments import payment_page
    page=payment_page(c,gid,aid,personal=True)
    events=page["items"]
    total=c.execute("""SELECT COALESCE(SUM(CASE WHEN kind='receipt' THEN (payload->>'amountMinor')::bigint
        ELSE -(payload->>'amountMinor')::bigint END),0) AS money
        FROM td_auth.personal_payment_events WHERE group_id=%s AND account_id=%s""",(gid,aid)).fetchone()
    completed=completed_page(c,gid,aid)
    return {"revision":events[0]["revision"] if events else 0,"paidMinor":int(total["money"]),"events":events,
        "sessions":completed["items"],"hasOlder":bool(page["next"] or completed["next"]),
        "personalBefore":page["next"],"hasOlderSessions":bool(completed["next"]),"completedBefore":completed["next"]}


def completed_page(c,gid,aid,before=None):
    # Only current published revisions, and only this client's completed personal sessions.
    slots=c.execute("""WITH latest AS (
        SELECT DISTINCT ON (week) week,revision,payload FROM td_auth.schedule_publications
        WHERE group_id=%s ORDER BY week,revision DESC
        ), candidates AS (
        SELECT l.week,l.revision,l.payload->>'timezone' AS zone,s
        FROM latest l CROSS JOIN LATERAL jsonb_array_elements(l.payload->'sessions') s
        WHERE l.payload->>'state'='published' AND s->>'trainingType'='personal'
        AND s->'members' @> %s AND (s->>'b')::bigint<=%s
        AND ((s->>'a')::bigint,(s->>'id')::uuid)<(%s,%s)
        )
        SELECT week,revision,zone,s FROM candidates ORDER BY (s->>'a')::bigint DESC,(s->>'id')::uuid DESC LIMIT 101""",
        (gid,Jsonb([{"id":str(aid)}]),int(datetime.now(timezone.utc).timestamp()//60),*session_boundary(before))).fetchall()
    status=c.execute("""SELECT DISTINCT ON (session_id) session_id,kind,payload
        FROM td_auth.personal_payment_events WHERE group_id=%s AND account_id=%s
        AND session_id=ANY(%s::uuid[])
        ORDER BY session_id,revision DESC""",(gid,aid,[r["s"]["id"] for r in slots[:100]])).fetchall()
    by_id={str(r["session_id"]):r for r in status}
    sessions=[]
    for row in slots[:100]:
        s=row["s"];e=by_id.get(s["id"])
        paid=bool(e and e["kind"]=="receipt")
        sessions.append({"sessionId":s["id"],"week":row["week"].isoformat(),"publicationRevision":row["revision"],
            "date":s["date"],"start":s["start"],"timezone":row["zone"],"paid":paid,
            "amountMinor":e["payload"]["amountMinor"] if paid else None})
    return {"items":sessions,"next":session_cursor(slots)}

def record_personal(group_id,request,data):
    # Local import keeps the common receipts module independent at load time.
    from backend.payments import parse_id,parse_date,client_access,group_today,receipt_view
    aid=parse_id(data.get("clientId"));op=parse_id(data.get("operationId"));sid=parse_id(data.get("sessionId"))
    revision=data.get("revision")
    action=data.get("action")
    if type(revision) is not int or revision<0 or action not in ("personal_receipt","personal_reverse"):
        fail(400,"Некорректная операция.")
    with db() as c:
        account=account_of(c,request);lock_group(c,group_id,account,True)
        client_access(c,group_id,aid);rate(("payments:"+str(account["id"]),60))
        existing=c.execute("""SELECT request_body FROM td_auth.personal_payment_events
            WHERE group_id=%s AND account_id=%s AND operation_id=%s""",(group_id,aid,op)).fetchone()
        if existing:
            if existing["request_body"]!=data:fail(409,"Этот идентификатор уже использован.")
            return reply(receipt_view(c,group_id,aid,True))
        current=c.execute("SELECT COALESCE(MAX(revision),0) AS revision FROM td_auth.personal_payment_events WHERE group_id=%s AND account_id=%s",(group_id,aid)).fetchone()["revision"]
        if current!=revision:fail(409,"История персональных оплат изменилась.")
        old=c.execute("""SELECT kind,payload FROM td_auth.personal_payment_events
            WHERE group_id=%s AND account_id=%s AND session_id=%s ORDER BY revision DESC LIMIT 1""",(group_id,aid,sid)).fetchone()
        if action=="personal_receipt":
            if old and old["kind"]=="receipt":fail(409,"Тренировка уже оплачена.")
            tariff=current_tariff(c,group_id)
            if not tariff or not tariff["personalPriceMinor"] or type(data.get("tariffRevision")) is not int or tariff["revision"]!=data["tariffRevision"]:
                fail(409,"Персональный тариф не настроен или изменился.")
            amount=data.get("amountMinor")
            if type(amount) is not int or amount!=tariff["personalPriceMinor"]:fail(400,"Укажи точную стоимость одной персональной тренировки.")
            paid=parse_date(data.get("paidOn"))
            if paid>group_today(c,group_id):fail(400,"Дата оплаты ещё не наступила.")
            week=collection_week(data.get("week"));pub=publication_for(c,group_id,week)
            if not pub or pub["state"]!="published" or type(data.get("publicationRevision")) is not int or pub["revision"]!=data["publicationRevision"]:
                fail(409,"Расписание изменилось.")
            session=next((s for s in pub["sessions"] if s["id"]==str(sid) and s["trainingType"]=="personal"),None)
            if not session or session["b"]>datetime.now(timezone.utc).timestamp()/60 or [m["id"] for m in session["members"]]!=[str(aid)]:
                fail(409,"Доступна оплата только завершённой персональной тренировки этого клиента.")
            payload={"amountMinor":amount,"paidOn":paid.isoformat(),"tariff":tariff,"week":week.isoformat(),
                "date":session["date"],"start":session["start"],"timezone":pub["timezone"]}
            kind="receipt"
        else:
            if not old or old["kind"]!="receipt":fail(409,"Оплата не найдена или уже отменена.")
            payload=old["payload"];kind="reverse"
        c.execute("""INSERT INTO td_auth.personal_payment_events(group_id,account_id,revision,operation_id,session_id,kind,payload,request_body,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)""",(group_id,aid,current+1,op,sid,kind,Jsonb(payload),Jsonb(data),account["id"]))
        return reply(receipt_view(c,group_id,aid,True))
