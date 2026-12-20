"""Group-scoped non-medical card, trainer-owned edits and private client history."""
from datetime import datetime, timezone
import re
import math
from psycopg.types.json import Jsonb
from backend.accounts import account_of,fail,reply,rate,text_of
from backend.accounts_db import db
from backend.session_pages import session_boundary,session_cursor
from backend.requests import lock_group,format_for

GOALS=("","strength","fitness","endurance","mobility","other")
EXPERIENCE=("","beginner","some","regular")

def card_profile(c,gid,aid):
    row=c.execute("""SELECT revision,profile FROM td_auth.client_card_revisions
        WHERE group_id=%s AND account_id=%s ORDER BY revision DESC LIMIT 1""",(gid,aid)).fetchone()
    defaults={"fullName":"","age":None,"heightCm":None,"monthlyGoal":"","preferredStart":"","preferredEnd":"","initialWeightKg":None,"clientSubmitted":False}
    return {**defaults,"revision":row["revision"],**row["profile"]} if row else {**defaults,"revision":0,"goal":"","experience":"","preferredDays":[]}

def card_view(c,gid,aid):
    name=c.execute("SELECT display_name FROM td_auth.accounts WHERE id=%s",(aid,)).fetchone()["display_name"]
    page=training_page(c,gid,aid)
    return {"name":name,"trainingType":format_for(c,gid,aid),"profile":{**card_profile(c,gid,aid),"fullName":name},
        "history":page["items"],"hasOlderHistory":bool(page["next"]),"trainingBefore":page["next"]}


