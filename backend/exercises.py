"""Trainer-only group catalogue; all edits are group-local append-only revisions."""
from uuid import UUID, uuid5, NAMESPACE_URL
import unicodedata
from fastapi import Depends, Request
from psycopg.types.json import Jsonb
from backend.accounts import router,native_router,account_of,json_body,native_json_body,fail,reply,rate,text_of
from backend.accounts_db import db
from backend.requests import lock_group

CATEGORIES=("legs","glutes","back","chest","shoulders","arms","core","cardio","mobility","other")
UNITS=("kg","machine","bodyweight","seconds","minutes")
# Stable IDs, never renumber or repurpose. Basic labels, not prescribed workouts.
SEEDS=(
("squat","Приседания","legs","bodyweight"),("barbell-squat","Приседания со штангой","legs","kg"),
("leg-press","Жим ногами","legs","kg"),("lunge","Выпады","legs","bodyweight"),
("leg-extension","Разгибание ног в тренажёре","legs","machine"),("leg-curl","Сгибание ног в тренажёре","legs","machine"),
("calf-raise","Подъём на носки","legs","bodyweight"),("goblet-squat","Приседания с гантелью","legs","kg"),
("hip-thrust","Ягодичный мост со штангой","glutes","kg"),("glute-bridge","Ягодичный мост","glutes","bodyweight"),
("cable-kickback","Отведение ноги в кроссовере","glutes","machine"),("hip-abduction","Разведение ног в тренажёре","glutes","machine"),
("romanian-deadlift","Румынская тяга","glutes","kg"),("step-up","Зашагивания на платформу","glutes","bodyweight"),
("lat-pulldown","Тяга верхнего блока","back","machine"),("seated-row","Тяга горизонтального блока","back","machine"),
("dumbbell-row","Тяга гантели","back","kg"),("barbell-row","Тяга штанги в наклоне","back","kg"),
("pull-up","Подтягивания","back","bodyweight"),("back-extension","Гиперэкстензия","back","bodyweight"),
("bench-press","Жим штанги лёжа","chest","kg"),("dumbbell-press","Жим гантелей лёжа","chest","kg"),
("push-up","Отжимания","chest","bodyweight"),("chest-fly","Сведение рук в тренажёре","chest","machine"),
("shoulder-press","Жим гантелей вверх","shoulders","kg"),("lateral-raise","Махи гантелями в стороны","shoulders","kg"),
("reverse-fly","Обратные разведения","shoulders","kg"),("face-pull","Тяга каната к лицу","shoulders","machine"),
("biceps-curl","Сгибание рук с гантелями","arms","kg"),("hammer-curl","Молотковые сгибания","arms","kg"),
("triceps-pushdown","Разгибание рук на блоке","arms","machine"),("overhead-extension","Разгибание рук из-за головы","arms","kg"),
("plank","Планка","core","seconds"),("side-plank","Боковая планка","core","seconds"),
("crunch","Скручивания","core","bodyweight"),("dead-bug","Мёртвый жук","core","bodyweight"),
("treadmill","Ходьба на дорожке","cardio","minutes"),("bike","Велотренажёр","cardio","minutes"),
("elliptical","Эллиптический тренажёр","cardio","minutes"),("rowing","Гребной тренажёр","cardio","minutes"),
("thoracic-rotation","Повороты грудного отдела","mobility","bodyweight"),("hip-mobility","Мобилизация тазобедренных суставов","mobility","bodyweight"),
("stretch","Растяжка","mobility","seconds"),
)

# Store overrides in the existing UUID revision table, but keep the public
# base:* IDs stable so old program and template snapshots remain valid.
BASE_STORAGE={"base:"+key:uuid5(NAMESPACE_URL,"https://trenday.ru/exercises/base/"+key) for key,_,_,_ in SEEDS}
STORAGE_BASE={eid:key for key,eid in BASE_STORAGE.items()}

