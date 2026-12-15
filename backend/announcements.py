"""Authenticated, group-independent platform notices. No user or group content is queried."""
from uuid import UUID
from fastapi import Depends, Request
from backend.accounts import router, native_router, account_of, json_body, fail, reply, rate, text_of
from backend.accounts_db import db
from backend.owner import router as owner_router, owner_of

def dto(row, owner=False):
    result = {"id": str(row["id"]), "title": row["title"], "body": row["body"],
              "createdAt": row["created_at"].isoformat()}
    if owner:
        result["withdrawnAt"] = row["withdrawn_at"].isoformat() if row["withdrawn_at"] else None
    return result

@router.get("/announcements")
@native_router.get("/announcements")
def active(request: Request):
    with db() as c:
        account_of(c, request)
        rows = c.execute("""SELECT id,title,body,created_at FROM td_auth.platform_announcements
            WHERE withdrawn_at IS NULL ORDER BY created_at DESC,id LIMIT 30""").fetchall()
        return reply({"announcements": [dto(r) for r in rows]})

@owner_router.get("/announcements")
def history(request: Request):
    with db() as c:
        owner_of(c, request)
        rows = c.execute("""SELECT * FROM td_auth.platform_announcements
            ORDER BY (withdrawn_at IS NOT NULL),created_at DESC,id LIMIT 101""").fetchall()
        return reply({"announcements": [dto(r, True) for r in rows[:100]], "hasOlder": len(rows)>100})

@owner_router.post("/announcements")
def publish(request: Request, data: dict=Depends(json_body)):
    if set(data)!={"id","title","body","privacyConfirmed"} or data.get("privacyConfirmed") is not True:
        fail(400,"Подтверди отсутствие личных данных и секретов.")
    try:
        aid=UUID(data["id"])
    except (ValueError,TypeError,AttributeError):
        fail(400,"Некорректный идентификатор.")
    title=text_of(data["title"],100,"Заголовок: от 1 до 100 символов.")
    body=text_of(data["body"],1000,"Текст: от 1 до 1000 символов, без управляющих символов.")
    with db() as c:
        owner_of(c,request,lock=True)
        rate(("owner-announcements:global",30))
        c.execute("SELECT pg_advisory_xact_lock(847120744)")
        old=c.execute("SELECT * FROM td_auth.platform_announcements WHERE id=%s",(aid,)).fetchone()
        if old:
            if old["title"]!=title or old["body"]!=body:
                fail(409,"Идентификатор уже использован.")
            return reply({"announcement":dto(old,True)})
        count=c.execute("SELECT count(*) AS n FROM td_auth.platform_announcements WHERE withdrawn_at IS NULL").fetchone()["n"]
        if count>=30:
            fail(409,"Сначала сними одно из действующих объявлений.")
        row=c.execute("""INSERT INTO td_auth.platform_announcements(id,title,body)
            VALUES (%s,%s,%s) RETURNING *""",(aid,title,body)).fetchone()
        return reply({"announcement":dto(row,True)})

@owner_router.post("/announcements/{announcement_id}/withdraw")
def withdraw(announcement_id: UUID, request: Request, data: dict=Depends(json_body)):
    if data:
        fail(400,"Неизвестные параметры.")
    with db() as c:
        owner_of(c,request,lock=True)
        rate(("owner-announcements:global",30))
        c.execute("SELECT pg_advisory_xact_lock(847120744)")
        row=c.execute("""UPDATE td_auth.platform_announcements
            SET withdrawn_at=COALESCE(withdrawn_at,now()) WHERE id=%s RETURNING *""",(announcement_id,)).fetchone()
        if not row:
            fail(404,"Объявление не найдено.")
        return reply({"announcement":dto(row,True)})