def training_page(c,gid,aid,before=None):
    rows=c.execute("""WITH latest AS (
        SELECT DISTINCT ON (week) week,payload FROM td_auth.schedule_publications
        WHERE group_id=%s ORDER BY week,revision DESC
        ), slots AS (
        SELECT l.week,l.payload->>'timezone' AS zone,s, false AS cancelled
        FROM latest l CROSS JOIN LATERAL jsonb_array_elements(l.payload->'sessions') s
        WHERE l.payload->>'state'='published'
        UNION ALL
        SELECT l.week,l.payload->>'timezone' AS zone,s,true AS cancelled
        FROM latest l CROSS JOIN LATERAL jsonb_array_elements(COALESCE(l.payload->'cancelledSessions','[]'::jsonb)) s
        WHERE l.payload->>'state'='published'
        )
        , selected AS (
        SELECT week,zone,s,cancelled FROM slots
        WHERE s->>'trainingType' IN ('regular','personal') AND s->'members' @> %s
        AND (cancelled OR (s->>'b')::bigint<=%s)
        AND ((s->>'a')::bigint,(s->>'id')::uuid)<(%s,%s)
        ORDER BY (s->>'a')::bigint DESC,(s->>'id')::uuid DESC LIMIT 101
        )
        SELECT x.week,x.zone,x.s,x.cancelled,a.status,COALESCE(ch.units,0) AS units,ch.units=0 AS returned
        FROM selected x
        LEFT JOIN LATERAL (
          SELECT statuses->>%s AS status FROM td_auth.attendance_revisions
          WHERE group_id=%s AND week=x.week AND session_id=(x.s->>'id')::uuid ORDER BY revision DESC LIMIT 1
        ) a ON true
        LEFT JOIN LATERAL (
          SELECT SUM(delta) AS units FROM td_auth.attendance_charge_events
          WHERE group_id=%s AND week=x.week AND session_id=(x.s->>'id')::uuid AND account_id=%s
        ) ch ON true
        ORDER BY (x.s->>'a')::bigint DESC,(x.s->>'id')::uuid DESC""",
        (gid,Jsonb([{"id":str(aid)}]),int(datetime.now(timezone.utc).timestamp()//60),*session_boundary(before),str(aid),gid,gid,aid)).fetchall()
    history=[]
    for r in rows[:100]:
        s=r["s"]
        history.append({"date":s["date"],"start":s["start"],"end":s["end"],"timezone":r["zone"],
            "trainingType":s["trainingType"],"cancelled":r["cancelled"],
            "attendanceStatus":r["status"] or "unmarked","charged":r["units"]==1,"returned":bool(r["returned"])})
    return {"items":history,"next":session_cursor(rows)}

def save_profile(group_id,request,data):
    from backend.payments import parse_id,client_access,receipt_view
    initial=data.get("action")=="card_initial"
    aid=None if initial else parse_id(data.get("clientId"))
    revision=data.get("revision")
    goal=data.get("goal");experience=data.get("experience");days=data.get("preferredDays")
    legacy={"action","clientId","revision","goal","experience","preferredDays"}
    if initial:legacy.remove("clientId")
    extended={"fullName","age","heightCm"}
    preferences={"monthlyGoal","preferredStart","preferredEnd"}
    latest=legacy|extended|preferences|{"initialWeightKg"}
    if (initial and set(data)!=latest) or (not initial and set(data) not in (legacy,legacy|extended,legacy|extended|preferences,latest)):
        fail(400,"Неизвестные поля карточки.")
    if type(revision) is not int or revision<0 or goal not in GOALS or experience not in EXPERIENCE or not isinstance(days,list) or len(days)>7 or any(type(d) is not int or not 1<=d<=7 for d in days) or len(set(days))!=len(days):
        fail(400,"Проверь данные карточки.")
    extra=None
    if extended.issubset(data):
        full_name=data["fullName"];age=data["age"];height=data["heightCm"]
        if not isinstance(full_name,str):
            fail(400,"Проверь ФИО.")
        full_name=text_of(full_name,120,"ФИО — до 120 символов.") if full_name else ""
        if age is not None and (type(age) is not int or not 1<=age<=120):
            fail(400,"Возраст — целое число от 1 до 120 лет.")
        if height is not None and (type(height) is not int or not 30<=height<=250):
            fail(400,"Рост — целое число от 30 до 250 см.")
        extra={"fullName":full_name,"age":age,"heightCm":height}
    preferred=None
    if preferences.issubset(data):
        monthly=data["monthlyGoal"];start=data["preferredStart"];end=data["preferredEnd"]
        if not isinstance(monthly,str):
            fail(400,"Цель на месяц — до 240 символов.")
        monthly=text_of(monthly,240,"Цель на месяц — до 240 символов.") if monthly.strip() else ""
        def clock(value):
            return isinstance(value,str) and re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]",value)
        if not (start==end=="" or (clock(start) and clock(end) and start<end)):
            fail(400,"Укажи оба времени ЧЧ:ММ, начало раньше конца, или оставь оба пустыми.")
        preferred={"monthlyGoal":monthly,"preferredStart":start,"preferredEnd":end}
    weight=data.get("initialWeightKg")
    if weight is not None and (type(weight) not in (int,float) or not 1<=weight<=500 or not math.isfinite(weight)):
        fail(400,"Проверь вес в килограммах.")
    profile={"goal":goal,"experience":experience,"preferredDays":sorted(days)}
    with db() as c:
        account=account_of(c,request);group=lock_group(c,group_id,account,not initial)
        if initial:
            if group["role"]!="client":fail(404,"Клиент недоступен.")
            aid=account["id"]
        client_access(c,group_id,aid);rate(("card:"+str(account["id"]),60))
        old=card_profile(c,group_id,aid);current=old.pop("revision")
        # Previous app versions do not send the extended fields. Preserve them.
        profile.update(extra if extra is not None else {key:old[key] for key in extended})
        # Legacy apps may submit fullName. A card cannot rename an account.
        profile.pop("fullName",None)
        old.pop("fullName",None)
        profile.update(preferred if preferred is not None else {key:old[key] for key in preferences})
        profile["initialWeightKg"]=weight if "initialWeightKg" in data else old["initialWeightKg"]
        profile["clientSubmitted"]=initial or old["clientSubmitted"]
        if old==profile and revision in (current,current-1):return reply(receipt_view(c,group_id,aid,not initial))
        if initial and old["clientSubmitted"]:fail(409,"Анкета уже заполнена. Обратись к тренеру.")
        if current!=revision:fail(409,"Карточка изменилась. Обнови данные.")
        c.execute("""INSERT INTO td_auth.client_card_revisions(group_id,account_id,revision,profile,actor_id)
            VALUES (%s,%s,%s,%s,%s)""",(group_id,aid,current+1,Jsonb(profile),account["id"]))
        return reply(receipt_view(c,group_id,aid,not initial))