def catalogue(c,gid):
    rows=c.execute("""SELECT DISTINCT ON (exercise_id) exercise_id,revision,terms,archived
        FROM td_auth.exercise_revisions WHERE group_id=%s ORDER BY exercise_id,revision DESC""",(gid,)).fetchall()
    items=[{"id":"base:"+key,"revision":0,"name":name,"category":category,"unit":unit,"archived":False,"custom":False}
        for key,name,category,unit in SEEDS]
    overrides={STORAGE_BASE[r["exercise_id"]]:r for r in rows if r["exercise_id"] in STORAGE_BASE}
    for item in items:
        if (row:=overrides.get(item["id"])) is not None:
            item.update(revision=row["revision"],archived=row["archived"],**row["terms"])
    items.extend({"id":str(r["exercise_id"]),"revision":r["revision"],**r["terms"],"archived":r["archived"],"custom":True} for r in rows if r["exercise_id"] not in STORAGE_BASE)
    return {"exercises":sorted(items,key=lambda i:(i["archived"],i["name"].casefold(),i["id"]))}

def normalized(name):
    return " ".join(unicodedata.normalize("NFKC",name).casefold().split())

@native_router.get("/groups/{group_id}/exercises")
@router.get("/groups/{group_id}/exercises")
def get_catalogue(group_id:UUID,request:Request):
    with db() as c:
        account=account_of(c,request);lock_group(c,group_id,account,True)
        return reply(catalogue(c,group_id))

@native_router.post("/groups/{group_id}/exercises")
def native_save(group_id:UUID,request:Request,data:dict=Depends(native_json_body)):
    return save(group_id,request,data)

@router.post("/groups/{group_id}/exercises")
def save(group_id:UUID,request:Request,data:dict=Depends(json_body)):
    if set(data)!={"id","revision","name","category","unit","archived"}:
        fail(400,"Неизвестные поля упражнения.")
    public_id=data.get("id")
    if not isinstance(public_id,str):fail(400,"Некорректный идентификатор упражнения.")
    builtin=public_id in BASE_STORAGE
    if builtin:eid=BASE_STORAGE[public_id]
    else:
        try:eid=UUID(public_id)
        except (ValueError,TypeError,AttributeError):fail(400,"Некорректный идентификатор упражнения.")
        if eid in STORAGE_BASE:fail(400,"Некорректный идентификатор упражнения.")
        public_id=str(eid)
    revision=data.get("revision");category=data.get("category");unit=data.get("unit");archived=data.get("archived")
    name=text_of(data.get("name"),80,"Укажи название упражнения (до 80 символов).")
    if type(revision) is not int or revision<0 or category not in CATEGORIES or unit not in UNITS or type(archived) is not bool:
        fail(400,"Проверь категорию и единицы измерения.")
    terms={"name":name,"category":category,"unit":unit}
    with db() as c:
        account=account_of(c,request);lock_group(c,group_id,account,True)
        rate(("exercises:"+str(account["id"]),60))
        row=c.execute("""SELECT revision,terms,archived FROM td_auth.exercise_revisions
            WHERE group_id=%s AND exercise_id=%s ORDER BY revision DESC LIMIT 1""",(group_id,eid)).fetchone()
        current=row["revision"] if row else 0
        if row and row["terms"]==terms and row["archived"]==archived and revision in (current,current-1):
            return reply(catalogue(c,group_id))
        if current!=revision:fail(409,"Упражнение изменилось. Обнови справочник.")
        if not row and archived and not builtin:fail(400,"Нельзя архивировать новое упражнение.")
        items=catalogue(c,group_id)["exercises"]
        if not row and not builtin and sum(i["custom"] for i in items)>=500:fail(409,"Достигнут лимит собственных упражнений (500).")
        if not archived and any(not i["archived"] and i["id"]!=public_id and normalized(i["name"])==normalized(name) for i in items):
            fail(409,"Упражнение с таким названием уже существует.")
        c.execute("""INSERT INTO td_auth.exercise_revisions(group_id,exercise_id,revision,terms,archived,actor_id)
            VALUES (%s,%s,%s,%s,%s,%s)""",(group_id,eid,current+1,Jsonb(terms),archived,account["id"]))
        return reply(catalogue(c,group_id))
