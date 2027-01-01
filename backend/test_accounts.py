"""Integration tests against the disposable PostgreSQL instance in CI."""
import asyncio
from http.cookies import SimpleCookie
import json
import os
import unittest
from unittest.mock import patch
from uuid import uuid4

from backend.app import app
from backend.test_entitlements import PeriodTests  # Included in the accounts CI suite.
from backend import accounts
from backend.accounts_db import db, initialize

PASSWORD = "synthetic-only-password"
CODE = "0123456789abcdef"


def request(method, path, body=None, cookie=None, origin="https://trenday.ru", raw=None, bearer=None):
    route, _, query = path.partition("?")
    async def perform():
        messages = []
        sent = False
        payload = raw if raw is not None else (json.dumps(body).encode() if body is not None else b"")
        headers = [(b"host", b"trenday.ru"), (b"content-type", b"application/json")]
        if origin is not None:
            headers.append((b"origin", origin.encode()))
        if bearer is not None:
            headers.append((b"authorization", ("Bearer " + bearer).encode()))
        if cookie:
            headers.append((b"cookie", (accounts.COOKIE + "=" + cookie).encode()))
        async def receive():
            nonlocal sent
            if not sent:
                sent = True
                return {"type":"http.request","body":payload,"more_body":False}
            return {"type":"http.disconnect"}
        async def send(message):
            messages.append(message)
        await app({"type":"http","asgi":{"version":"3.0","spec_version":"2.4"},
                   "http_version":"1.1","method":method,"scheme":"https","path":route,
                   "raw_path":route.encode(),"root_path":"","query_string":query.encode(),"headers":headers,
                   "client":("127.0.0.1",12345),"server":("trenday.ru",443)},receive,send)
        start = next(m for m in messages if m["type"]=="http.response.start")
        result = b"".join(m.get("body",b"") for m in messages if m["type"]=="http.response.body")
        return start["status"], dict(start["headers"]), json.loads(result)
    return asyncio.run(perform())


@unittest.skipUnless(os.environ.get("TRENDAY_ACCOUNT_TESTS") == "1"
                     and "host=127.0.0.1" in os.environ.get("TRENDAY_DATABASE_DSN",""),
                     "Requires explicitly enabled disposable CI database")
class AccountTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        initialize()
        initialize()

    def setUp(self):
        # The class is gated to an explicitly enabled disposable CI database.
        # Keep independent scenarios from sharing the production global rate
        # buckets; actual rate checks within each scenario remain enabled.
        with db() as c:
            c.execute("DELETE FROM td_auth.rate_limits WHERE bucket IN (%s,%s)",
                      ("register:global","login:global"))

    def call(self, method, path, body=None, cookie=None, expected=200, **kw):
        status, headers, result = request(method, "/api/accounts"+path, body, cookie, **kw)
        self.assertEqual(status, expected, result)
        self.assertEqual(headers.get(b"cache-control"), b"no-store")
        return headers, result

    def registration(self, kind, invite=None):
        data = {"kind":kind,"name":"Synthetic "+kind,
                "email":uuid4().hex+"@example.test","password":PASSWORD,"testCode":CODE}
        if invite:
            data["invite"] = invite
        return data

    def cookie(self, headers):
        raw = headers[b"set-cookie"].decode()
        self.assertIn("HttpOnly",raw)
        self.assertIn("Secure",raw)
        self.assertIn("SameSite=strict",raw)
        self.assertIn("Path=/",raw)
        jar = SimpleCookie()
        jar.load(raw)
        return jar[accounts.COOKIE].value

    def register(self, data):
        with patch.object(accounts,"valid_code",side_effect=lambda x: x==CODE):
            headers, result = self.call("POST","/register",data)
        return self.cookie(headers),result["account"]

    def test_personal_payments_separate_from_regular_units(self):
        from datetime import datetime, timezone, timedelta
        from psycopg.types.json import Jsonb
        credentials=self.registration("trainer")
        trainer,ta=self.register(credentials)
        _,created=self.call("POST","/groups",{"name":"Synthetic personal receipts"},trainer,201)
        gid=created["group"]["id"];base="/groups/"+gid
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        other,oa=self.register(self.registration("client",inv["token"]))
        self.call("POST",base+"/tariff",{"revision":0,"mode":"per_session","currency":"RUB","priceMinor":100000,"sessionCount":1,"personalPriceMinor":250000},trainer)
        at=datetime.now(timezone.utc)-timedelta(hours=3)
        week=at.date()-timedelta(days=at.weekday());minute=int(at.timestamp()//60)
        sid,regular,foreign,cancelled,future=[str(uuid4()) for _ in range(5)]
        def slot(id,aid,kind="personal",start=minute):
            return {"id":id,"a":start,"b":start+60,"date":at.date().isoformat(),
                    "start":at.strftime("%H:%M"),"end":(at+timedelta(hours=1)).strftime("%H:%M"),
                    "trainingType":kind,"members":[{"id":aid,"name":"Synthetic Client"}]}
        pub={"state":"published","timezone":"UTC","publishedAt":at.isoformat(),
             "sessions":[slot(sid,ca["id"]),slot(regular,ca["id"],"regular"),slot(foreign,oa["id"]),slot(future,ca["id"],start=minute+600)],
             "cancelledSessions":[slot(cancelled,ca["id"])]}
        with db() as c:
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at) VALUES (%s,%s,%s,now())",(gid,week,Jsonb({})))
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,1,%s)",(gid,week,Jsonb({"sessions":[]})))
            c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,1,1,%s)",(gid,week,Jsonb(pub)))
        path=base+"/payments"
        _,initial=self.call("GET",path+"?clientId="+ca["id"],cookie=trainer)
        self.assertEqual([s["sessionId"] for s in initial["personal"]["sessions"]],[sid])
        body={"action":"personal_receipt","clientId":ca["id"],"operationId":str(uuid4()),"revision":0,"tariffRevision":1,
              "sessionId":sid,"week":week.isoformat(),"publicationRevision":1,"paidOn":initial["today"],"amountMinor":250000}
        self.call("POST",path,body,client,404)
        self.call("POST",path,{**body,"amountMinor":500000},trainer,400)
        for invalid in (regular,foreign,cancelled,future):
            self.call("POST",path,{**body,"sessionId":invalid},trainer,409)
        _,one=self.call("POST",path,body,trainer)
        self.assertEqual((one["paidMinor"],one["purchasedUnits"],one["personal"]["paidMinor"]),(0,0,250000))
        self.assertTrue(one["personal"]["sessions"][0]["paid"])
        diary=base+"/calendar?attendance=true&week="+week.isoformat()
        _,trainer_day=self.call("GET",diary,cookie=trainer)
        self.assertEqual(trainer_day["attendance"][sid]["personalPaid"],{ca["id"]:True})
        self.assertNotIn("personalPaid",trainer_day["attendance"][regular])
        self.assertNotIn(future,trainer_day["attendance"])
        _,member_day=self.call("GET",diary,cookie=client)
        self.assertNotIn("personalPaid",json.dumps(member_day))
        self.assertEqual({s["id"]:s["paidMinor"] for d in member_day["days"] for s in d["sessions"] if "paidMinor" in s},{sid:250000})
        month_path=base+"/calendar/month?month="
        _,calendar=self.call("GET",month_path+initial["today"][:7],cookie=trainer)
        self.assertEqual(calendar["days"][initial["today"]][-1]["amountMinor"],250000)
        _,mine_month=self.call("GET",month_path+at.strftime("%Y-%m"),cookie=client)
        self.assertEqual(len(mine_month["days"][at.date().isoformat()]),3)
        self.assertNotIn("amountMinor",json.dumps(mine_month))
        self.assertNotIn("Synthetic Client",json.dumps(mine_month))
        journal_path=month_path+at.strftime("%Y-%m")+"&journal=true"
        _,own=self.call("GET",journal_path,cookie=client)
        self.assertEqual(own,mine_month)
        _,detail=self.call("GET",journal_path,cookie=trainer)
        day=detail["days"][at.date().isoformat()]
        self.assertEqual(sum(e.get("state")=="scheduled" for e in day),1)
        self.assertEqual(sum(e.get("state")=="cancelled" for e in day),1)
        linked=[p for e in day for p in e.get("people",[]) if p.get("paid")]
        self.assertEqual(len(linked),1)
        self.assertEqual((linked[0]["paidMinor"],linked[0]["paidOn"]),(250000,initial["today"]))
        self.assertNotIn(sid,json.dumps(detail))
        _,income=self.call("GET",month_path+initial["today"][:7]+"&journal=true",cookie=trainer)
        self.assertEqual(sum(e.get("amountMinor",0) for e in income["days"][initial["today"]]),250000)
        _,repeat=self.call("POST",path,body,trainer);self.assertEqual(one,repeat)
        self.call("POST",path,{**body,"operationId":str(uuid4()),"revision":1},trainer,409)
        _,mine=self.call("GET",path,cookie=client);self.assertEqual(mine["personal"]["paidMinor"],250000)
        _,theirs=self.call("GET",path,cookie=other);self.assertNotIn(sid,json.dumps(theirs))
        reverse={**body,"action":"personal_reverse","operationId":str(uuid4()),"revision":1}
        _,two=self.call("POST",path,reverse,trainer)
        self.assertEqual(two["personal"]["paidMinor"],0);self.assertFalse(two["personal"]["sessions"][0]["paid"])
        _,trainer_day=self.call("GET",diary,cookie=trainer)
        self.assertEqual(trainer_day["attendance"][sid]["personalPaid"],{ca["id"]:False})
        _,after_reversal=self.call("GET",journal_path,cookie=trainer)
        self.assertNotIn("paidMinor",json.dumps(after_reversal))
        _,income=self.call("GET",month_path+initial["today"][:7]+"&journal=true",cookie=trainer)
        self.assertNotIn("amountMinor",json.dumps(income))
        self.assertEqual(two["purchasedUnits"],0)
        self.call("POST",path,{**reverse,"operationId":str(uuid4()),"revision":2},trainer,409)

        # A previous published week with tied starts across the page boundary.
        prior=week-timedelta(days=7)
        start=datetime.combine(prior,datetime.min.time(),tzinfo=timezone.utc)
        older=[]
        for i in range(102):
            t=start+timedelta(hours=i if i<98 else 98)
            older.append({**slot(str(uuid4()),ca["id"],start=int(t.timestamp()//60)),
                "date":t.date().isoformat(),"start":t.strftime("%H:%M"),
                "end":(t+timedelta(hours=1)).strftime("%H:%M")})
        # Move the tie to the oldest end, where both page breaks occur.
        for item in older[:5]:
            item.update(a=older[0]["a"],b=older[0]["b"],start="00:00",end="01:00")
        old_pub={**pub,"sessions":older,"cancelledSessions":[]}
        with db() as c:
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at) VALUES (%s,%s,%s,now())",(gid,prior,Jsonb({})))
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,1,%s)",(gid,prior,Jsonb({"sessions":[]})))
            c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,1,1,%s)",(gid,prior,Jsonb(old_pub)))
        _,first=self.call("GET",path,cookie=client)
        status,_,login=request("POST","/api/native/v1/login",{"email":credentials["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        for kind,section,key,n in [("training","card","history",5),("completed","personal","sessions",3)]:
            self.assertEqual(len(first[section][key]),100)
            url=path+"?history="+kind+"&before="+first[section][kind+"Before"]
            _,page=self.call("GET",url,cookie=client)
            self.assertEqual(len(page["items"]),n)
            self.assertIsNone(page["next"])
            _,same=self.call("GET",url+"&clientId="+ca["id"],cookie=trainer)
            self.assertEqual(same,page)
            status,_,native=request("GET","/api/native/v1"+url+"&clientId="+ca["id"],bearer=login["accessToken"],origin=None)
            self.assertEqual(status,200)
            self.assertEqual(native,page)
            self.call("GET",url+"&clientId="+ca["id"],cookie=other,expected=404)
            self.assertEqual(self.call("GET",url,cookie=other)[1]["items"],[])
            self.call("GET",path+"?history="+kind+"&before=bad",cookie=client,expected=400)
            self.assertNotIn("members",json.dumps(page))
        ids=[r["sessionId"] for r in first["personal"]["sessions"]+page["items"]]
        self.assertEqual(ids,[sid]+[s["id"] for s in sorted(older,key=lambda s:(s["a"],s["id"]),reverse=True)])
        old={**body,"operationId":str(uuid4()),"sessionId":ids[-1],"revision":2,"week":prior.isoformat()}
        self.call("POST",path,{**old,"publicationRevision":2},trainer,409)
        self.call("POST",path,old,trainer)
        _,paid=self.call("GET",url,cookie=client)
        self.assertTrue(paid["items"][-1]["paid"])
        self.assertEqual(paid["items"][-1]["amountMinor"],250000)

    def test_older_payment_pages(self):
        from psycopg.types.json import Jsonb
        credentials=self.registration("trainer")
        trainer,ta=self.register(credentials)
        _,result=self.call("POST","/groups",{"name":"Synthetic history"},trainer,201)
        gid=result["group"]["id"]
        base="/groups/"+gid
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",invite["token"]))
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        other,_=self.register(self.registration("client",invite["token"]))
        aid=ca["id"];actor=ta["id"];sid=str(uuid4())
        path=base+"/payments"
        payload=Jsonb({"amountMinor":1000,"units":1,"periodStart":None,"periodEnd":None,"paidOn":"2026-01-05"})
        with db() as c:
            c.execute("""INSERT INTO td_auth.payment_events
                (group_id,account_id,revision,operation_id,receipt_id,kind,payload,request_body,actor_id)
                SELECT %s,%s,i,gen_random_uuid(),gen_random_uuid(),'receipt',%s,'{}',%s
                FROM generate_series(1,202) i""",(gid,aid,payload,actor))
            c.execute("""INSERT INTO td_auth.personal_payment_events
                (group_id,account_id,revision,operation_id,session_id,kind,payload,request_body,actor_id)
                SELECT %s,%s,i,gen_random_uuid(),gen_random_uuid(),'receipt',%s,'{}',%s
                FROM generate_series(1,202) i""",(gid,aid,Jsonb({"amountMinor":1000}),actor))
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot) VALUES (%s,'2026-01-05','{}')",(gid,))
            c.execute("""INSERT INTO td_auth.attendance_revisions
                (group_id,week,session_id,revision,statuses,actor_id)
                SELECT %s,'2026-01-05',%s,i,%s,%s FROM generate_series(1,202) i""",
                (gid,sid,Jsonb({aid:"present"}),actor))
            # Every entry has the same timestamp, so the revision is essential.
            c.execute("""INSERT INTO td_auth.attendance_charge_events
                (group_id,week,session_id,attendance_revision,account_id,delta,actor_id)
                SELECT %s,'2026-01-05',%s,i,%s,CASE WHEN mod(i,2)=1 THEN 1 ELSE -1 END,%s
                FROM generate_series(1,202) i""",(gid,sid,aid,actor))
        _,first=self.call("GET",path,cookie=client)
        self.assertEqual(first["remainingUnits"],202)
        with db() as c:
            c.execute("""INSERT INTO td_auth.payment_events
                (group_id,account_id,revision,operation_id,receipt_id,kind,payload,request_body,actor_id)
                VALUES (%s,%s,203,gen_random_uuid(),gen_random_uuid(),'receipt',%s,'{}',%s)""",(gid,aid,payload,actor))
        status,_,login=request("POST","/api/native/v1/login",{"email":credentials["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        for kind,source,items,key in [("charges",first,"chargeEvents","attendanceRevision"),
                ("payments",first,"events","revision"),("personal",first["personal"],"events","revision")]:
            cursor=source[kind+"Before"]
            records=list(source[items])
            self.assertEqual(len(records),100)
            for size in (100,2):
                url=path+"?history="+kind+"&before="+cursor
                _,page=self.call("GET",url,cookie=client)
                self.assertEqual(len(page["items"]),size)
                self.assertEqual(set(page),{"items","next"})
                self.call("GET",url+"&clientId="+aid,cookie=other,expected=404)
                status,_,native=request("GET","/api/native/v1"+url+"&clientId="+aid,
                                        bearer=login["accessToken"],origin=None)
                self.assertEqual(status,200)
                self.assertEqual(native,page)
                records.extend(page["items"])
                cursor=page["next"]
            self.assertIsNone(cursor)
            self.assertEqual([r[key] for r in records],list(range(202,0,-1)))
        self.call("GET",path+"?history=charges&before="+first["chargesBefore"],cookie=other,expected=400)
        for query in ("payments&before=0","charges&before=bad","personal&before=-1","unknown&before=2","payments"):
            self.call("GET",path+"?history="+query,cookie=client,expected=400)

    def test_payment_receipts_and_reversal(self):
        trainer_data=self.registration("trainer")
        trainer,_=self.register(trainer_data)
        other,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic payments"},trainer,201)
        group="/groups/"+created["group"]["id"]
        clients=[]
        for _ in range(2):
            _,invite=self.call("POST",group+"/invitations",{},trainer,201)
            clients.append(self.register(self.registration("client",invite["token"])))
        client,ca=clients[0]
        second,cb=clients[1]
        path=group+"/payments"
        self.call("GET",path+"?clientId="+ca["id"],cookie=other,expected=404)
        self.call("GET",path+"?clientId="+cb["id"],cookie=client,expected=404)
        _,initial=self.call("GET",path+"?clientId="+ca["id"],cookie=trainer)
        tariff={"revision":0,"mode":"per_session","currency":"RUB","priceMinor":100000,"sessionCount":1,"personalPriceMinor":250000}
        self.call("POST",group+"/tariff",tariff,trainer)
        body={"action":"receipt","clientId":ca["id"],"operationId":str(uuid4()),"revision":0,"tariffRevision":1,
              "amountMinor":1000000,"units":10,"paidOn":initial["today"],"periodStart":None,"periodEnd":None}
        self.call("POST",path,body,client,404)
        self.call("POST",path,body,other,404)
        self.call("POST",path,{**body,"amountMinor":1000001},trainer,400)
        _,one=self.call("POST",path,body,trainer)
        self.assertEqual((one["paidMinor"],one["purchasedUnits"]),(1000000,10))
        _,again=self.call("POST",path,body,trainer)
        self.assertEqual(one,again)
        self.call("POST",path,{**body,"operationId":str(uuid4())},trainer,409)
        self.call("POST",path,{**body,"units":1},trainer,409)
        _,mine=self.call("GET",path,cookie=client)
        self.assertEqual(mine["purchasedUnits"],10)
        self.assertIsNone(mine["tariff"])
        _,empty=self.call("GET",path,cookie=second)
        self.assertEqual(empty["purchasedUnits"],0)
        self.call("POST",group+"/tariff",{**tariff,"revision":1,"mode":"monthly","priceMinor":1200000,"sessionCount":12},trainer)
        status,_,login=request("POST","/api/native/v1/login",{"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200,login)
        token=login["accessToken"]
        monthly={**body,"operationId":str(uuid4()),"revision":1,"tariffRevision":2,
                 "amountMinor":1200000,"units":12,"periodStart":initial["today"],"periodEnd":initial["today"]}
        status,_,two=request("POST","/api/native/v1"+path,monthly,bearer=token,origin=None)
        self.assertEqual(status,200,two)
        self.assertEqual(two["purchasedUnits"],22)
        self.assertEqual(two["events"][1]["tariff"]["priceMinor"],100000)
        reverse={"action":"reverse","clientId":ca["id"],"operationId":str(uuid4()),"revision":2,"receiptId":body["operationId"]}
        _,three=self.call("POST",path,reverse,trainer)
        self.assertEqual((three["paidMinor"],three["purchasedUnits"]),(1200000,12))
        month_path=group+"/calendar/month?month="+initial["today"][:7]
        self.call("GET",month_path,cookie=other,expected=404)
        _,private=self.call("GET",month_path,cookie=second)
        self.assertEqual(private,{"days":{}})
        _,totals=self.call("GET",month_path,cookie=trainer)
        self.assertEqual(totals["days"][initial["today"]][0]["amountMinor"],1200000)
        _,detail=self.call("GET",month_path+"&journal=true",cookie=trainer)
        payment=detail["days"][initial["today"]][0]
        self.assertEqual((payment["category"],payment["amountMinor"],payment["units"]),("regular",1200000,12))
        self.call("GET",month_path+"&journal=true",cookie=other,expected=404)
        self.assertEqual(self.call("GET",month_path+"&journal=true",cookie=second)[1],private)
        self.assertEqual(three["events"][0]["kind"],"reverse")
        self.call("POST",path,{**reverse,"operationId":str(uuid4()),"revision":3},trainer,409)
        _,repeat=self.call("POST",path,reverse,trainer)
        self.assertEqual(three,repeat)

    def test_versioned_tariff_web_native_and_isolation(self):
        trainer_data=self.registration("trainer")
        trainer,_=self.register(trainer_data)
        other,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic tariff group"},trainer,201)
        gid=created["group"]["id"]
        group="/groups/"+gid
        _,invite=self.call("POST",group+"/invitations",{},trainer,201)
        client,_=self.register(self.registration("client",invite["token"]))
        _,detail=self.call("GET",group,cookie=trainer)
        self.assertIsNone(detail["tariff"])
        body={"revision":0,"mode":"per_session","currency":"RUB","priceMinor":100000,
              "sessionCount":1,"personalPriceMinor":250000}
        self.call("POST",group+"/tariff",body,client,404)
        self.call("POST",group+"/tariff",body,other,404)
        self.call("POST",group+"/tariff",body,trainer,403,origin="https://evil.example")
        for patch_body in ({"priceMinor":True},{"priceMinor":1000.5},{"priceMinor":0},
                           {"sessionCount":2},{"currency":"USD"},{"personalPriceMinor":-1}):
            self.call("POST",group+"/tariff",{**body,**patch_body},trainer,400)
        _,one=self.call("POST",group+"/tariff",body,trainer)
        self.assertEqual(one["tariff"]["revision"],1)
        _,same=self.call("POST",group+"/tariff",body,trainer)
        self.assertEqual(one,same)
        status,_,login=request("POST","/api/native/v1/login",
            {"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200,login)
        token=login["accessToken"]
        monthly={**body,"revision":1,"mode":"monthly","priceMinor":1200000,"sessionCount":12}
        status,_,two=request("POST","/api/native/v1"+group+"/tariff",monthly,bearer=token,origin=None)
        self.assertEqual(status,200,two)
        self.assertEqual(two["tariff"]["revision"],2)
        self.assertEqual(two["tariff"]["personalPriceMinor"],250000)
        self.call("POST",group+"/tariff",body,trainer,409)
        _,detail=self.call("GET",group,cookie=trainer)
        self.assertEqual(detail["tariff"],two["tariff"])
        _,visible=self.call("GET",group,cookie=client)
        self.assertNotIn("tariff",visible)
        with db() as c:
            rows=c.execute("SELECT revision,terms FROM td_auth.tariff_revisions WHERE group_id=%s ORDER BY revision",(gid,)).fetchall()
            self.assertEqual(len(rows),2)
            self.assertEqual(rows[0]["terms"]["priceMinor"],100000)
            self.assertEqual(rows[1]["terms"]["sessionCount"],12)

    def test_end_to_end_and_group_isolation(self):
        trainer_data = self.registration("trainer")
        trainer, a = self.register(trainer_data)
        other, _ = self.register(self.registration("trainer"))
        self.assertTrue(a["canCreateGroup"])
        _, group = self.call("POST","/groups",{"name":"Synthetic group"},trainer,201)
        gid = group["group"]["id"]
        _, own = self.call("GET","/me",cookie=trainer)
        self.assertEqual(own["groups"],[group["group"]])
        self.call("GET","/groups/"+gid,cookie=other,expected=404)
        self.call("POST","/groups/"+gid+"/invitations",{},other,404)
        _, invite = self.call("POST","/groups/"+gid+"/invitations",{},trainer,201)
        client_data = self.registration("client",invite["token"])
        client, ca = self.register(client_data)
        self.assertFalse(ca["canCreateGroup"])
        _, client_group = self.call("GET","/groups/"+gid,cookie=client)
        self.assertEqual(client_group["group"]["role"],"client")
        self.assertNotIn("members",client_group)
        self.assertNotIn("invitations",client_group)
        self.call("POST","/groups",{"name":"Forbidden","role":"trainer"},client,403)
        self.call("POST","/groups/"+gid+"/invitations",{},client,404)
        _, detail = self.call("GET","/groups/"+gid,cookie=trainer)
        self.assertEqual(len(detail["members"]),2)
        self.assertEqual(detail["invitations"],[])
        with patch.object(accounts,"valid_code",return_value=True):
            self.call("POST","/register",self.registration("client",invite["token"]),expected=400)
        _, revoked = self.call("POST","/groups/"+gid+"/invitations",{},trainer,201)
        self.call("POST","/groups/"+gid+"/invitations/"+revoked["id"]+"/revoke",{},other,404)
        self.call("POST","/groups/"+gid+"/invitations/"+revoked["id"]+"/revoke",{},trainer)
        self.call("POST","/join",{"invite":revoked["token"]},other,400)
        _, other_group = self.call("POST","/groups",{"name":"Another group"},other,201)
        other_id = other_group["group"]["id"]
        _, other_invite = self.call("POST","/groups/"+other_id+"/invitations",{},other,201)
        self.call("POST","/join",{"invite":other_invite["token"]},client)
        _, mine = self.call("GET","/me",cookie=client)
        self.assertEqual({g["id"] for g in mine["groups"]},{gid,other_id})
        self.call("GET","/groups/"+other_id,cookie=trainer,expected=404)
        self.call("POST","/login",{"email":trainer_data["email"],"password":"incorrect-password"},expected=401)
        headers, _ = self.call("POST","/login",{"email":trainer_data["email"],"password":PASSWORD},trainer)
        replacement = self.cookie(headers)
        self.assertNotEqual(replacement,trainer)
        self.call("GET","/me",cookie=trainer,expected=401)
        self.call("GET","/me",cookie=replacement)
        with db() as c:
            row = c.execute("SELECT password_hash FROM td_auth.accounts WHERE email=%s",(trainer_data["email"],)).fetchone()
            self.assertNotIn(PASSWORD,row["password_hash"])
            self.assertEqual(len(row["password_hash"].split(":")),2)
            session = c.execute("SELECT token_hash FROM td_auth.sessions WHERE token_hash=%s",(accounts.digest(replacement),)).fetchone()
            self.assertIsNotNone(session)
            self.assertNotEqual(session["token_hash"],replacement)
            token = c.execute("SELECT token_hash FROM td_auth.invitations WHERE id=%s",(invite["id"],)).fetchone()
            self.assertEqual(token["token_hash"],accounts.digest(invite["token"]))
        self.call("POST","/logout",{},replacement)
        self.call("GET","/me",cookie=replacement,expected=401)

    def test_group_settings_and_membership_lifecycle(self):
        credentials=self.registration("trainer")
        trainer, a = self.register(credentials)
        outsider, _ = self.register(self.registration("trainer"))
        _, group = self.call("POST","/groups",{"name":"Settings test"},trainer,201)
        gid = group["group"]["id"]
        base = "/groups/"+gid
        _, invite = self.call("POST",base+"/invitations",{},trainer,201)
        client, ca = self.register(self.registration("client",invite["token"]))
        member = base+"/members/"+ca["id"]+"/status"
        self.call("POST",base+"/rename",{"name":"Renamed"},trainer)
        self.call("POST",base+"/rename",{"name":"Forbidden"},client,404)
        self.call("POST",base+"/rename",{"name":"Forbidden"},outsider,404)
        _, detail = self.call("GET",base,cookie=client)
        self.assertEqual(detail["group"]["name"],"Renamed")
        self.assertNotIn("profile",detail)
        import base64,io
        from PIL import Image,PngImagePlugin
        image=Image.new("RGBA",(400,200),(210,20,30,0))
        image.putpixel((200,100),(210,20,30,255))
        metadata=PngImagePlugin.PngInfo();metadata.add_text("secret","Synthetic metadata")
        out=io.BytesIO();image.save(out,format="PNG",pnginfo=metadata)
        payload={"revision":0,"gym":"  Synthetic gym  ","address":"Synthetic address","logo":base64.b64encode(out.getvalue()).decode()}
        profile_path=base+"/group-profile"
        self.call("POST",profile_path,payload,client,404)
        self.call("POST",profile_path,payload,outsider,404)
        self.call("POST",profile_path,{**payload,"logo":base64.b64encode(b"<svg/>").decode()},trainer,400)
        self.call("POST",profile_path,{**payload,"address":"x"*241},trainer,400)
        self.call("POST",profile_path,{**payload,"revision":True},trainer,400)
        self.call("POST",profile_path,payload,trainer,403,origin="https://invalid.test")
        _,saved_profile=self.call("POST",profile_path,payload,trainer)
        profile=saved_profile["profile"]
        self.assertEqual(profile["revision"],1)
        self.assertEqual(profile["gym"],"Synthetic gym")
        self.assertEqual(profile["address"],"Synthetic address")
        with Image.open(io.BytesIO(base64.b64decode(profile["logo"]))) as decoded:
            self.assertEqual(decoded.format,"PNG")
            self.assertEqual(decoded.size,(256,128))
            self.assertEqual(decoded.mode,"RGBA")
            self.assertEqual(decoded.getpixel((0,0))[3],0)
            self.assertNotIn("secret",decoded.info)
        _,detail=self.call("GET",base,cookie=client)
        self.assertEqual(detail["profile"],profile)
        self.assertNotIn("members",detail)
        self.call("GET",base,cookie=outsider,expected=404)
        self.call("POST",profile_path,payload,trainer,409)
        _,updated=self.call("POST",profile_path,{"revision":1,"gym":"Renamed gym","address":""},trainer)
        self.assertEqual(updated["profile"]["logo"],profile["logo"])
        self.assertEqual(updated["profile"]["address"],"")
        status,_,login=request("POST","/api/native/v1/login",{"email":credentials["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,headers,native=request("POST","/api/native/v1"+profile_path,{"revision":2,"gym":"Renamed gym","address":"","logo":None},origin=None,bearer=login["accessToken"])
        self.assertEqual(status,200,native)
        self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.assertEqual(native["profile"]["revision"],3)
        self.assertIsNone(native["profile"]["logo"])
        self.assertEqual(self.call("GET",base,cookie=client)[1]["profile"],native["profile"])
        _,me=self.call("GET","/me",cookie=client)
        self.assertNotIn("profile",me["groups"][0])

        work = {"timezone":"Asia/Vladivostok","duration":60,"step":30,
                "days":[{"enabled":True,"start":"08:00","end":"18:00",
                         "breaks":[{"start":"12:00","end":"13:00"}]}]+
                       [{"enabled":False} for _ in range(6)]}
        self.call("POST",base+"/work-settings",work,client,404)
        self.call("POST",base+"/work-settings",work,outsider,404)
        self.call("POST",base+"/work-settings",{**work,"timezone":"not/a/zone"},trainer,400)
        self.call("POST",base+"/work-settings",{**work,"duration":True},trainer,400)
        invalid_day = {"enabled":True,"start":"08:00","end":"18:00",
                       "breaks":[{"start":"12:00","end":"13:00"},{"start":"12:30","end":"14:00"}]}
        self.call("POST",base+"/work-settings",{**work,"days":[invalid_day]+work["days"][1:]},trainer,400)
        self.call("POST",base+"/work-settings",work,trainer)
        _, detail = self.call("GET",base,cookie=trainer)
        self.assertEqual(detail["workSettings"],work)
        _, detail = self.call("GET",base,cookie=client)
        self.assertNotIn("workSettings",detail)
        self.call("POST",member,{"action":"block"},outsider,404)
        self.call("POST",member,{"action":"block"},client,404)
        self.call("POST",base+"/members/"+a["id"]+"/status",{"action":"block"},trainer,403)
        self.call("POST",member,{"action":"block"},trainer)
        self.call("GET",base,cookie=client,expected=404)
        _, own = self.call("GET","/me",cookie=client)
        self.assertEqual(own["groups"],[])
        _, detail = self.call("GET",base,cookie=trainer)
        self.assertEqual(next(m for m in detail["members"] if m["id"]==ca["id"])["status"],"blocked")
        _, fresh = self.call("POST",base+"/invitations",{},trainer,201)
        self.call("POST","/join",{"invite":fresh["token"]},client,403)
        # Even the previous release cannot insert a blocked membership.
        import psycopg
        with self.assertRaises(psycopg.errors.CheckViolation):
            with db() as c:
                c.execute("INSERT INTO td_auth.memberships VALUES (%s,%s,'client')",(gid,ca["id"]))
        self.call("POST",member,{"action":"unblock"},trainer)
        self.call("GET",base,cookie=client)
        self.call("POST",member,{"action":"remove"},trainer)
        self.call("GET",base,cookie=client,expected=404)
        self.call("POST","/join",{"invite":fresh["token"]},client)
        self.call("GET",base,cookie=client)
        _, detail = self.call("GET",base,cookie=trainer)
        self.assertEqual(next(m for m in detail["members"] if m["id"]==ca["id"])["status"],"active")

    def test_calendar_availability_and_privacy(self):
        trainer, _ = self.register(self.registration("trainer"))
        outsider, _ = self.register(self.registration("trainer"))
        _, group = self.call("POST","/groups",{"name":"Calendar test"},trainer,201)
        base = "/groups/"+group["group"]["id"]
        _, inv = self.call("POST",base+"/invitations",{},trainer,201)
        client, _ = self.register(self.registration("client",inv["token"]))
        week = "?week=2026-12-14"
        _, empty = self.call("GET",base+"/calendar"+week,cookie=trainer)
        self.assertFalse(empty["configured"])
        work = {"timezone":"Asia/Chita","duration":60,"step":30,
                "days":[{"enabled":True,"start":"08:00","end":"18:00",
                         "breaks":[{"start":"12:00","end":"13:00"}]}]+
                       [{"enabled":False} for _ in range(6)]}
        self.call("POST",base+"/work-settings",work,trainer)
        _, cal = self.call("GET",base+"/calendar"+week,cookie=trainer)
        slots = [s["start"] for s in cal["days"][0]["slots"]]
        self.assertEqual(len(slots),16)
        self.assertIn("17:00",slots)
        self.assertNotIn("17:30",slots)
        self.assertNotIn("11:30",slots)
        self.assertNotIn("12:00",slots)
        self.assertNotIn("12:30",slots)
        self.assertFalse(cal["days"][1]["working"])
        self.assertEqual(cal["timezone"],"Asia/Chita")
        self.call("GET",base+"/calendar"+week,cookie=outsider,expected=404)
        self.call("GET",base+"/calendar?week=bad",cookie=trainer,expected=400)
        _, personal = self.call("GET",base+"/calendar"+week,cookie=client)
        self.assertEqual(personal["days"][0],{"date":"2026-12-14","sessions":[]})
        change = {"date":"2026-12-14","closed":False,"breaks":[{"start":"15:00","end":"16:00"}]}
        self.call("POST",base+"/calendar/exception",change,client,404)
        self.call("POST",base+"/calendar/exception",change,outsider,404)
        self.call("POST",base+"/calendar/exception",change,trainer)
        _, cal = self.call("GET",base+"/calendar"+week,cookie=trainer)
        self.assertNotIn("14:30",[s["start"] for s in cal["days"][0]["slots"]])
        self.assertEqual(len(cal["days"][0]["slots"]),13)
        self.call("POST",base+"/calendar/exception",{"date":"2026-12-14","closed":True},trainer)
        _, cal = self.call("GET",base+"/calendar"+week,cookie=trainer)
        self.assertFalse(cal["days"][0]["working"])
        self.call("POST",base+"/calendar/exception",{"date":"2026-12-14","reset":True},trainer)
        _, cal = self.call("GET",base+"/calendar"+week,cookie=trainer)
        self.assertEqual(len(cal["days"][0]["slots"]),16)

    def test_saved_weeks_paging_group_and_client_scope(self):
        from datetime import date,timedelta
        from psycopg.types.json import Jsonb
        credentials=self.registration("trainer")
        trainer,_=self.register(credentials)
        outsider,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic archive paging"},trainer,201)
        gid=created["group"]["id"]
        base="/groups/"+gid
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        creds=self.registration("client",invite["token"])
        client,ca=self.register(creds)
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        peer,cb=self.register(self.registration("client",invite["token"]))
        path=base+"/weeks?kind="
        self.assertEqual(self.call("GET",path+"requests",cookie=trainer)[1],{"items":[],"next":None})
        today=date.today()
        latest=today-timedelta(days=today.weekday())-timedelta(days=7)
        weeks=[latest-timedelta(weeks=i) for i in range(23)]
        # Synthetic archived request collections in the disposable integration DB.
        with db() as c:
            for i,week in enumerate(weeks):
                snapshot={"timezone":"UTC","duration":60,"step":30,
                          "days":[{"date":(week+timedelta(days=j)).isoformat(),"slots":[{"start":"08:00","end":"09:00"}]} for j in range(7)]}
                c.execute("""INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at)
                    VALUES (%s,%s,%s,now())""",(gid,week,Jsonb(snapshot)))
                aid=ca["id"] if i<21 else cb["id"]
                c.execute("""INSERT INTO td_auth.request_revisions(group_id,week,account_id,revision,training_type,no_training,selections)
                    VALUES (%s,%s,%s,1,'regular',true,%s)""",(gid,week,aid,Jsonb({})))
        def values(page):return [r["week"] for r in page["items"]]
        _,first=self.call("GET",path+"requests",cookie=trainer)
        self.assertEqual(values(first),[w.isoformat() for w in weeks[:20]])
        self.assertEqual(first["next"],weeks[19].isoformat())
        _,older=self.call("GET",path+"requests&before="+first["next"],cookie=trainer)
        self.assertEqual(values(older),[w.isoformat() for w in weeks[20:]])
        self.assertIsNone(older["next"])
        self.assertEqual(self.call("GET",path+"calendar",cookie=trainer)[1],first)
        _,own=self.call("GET",path+"requests",cookie=client)
        self.assertEqual(own,first)
        _,own_older=self.call("GET",path+"requests&before="+own["next"],cookie=client)
        self.assertEqual(values(own_older),[weeks[20].isoformat()])
        self.assertIsNone(own_older["next"])
        _,peer_page=self.call("GET",path+"requests",cookie=peer)
        self.assertEqual(values(peer_page),[w.isoformat() for w in weeks[21:]])
        self.assertEqual(self.call("GET",path+"calendar",cookie=client)[1],{"items":[],"next":None})
        self.call("GET",path+"calendar",cookie=outsider,expected=404)
        self.call("GET",path+"bogus",cookie=trainer,expected=400)
        self.call("GET",path+"requests&before="+(latest+timedelta(days=1)).isoformat(),cookie=trainer,expected=400)
        status,_,login=request("POST","/api/native/v1/login",{"email":creds["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,headers,native=request("GET","/api/native/v1"+path+"requests",origin=None,bearer=login["accessToken"])
        self.assertEqual((status,native),(200,own))
        self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("GET",path+"requests",cookie=client,expected=404)

    def test_request_history_paging_and_privacy(self):
        from datetime import date, timedelta
        credentials=self.registration("trainer")
        trainer,_=self.register(credentials)
        outsider,_=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic request history"},trainer,201)
        base="/groups/"+group["group"]["id"]
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        member_credentials=self.registration("client",invite["token"])
        client,ca=self.register(member_credentials)
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        peer,cb=self.register(self.registration("client",invite["token"]))
        today=date.today()
        week=(today-timedelta(days=today.weekday())+timedelta(days=14)).isoformat()
        work={"timezone":"UTC","duration":60,"step":30,
              "days":[{"enabled":True,"start":"08:00","end":"18:00","breaks":[]} for _ in range(7)]}
        self.call("POST",base+"/work-settings",work,trainer)
        path=base+"/requests/history?week="+week
        target="&clientId="+ca["id"]
        self.assertEqual(self.call("GET",path,cookie=client)[1],{"items":[],"next":None,"timezone":None})
        self.call("POST",base+"/requests/open",{"week":week},trainer,201)
        for rev in range(12):
            skip=bool(rev%2)
            payload={"week":week,"revision":rev,"noTraining":skip,"selections":{} if skip else {week:["08:00"]}}
            _,saved=self.call("POST",base+"/requests/submit",payload,client)
            self.assertEqual(saved["response"]["revision"],rev+1)
        _,page=self.call("GET",path,cookie=client)
        self.assertEqual(page["timezone"],"UTC")
        self.assertEqual([r["revision"] for r in page["items"]],list(range(12,2,-1)))
        self.assertEqual(page["next"],3)
        self.assertEqual(set(page["items"][0]),{"revision","trainingType","noTraining","selections","submittedAt"})
        self.assertTrue(page["items"][0]["noTraining"])
        self.assertEqual(page["items"][1]["selections"],{week:["08:00"]})
        _,older=self.call("GET",path+"&before=3",cookie=client)
        self.assertEqual([r["revision"] for r in older["items"]],[2,1])
        self.assertIsNone(older["next"])
        self.assertEqual(self.call("GET",path+target,cookie=trainer)[1],page)
        self.assertEqual(self.call("GET",path+"&clientId="+cb["id"],cookie=trainer)[1]["items"],[])
        self.call("GET",path+target,cookie=peer,expected=404)
        self.call("GET",path+target,cookie=outsider,expected=404)
        self.call("GET",path,cookie=trainer,expected=404)
        self.call("GET",path+"&before=0",cookie=client,expected=400)
        for creds,suffix,expected in [(credentials,target,page),(member_credentials,"",page)]:
            status,_,login=request("POST","/api/native/v1/login",{"email":creds["email"],"password":PASSWORD},origin=None)
            self.assertEqual(status,200)
            status,headers,native=request("GET","/api/native/v1"+path+suffix,origin=None,bearer=login["accessToken"])
            self.assertEqual((status,native),(200,expected))
            self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.call("POST",base+"/requests/close",{"week":week},trainer)
        self.assertEqual(self.call("GET",path,cookie=client)[1],page)
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("GET",path,cookie=client,expected=404)
        self.call("GET",path+target,cookie=trainer,expected=404)

    def test_publication_history_is_read_only_and_personal(self):
        from datetime import date,timedelta
        credentials=self.registration("trainer")
        trainer,_=self.register(credentials)
        outsider,_=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic publication history"},trainer,201)
        base="/groups/"+group["group"]["id"]
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        client_credentials={**self.registration("client",invite["token"]),"name":"Synthetic History A"}
        client,ca=self.register(client_credentials)
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        peer,cb=self.register({**self.registration("client",invite["token"]),"name":"Synthetic History B"})
        today=date.today()
        week=(today-timedelta(days=today.weekday())+timedelta(days=14)).isoformat()
        work={"timezone":"UTC","duration":60,"step":30,
              "days":[{"enabled":True,"start":"08:00","end":"18:00","breaks":[]} for _ in range(7)]}
        self.call("POST",base+"/work-settings",work,trainer)
        path=base+"/schedule/history?week="+week
        body={"week":week}
        self.call("POST",base+"/requests/open",body,trainer,201)
        for cookie,times in [(client,["08:00","08:30"]),(peer,["10:00","10:30"])]:
            self.call("POST",base+"/requests/submit",{**body,"revision":0,"noTraining":False,"selections":{week:times}},cookie)
        self.call("POST",base+"/requests/close",body,trainer)
        _,draft=self.call("POST",base+"/schedule/generate",{**body,"revision":0,"capacity":3,"personalDays":[],"windowDuration":60},trainer)
        self.assertEqual(self.call("GET",path,cookie=trainer)[1],{"items":[],"next":None})
        self.assertEqual(self.call("GET",path,cookie=client)[1]["items"],[])
        archive=base+"/weeks?kind="
        self.assertEqual(self.call("GET",archive+"calendar",cookie=client)[1]["items"],[])
        self.assertEqual(self.call("GET",archive+"requests",cookie=client)[1]["items"],[{"week":week}])
        self.call("POST",base+"/schedule/publish",{**body,"revision":draft["draft"]["revision"],"publicationRevision":0,"acceptIncomplete":False},trainer)
        _,first=self.call("GET",path+"&revision=1",cookie=trainer)
        self.assertEqual(first["event"]["operation"],"published")
        self.assertEqual(len(first["sessions"]),2)
        sa=next(s for s in first["sessions"] if ca["name"] in s["members"])
        sb=next(s for s in first["sessions"] if cb["name"] in s["members"])
        target="08:30" if sa["start"]=="08:00" else "08:00"
        _,amend=self.call("POST",base+"/schedule/amend",{**body,"publicationRevision":1,"sessionId":sa["id"],"operation":"move","date":week,"start":target},trainer)
        self.assertEqual(amend["publication"]["revision"],2)
        self.call("POST",base+"/schedule/amend",{**body,"publicationRevision":2,"sessionId":sb["id"],"operation":"cancel"},trainer)
        self.call("POST",base+"/schedule/withdraw",{**body,"publicationRevision":3},trainer)
        _,all_events=self.call("GET",path,cookie=trainer)
        self.assertEqual([e["operation"] for e in all_events["items"]],["withdrawn","cancel","move","published"])
        _,a_events=self.call("GET",path,cookie=client)
        _,b_events=self.call("GET",path,cookie=peer)
        self.assertEqual([e["revision"] for e in a_events["items"]],[4,2,1])
        self.assertEqual([e["revision"] for e in b_events["items"]],[3,1])
        self.assertEqual(self.call("GET",path+"&before=3",cookie=trainer)[1]["items"],all_events["items"][2:])
        self.call("GET",path+"&revision=3",cookie=client,expected=404)
        self.call("GET",path+"&revision=2",cookie=peer,expected=404)
        self.call("GET",path+"&revision=4",cookie=peer,expected=404)
        self.call("GET",path,cookie=outsider,expected=404)
        self.call("GET",path+"&revision=1&before=2",cookie=trainer,expected=400)
        _,past=self.call("GET",path+"&revision=1",cookie=client)
        self.assertEqual(len(past["sessions"]),1)
        self.assertEqual(past["sessions"][0]["id"],sa["id"])
        self.assertEqual(past["sessions"][0]["start"],sa["start"])
        self.assertNotIn("members",past["sessions"][0])
        self.assertNotIn(sb["id"],json.dumps(past))
        _,moved=self.call("GET",path+"&revision=2",cookie=client)
        self.assertEqual(moved["sessions"][0]["start"],target)
        self.assertEqual(moved["sessions"][0]["previous"]["start"],sa["start"])
        self.assertEqual(moved["affectedSessionId"],sa["id"])
        _,cancelled=self.call("GET",path+"&revision=3",cookie=peer)
        self.assertEqual(cancelled["sessions"],[])
        self.assertEqual(cancelled["cancelledSessions"][0]["id"],sb["id"])
        self.assertTrue(cancelled["cancelledSessions"][0]["cancelled"])
        _,withdrawn=self.call("GET",path+"&revision=4",cookie=client)
        self.assertEqual(withdrawn["event"]["operation"],"withdrawn")
        self.assertEqual(withdrawn["sessions"][0]["start"],target)
        self.assertEqual(withdrawn["cancelledSessions"],[])
        _,calendar=self.call("GET",base+"/calendar?week="+week,cookie=client)
        self.assertTrue(all(not d["sessions"] for d in calendar["days"]))
        self.assertEqual(self.call("GET",archive+"calendar",cookie=client)[1]["items"],[{"week":week}])
        self.assertEqual(self.call("GET",archive+"calendar",cookie=peer)[1]["items"],[{"week":week}])
        for creds,expected in [(credentials,all_events),(client_credentials,a_events)]:
            status,_,login=request("POST","/api/native/v1/login",{"email":creds["email"],"password":PASSWORD},origin=None)
            self.assertEqual(status,200)
            status,headers,native=request("GET","/api/native/v1"+path,origin=None,bearer=login["accessToken"])
            self.assertEqual((status,native),(200,expected))
            self.assertEqual(headers.get(b"cache-control"),b"no-store")
            status,headers,native_archive=request("GET","/api/native/v1"+archive+"calendar",origin=None,bearer=login["accessToken"])
            self.assertEqual((status,native_archive),(200,{"items":[{"week":week}],"next":None}))
            self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("GET",path,cookie=client,expected=404)
        self.call("GET",archive+"calendar",cookie=client,expected=404)
        self.assertEqual(self.call("GET",path,cookie=trainer)[1],all_events)

    def test_published_member_replacement_and_notifications(self):
        from datetime import date,timedelta
        credentials=self.registration("trainer")
        trainer,trainer_account=self.register(credentials)
        created_ids=[trainer_account["id"]]
        created_groups=[]
        def cleanup_synthetic():
            # Only this scenario's explicit synthetic IDs in the gated disposable CI DB.
            with db() as c:
                for gid in created_groups:
                    c.execute("DELETE FROM td_auth.groups WHERE id=%s AND owner_id=%s",(gid,trainer_account["id"]))
                c.execute("DELETE FROM td_auth.accounts WHERE id=ANY(%s::uuid[]) AND email LIKE %s",(created_ids,"%@example.test"))
        self.addCleanup(cleanup_synthetic)
        _,group=self.call("POST","/groups",{"name":"Published replacement"},trainer,201)
        created_groups.append(group["group"]["id"])
        base="/groups/"+group["group"]["id"]
        clients=[]
        for i in range(4):
            _,invite=self.call("POST",base+"/invitations",{},trainer,201)
            clients.append(self.register({**self.registration("client",invite["token"]),"name":"Synthetic client "+str(i)}))
            created_ids.append(clients[-1][1]["id"])
        (removed,old),(partner,remaining),(new,candidate),(unrelated,other)=clients
        today=date.today()
        week=(today-timedelta(days=today.weekday())+timedelta(days=14)).isoformat()
        body={"week":week}
        work={"timezone":"UTC","duration":60,"step":30,"days":[{"enabled":True,"start":"08:00","end":"18:00","breaks":[]}]+[{"enabled":False} for _ in range(6)]}
        self.call("POST",base+"/work-settings",work,trainer)
        self.call("POST",base+"/requests/open",body,trainer,201)
        for cookie,time in [(removed,"08:00"),(partner,"08:00"),(unrelated,"10:00")]:
            self.call("POST",base+"/requests/submit",{**body,"revision":0,"noTraining":False,"selections":{week:[time]}},cookie)
        self.call("POST",base+"/requests/submit",{**body,"revision":0,"noTraining":True,"selections":{}},new)
        self.call("POST",base+"/requests/close",body,trainer)
        _,result=self.call("POST",base+"/schedule/generate",{**body,"revision":0,"capacity":2,"personalDays":[],"windowDuration":60},trainer)
        _,pub=self.call("POST",base+"/schedule/publish",{**body,"revision":result["draft"]["revision"],"publicationRevision":0,"acceptIncomplete":False},trainer)
        sessions=pub["publishedSessions"]
        source=next(s for s in sessions if s["start"]=="08:00")
        self.assertEqual(len(source["members"]),2)
        calendar=base+"/calendar?week="+week
        _,trainercal=self.call("GET",calendar,cookie=trainer)
        self.assertEqual({m["id"] for m in trainercal["replacementClients"]},{a["id"] for _,a in clients})
        _,private=self.call("GET",calendar,cookie=new)
        self.assertNotIn("replacementClients",private)
        change={**body,"publicationRevision":1,"operation":"replaceMember","sessionId":source["id"],
                "removedMemberId":old["id"],"newMemberId":candidate["id"],"confirmOutsideRequest":False}
        self.call("POST",base+"/schedule/amend",change,new,404)
        self.call("POST",base+"/schedule/amend",change,trainer,409)
        self.call("POST",base+"/schedule/amend",{**change,"confirmOutsideRequest":True,"newMemberId":other["id"]},trainer,409)
        self.call("POST",base+"/schedule/amend",{**change,"confirmOutsideRequest":True,"newMemberId":str(uuid4())},trainer,409)
        _,unchanged=self.call("GET",calendar,cookie=trainer)
        self.assertEqual(unchanged["publication"]["revision"],1)
        change["confirmOutsideRequest"]=True
        status,_,login=request("POST","/api/native/v1/login",{"email":credentials["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,headers,changed=request("POST","/api/native/v1"+base+"/schedule/amend",change,origin=None,bearer=login["accessToken"])
        self.assertEqual(status,200,changed)
        self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.assertEqual(changed["publication"]["revision"],2)
        after=next(s for s in changed["publishedSessions"] if s["id"]==source["id"])
        self.assertEqual({m["id"] for m in after["members"]},{candidate["id"],remaining["id"]})
        self.assertEqual((after["date"],after["start"],after["end"],after["trainingType"]),(source["date"],source["start"],source["end"],source["trainingType"]))
        self.assertEqual(self.call("POST",base+"/schedule/amend",change,trainer)[1],changed)
        self.call("POST",base+"/schedule/amend",{**change,"newMemberId":other["id"]},trainer,409)
        _,oldcal=self.call("GET",calendar,cookie=removed)
        self.assertEqual(oldcal["days"][0]["sessions"],[])
        _,newcal=self.call("GET",calendar,cookie=new)
        self.assertEqual(newcal["days"][0]["sessions"][0]["partners"],[remaining["name"]])
        self.assertNotIn("members",newcal["days"][0]["sessions"][0])
        for cookie,kind in [(removed,"session_removed"),(new,"session_added"),(partner,"session_members_changed")]:
            _,notices=self.call("GET","/notifications",cookie=cookie)
            hits=[n for n in notices["notifications"] if n["kind"]==kind]
            self.assertEqual(len(hits),1)
            self.assertEqual(hits[0]["data"],{"date":week,"start":"08:00","timezone":"UTC"})
        _,notices=self.call("GET","/notifications",cookie=unrelated)
        self.assertFalse(any(n["kind"] in ("session_removed","session_added","session_members_changed") for n in notices["notifications"]))
        history=base+"/schedule/history?week="+week
        _,old_history=self.call("GET",history+"&revision=2",cookie=removed)
        self.assertEqual(old_history["event"]["operation"],"replaceMember")
        self.assertEqual(old_history["sessions"],[])
        self.assertEqual(old_history["cancelledSessions"][0]["partners"],[])
        self.assertNotIn(candidate["name"],json.dumps(old_history))
        _,new_history=self.call("GET",history+"&revision=2",cookie=new)
        self.assertEqual(new_history["sessions"][0]["partners"],[remaining["name"]])
        self.call("GET",history+"&revision=2",cookie=unrelated,expected=404)
        _,request_view=self.call("GET",base+"/requests?week="+week,cookie=new)
        self.assertTrue(request_view["response"]["noTraining"])
        self.assertNotIn("draft",request_view)

    def test_atomic_draft_regroup(self):
        from datetime import date,timedelta
        trainer,_=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Atomic regroup"},trainer,201)
        base="/groups/"+group["group"]["id"]
        clients=[]
        for i in range(2):
            _,invite=self.call("POST",base+"/invitations",{},trainer,201)
            clients.append(self.register(self.registration("client",invite["token"])))
        today=date.today()
        week=(today-timedelta(days=today.weekday())+timedelta(days=14)).isoformat()
        body={"week":week}
        work={"timezone":"UTC","duration":60,"step":30,"days":[{"enabled":True,"start":"08:00","end":"18:00","breaks":[]}]*2+[{"enabled":False} for _ in range(5)]}
        self.call("POST",base+"/work-settings",work,trainer)
        self.call("POST",base+"/requests/open",body,trainer,201)
        for cookie,_ in clients:
            self.call("POST",base+"/requests/submit",{**body,"revision":0,"noTraining":False,"selections":{week:["08:00","09:00"]}},cookie)
        self.call("POST",base+"/requests/close",body,trainer)
        _,result=self.call("POST",base+"/schedule/generate",{**body,"revision":0,"capacity":2,"personalDays":[],"windowDuration":60},trainer)
        draft=result["draft"]
        self.assertEqual(len(draft["sessions"]),1)
        self.assertEqual(draft["assigned"],2)
        source=draft["sessions"][0]
        split={**body,"revision":draft["revision"],"operation":"split","index":0,"start":"09:00" if source["start"]=="08:00" else "08:00","members":[clients[0][1]["id"]]}
        self.call("POST",base+"/schedule/edit",split,clients[0][0],404)
        self.call("POST",base+"/schedule/edit",{**split,"start":source["start"]},trainer,409)
        _,unchanged=self.call("GET",base+"/requests?week="+week,cookie=trainer)
        self.assertEqual(unchanged["draft"],draft)
        _,result=self.call("POST",base+"/schedule/edit",split,trainer)
        separate=result["draft"]
        self.assertEqual(separate["revision"],draft["revision"]+1)
        self.assertEqual(len(separate["sessions"]),2)
        self.assertEqual(separate["assigned"],2)
        self.call("POST",base+"/schedule/edit",split,trainer,409)
        swap={**body,"revision":separate["revision"],"operation":"swap","index":0,"targetIndex":1}
        self.call("POST",base+"/schedule/edit",swap,clients[0][0],404)
        self.call("POST",base+"/schedule/edit",{**swap,"targetIndex":0},trainer,400)
        _,unchanged=self.call("GET",base+"/requests?week="+week,cookie=trainer)
        self.assertEqual(unchanged["draft"],separate)
        _,result=self.call("POST",base+"/schedule/edit",swap,trainer)
        swapped=result["draft"]
        self.assertEqual(swapped["revision"],separate["revision"]+1)
        self.assertEqual(swapped["assigned"],2)
        self.assertEqual([s["start"] for s in swapped["sessions"]],[s["start"] for s in separate["sessions"]])
        self.assertEqual([s["members"] for s in swapped["sessions"]],[s["members"] for s in reversed(separate["sessions"])])
        self.call("POST",base+"/schedule/edit",swap,trainer,409)
        merge={**body,"revision":swapped["revision"],"operation":"merge","index":0,"targetIndex":1}
        self.call("POST",base+"/schedule/edit",{**merge,"targetIndex":0},trainer,400)
        _,result=self.call("POST",base+"/schedule/edit",merge,trainer)
        combined=result["draft"]
        self.assertEqual(len(combined["sessions"]),1)
        self.assertEqual(combined["assigned"],2)
        self.assertEqual(combined["sessions"][0]["start"],separate["sessions"][1]["start"])
        self.assertEqual({m["id"] for m in combined["sessions"][0]["members"]},{a["id"] for _,a in clients})
        move={**split,"operation":"moveMember","revision":combined["revision"],"start":separate["sessions"][0]["start"]}
        self.call("POST",base+"/schedule/edit",move,clients[0][0],404)
        self.call("POST",base+"/schedule/edit",{**move,"start":"10:00"},trainer,409)
        self.call("POST",base+"/schedule/edit",{**move,"members":[str(uuid4())]},trainer,409)
        _,result=self.call("POST",base+"/schedule/edit",move,trainer)
        moved=result["draft"]
        self.assertEqual([[m["id"] for m in row["members"]] for row in moved["sessions"]],[[clients[0][1]["id"]],[clients[1][1]["id"]]])
        self.call("POST",base+"/schedule/edit",move,trainer,409)
        _,result=self.call("POST",base+"/schedule/edit",{**move,"revision":moved["revision"],"start":combined["sessions"][0]["start"]},trainer)
        self.assertEqual(len(result["draft"]["sessions"]),1)
        self.assertEqual(result["draft"]["assigned"],2)
        _,private=self.call("GET",base+"/requests?week="+week,cookie=clients[0][0])
        self.assertNotIn("draft",private)

        # Reassign an unplaced applicant without losing the remaining member.
        pair=result["draft"]
        member=clients[0][1]["id"]
        _,removed=self.call("POST",base+"/schedule/edit",{**body,"revision":pair["revision"],
            "operation":"removeMember","index":0,"members":[member]},trainer)
        _,cal=self.call("GET",base+"/calendar?week="+week,cookie=trainer)
        self.assertEqual(cal["waitingRevision"],removed["draft"]["revision"])
        waiting=cal["days"][0]["waiting"]
        self.assertEqual([row["id"] for row in waiting],[member])
        choices=waiting[0]["choices"]
        self.assertEqual(len(choices),2)
        self.assertEqual(sum("index" not in o for o in choices),1)
        join=next(o for o in choices if "index" in o)
        self.assertEqual(join["index"],0)
        self.assertEqual(join["start"],pair["sessions"][0]["start"])
        _,private=self.call("GET",base+"/calendar?week="+week,cookie=clients[0][0])
        self.assertNotIn("waitingRevision",private)
        self.assertNotIn("waiting",private["days"][0])
        payload={**body,**join,"operation":"replace","date":week,"revision":cal["waitingRevision"],
                 "members":[clients[1][1]["id"],member]}
        _,restored=self.call("POST",base+"/schedule/edit",payload,trainer)
        self.assertEqual(restored["draft"]["unassigned"],[])
        self.assertEqual(restored["draft"]["assigned"],2)
        self.call("POST",base+"/schedule/edit",payload,trainer,409)

        manual={**payload,"revision":restored["draft"]["revision"],"manualTime":True,"start":"14:17"}
        self.call("POST",base+"/schedule/edit",{**manual,"start":"17:01"},trainer,409)
        _,changed=self.call("POST",base+"/schedule/edit",manual,trainer)
        self.assertEqual(changed["draft"]["sessions"][0]["start"],"14:17")
        single={**body,"operation":"moveMember","index":0,"members":[member],"manualTime":True,
                "revision":changed["draft"]["revision"],"start":"11:13"}
        _,changed=self.call("POST",base+"/schedule/edit",single,trainer)
        self.assertEqual(changed["draft"]["assigned"],2)
        self.assertEqual([s["start"] for s in changed["draft"]["sessions"]],["11:13","14:17"])

        extra={**body,"operation":"addPersonal","date":week,"trainingType":"personal","members":[member],
               "revision":changed["draft"]["revision"],"start":"16:00"}
        _,changed=self.call("POST",base+"/schedule/edit",extra,trainer)
        self.assertEqual(changed["draft"]["assigned"],2)
        bonus={**extra,"operation":"addRegular","trainingType":"regular","start":"09:30","revision":changed["draft"]["revision"]}
        _,changed=self.call("POST",base+"/schedule/edit",bonus,trainer)
        self.assertTrue(changed["draft"]["sessions"][0]["members"][0]["extraRegular"])
        self.assertEqual(changed["draft"]["assigned"],2)
        _,changed=self.call("POST",base+"/schedule/edit",{**body,"operation":"delete","index":0,
                            "revision":changed["draft"]["revision"]},trainer)
        _,pub=self.call("POST",base+"/schedule/publish",{**body,"revision":changed["draft"]["revision"],
                "publicationRevision":0,"acceptIncomplete":False},trainer)
        move={**body,"operation":"move","publicationRevision":1,"sessionId":pub["publishedSessions"][0]["id"],
              "manualTime":True,"date":(date.fromisoformat(week)+timedelta(days=1)).isoformat(),"start":"12:23"}
        _,amended=self.call("POST",base+"/schedule/amend",move,trainer)
        self.assertEqual(amended["draft"]["unassigned"],[])
        self.assertEqual(amended["publishedSessions"][-1]["start"],"12:23")

        target=amended["publishedSessions"][-1]
        join={**move,"publicationRevision":2,"sessionId":amended["publishedSessions"][0]["id"],
              "memberId":clients[1][1]["id"]}
        self.call("POST",base+"/schedule/amend",{**join,"start":"12:30"},trainer,409)
        _,merged=self.call("POST",base+"/schedule/amend",join,trainer)
        self.assertEqual(len(merged["publishedSessions"]),2)
        pair=merged["publishedSessions"][-1]
        self.assertEqual(pair["id"],target["id"])
        self.assertEqual(len(pair["members"]),2)
        self.assertEqual(merged["draft"]["unassigned"],[])
        _,again=self.call("POST",base+"/schedule/amend",join,trainer)
        self.assertEqual(again["publishedSessions"],merged["publishedSessions"])
        private={**body,"operation":"addPersonal","publicationRevision":3,"date":move["date"],"memberId":member}
        self.call("POST",base+"/schedule/amend",{**private,"start":"12:30"},trainer,409)
        _,added=self.call("POST",base+"/schedule/amend",{**private,"start":"15:00"},trainer)
        self.assertEqual(len(added["publishedSessions"]),3)
        bonus={**private,"operation":"addRegular","publicationRevision":4,"start":"16:00"}
        self.call("POST",base+"/schedule/amend",{**bonus,"start":"15:30"},trainer,409)
        _,added=self.call("POST",base+"/schedule/amend",bonus,trainer)
        self.assertEqual(added["publishedSessions"][-1]["trainingType"],"regular")
        self.assertEqual(added["draft"]["assigned"],2)
        _,retry=self.call("POST",base+"/schedule/amend",bonus,trainer)
        self.assertEqual(len(retry["publishedSessions"]),4)

    def test_waiting_slot_reasons(self):
        from datetime import datetime,timezone
        from backend.calendar import waiting_options
        date="2026-12-18"
        times=["08:00","10:00","11:00","12:00","13:00","14:00"]
        slots=[{"start":t,"end":f"{int(t[:2])+1:02}:00","requests":[{"id":"a","trainingType":"regular"}]}
               for t in times if t!="10:00"]
        day={"date":date,"working":True,"slots":slots}
        sessions=[{"date":date,"start":start,"end":end,"trainingType":kind,"members":[{"id":"b"}]}
                  for start,end,kind in [("11:00","12:00","personal"),("12:00","13:00","regular"),("13:30","14:30","regular")]]
        draft={"capacity":1,"sessions":sessions,"unassigned":[{"date":date,"id":"a","times":times}]}
        waiting_options(draft,[day],"t",timezone.utc,datetime(2026,12,18,9,tzinfo=timezone.utc),[])
        reasons=[o["reason"] for o in day["waiting"][0]["choices"]]
        self.assertEqual(reasons,["Время прошло","Вне графика или перерыв","Время занято","Нет мест","Время занято","Время занято"])

    def test_trainer_compose_week(self):
        from datetime import date, timedelta
        trainer_data=self.registration("trainer")
        trainer, owner = self.register(trainer_data)
        _, group = self.call("POST","/groups",{"name":"Requests test"},trainer,201)
        base = "/groups/"+group["group"]["id"]
        _, invite = self.call("POST",base+"/invitations",{},trainer,201)
        client, ca = self.register(self.registration("client",invite["token"]))
        _, invite2 = self.call("POST",base+"/invitations",{},trainer,201)
        client2, cb = self.register({**self.registration("client",invite2["token"]),"name":"Synthetic Partner"})
        def cleanup_synthetic():
            # Only records from this test in the gated disposable CI database.
            with db() as c:
                c.execute("DELETE FROM td_auth.groups WHERE id=%s AND owner_id=%s",(group["group"]["id"],owner["id"]))
                c.execute("DELETE FROM td_auth.accounts WHERE id=ANY(%s::uuid[]) AND email LIKE %s",
                          ([owner["id"],ca["id"],cb["id"]],"%@example.test"))
        self.addCleanup(cleanup_synthetic)
        today = date.today()
        monday = today-timedelta(days=today.weekday())+timedelta(days=14)
        week = monday.isoformat()
        query = base+"/requests?week="+week
        body = {"week":week}
        work = {"timezone":"UTC","duration":60,"step":30,
                "days":[{"enabled":True,"start":"08:00","end":"18:00",
                         "breaks":[{"start":"12:00","end":"13:00"}]} for _ in range(2)]+
                       [{"enabled":False} for _ in range(5)]}
        self.call("POST",base+"/work-settings",work,trainer)
        self.call("POST",base+"/requests/open",body,trainer,201)
        build={**body,"capacity":3,"personalDays":[],"windowDuration":60,"finishCollection":True,"revision":0}
        action=base+"/schedule/generate"
        self.call("POST",action,build,trainer,409)
        exclude=base+"/requests/exclude"
        choice={**body,"clientId":cb["id"],"excluded":True}
        self.call("POST",exclude,choice,client,404)
        self.call("POST",exclude,choice,trainer)
        _, view=self.call("GET",query,cookie=trainer)
        self.assertEqual([x["id"] for x in view["clients"] if x["excluded"]],[cb["id"]])
        self.assertEqual(view["remindableCount"],1)
        submission={**body,"revision":0,"noTraining":False,"selections":{week:["08:00"]}}
        self.call("POST",base+"/requests/submit",submission,client2,409)
        self.call("POST",exclude,{**choice,"excluded":False},trainer)
        _, result=self.call("POST",base+"/requests/remind",{**body,"clientId":ca["id"]},trainer)
        self.assertEqual(result["queued"],1)
        _, view=self.call("GET",query,cookie=trainer)
        self.assertEqual([x["id"] for x in view["clients"] if x["canRemind"]],[cb["id"]])
        last=next(x["reminderId"] for x in view["clients"] if x["id"]==ca["id"])
        repeat={**body,"clientId":ca["id"],"previousReminderId":last}
        for expected in [1,0]:
            self.assertEqual(self.call("POST",base+"/requests/remind",repeat,trainer)[1]["queued"],expected)
        self.call("POST",base+"/requests/submit",submission,client)
        self.call("POST",exclude,{**choice,"clientId":ca["id"]},trainer,409)
        self.call("POST",exclude,choice,trainer)
        self.call("POST",action,{**build,"revision":1},trainer,409)
        _, view=self.call("GET",query,cookie=trainer)
        self.assertEqual(view["state"],"open")
        _, created=self.call("POST",action,build,trainer)
        self.assertEqual(created["draft"]["assigned"],1)
        _, view=self.call("GET",query,cookie=trainer)
        self.assertEqual(view["state"],"closed")
        self.assertIsNone(view["publication"])
        self.call("POST",action,build,trainer,409)

        # Reviewing is separate from publication, membership, and payment.
        review=base+"/schedule/review"
        publish=base+"/schedule/publish"
        edit=base+"/schedule/edit"
        calendar=base+"/calendar?week="+week
        approve={**body,"revision":1,"publicationRevision":0,"acceptIncomplete":False}
        monday_review={**body,"revision":1,"date":week}
        self.call("POST",review,monday_review,client,404)
        self.call("POST",review,{**monday_review,"revision":0},trainer,409)
        self.call("POST",publish,approve,trainer,409)
        _, saved=self.call("POST",review,monday_review,trainer)
        self.assertTrue(saved["ready"])
        exception=base+"/calendar/exception"
        self.call("POST",exception,{"date":week,"closed":True},trainer,409)
        self.call("POST",exception,{"date":week,"closed":False,"breaks":[{"start":"08:30","end":"10:00"}]},trainer,409)
        _, cal=self.call("GET",calendar,cookie=trainer)
        self.assertEqual(cal["review"]["saved"],[week])
        self.assertEqual([x["id"] for x in cal["personalClients"]],[ca["id"]])
        self.call("POST",exception,{"date":week,"closed":False,"breaks":[{"start":"09:00","end":"11:00"}]},trainer)
        self.call("POST",publish,approve,trainer,409)
        self.call("POST",review,monday_review,trainer)
        tue=(monday+timedelta(days=1)).isoformat()
        personal={**body,"operation":"addPersonal","date":tue,"start":"08:00","trainingType":"personal","revision":1}
        self.call("POST",edit,{**personal,"members":[cb["id"]]},trainer,409)
        _, manual=self.call("POST",edit,{**personal,"members":[ca["id"]]},trainer)
        self.assertEqual(manual["draft"]["sessions"][1]["trainingType"],"personal")
        _, cal=self.call("GET",calendar,cookie=trainer)
        self.assertEqual(cal["review"]["saved"],[week])
        self.assertEqual(cal["review"]["required"],[week,tue])
        self.call("POST",review,{**body,"date":tue,"revision":2},trainer)
        self.call("POST",edit,{**body,"operation":"moveMember","date":tue,"start":"09:00","index":1,
                              "members":[ca["id"]],"revision":2},trainer)
        self.call("POST",publish,{**approve,"revision":3},trainer,409)
        self.call("POST",review,{**body,"date":tue,"revision":3},trainer)
        self.call("POST",publish,{**approve,"revision":3},trainer)
        _, mine=self.call("GET",calendar,cookie=client)
        self.assertNotIn("review",mine)
        self.assertNotIn("personalClients",mine)
        self.assertEqual(mine["days"][1]["sessions"][0]["start"],"09:00")
        # Date-only changes preserve published sessions and other weekdays.
        wed=(monday+timedelta(days=2)).isoformat()
        self.call("POST",exception,{"date":wed,"reopen":True},trainer)
        _, cal=self.call("GET",calendar,cookie=trainer)
        self.assertTrue(cal["days"][2]["working"])
        self.assertFalse(cal["days"][3]["working"])
        self.assertEqual(cal["days"][2]["breaks"],work["days"][1]["breaks"])
        change={"date":wed,"closed":False,"replaceBreaks":True,"breaks":[{"start":"13:15","end":"14:00"}]}
        self.call("POST",exception,change,trainer)
        self.call("POST",exception,{"date":wed,"closed":True},trainer)
        self.call("POST",exception,{"date":wed,"reopen":True},trainer)
        _, cal=self.call("GET",calendar,cookie=trainer)
        self.assertEqual(cal["days"][2]["breaks"],change["breaks"])
        self.assertEqual(cal["days"][1]["breaks"],work["days"][1]["breaks"])
        self.call("POST",exception,{**change,"date":tue,"breaks":[{"start":"09:30","end":"10:00"}]},trainer,409)
        self.call("POST",exception,{**change,"date":tue,"breaks":[]},trainer)
        _, cal=self.call("GET",calendar,cookie=trainer)
        self.assertIn("12:00",[s["start"] for s in cal["days"][1]["slots"]])
        self.assertEqual(cal["publication"]["state"],"published")
        self.call("POST",base+"/schedule/amend",{**body,"operation":"addPersonal","date":wed,"start":"08:00",
                  "publicationRevision":1,"memberId":ca["id"]},trainer)
        # A detached participant must never move or cancel the partner's booking.
        another=(monday+timedelta(days=7)).isoformat()
        self.call("POST",base+"/requests/open",{"week":another},trainer,201)
        for actor in (client,client2):
            self.call("POST",base+"/requests/submit",{**submission,"week":another,"selections":{another:["08:00","09:00"]}},actor)
        _, result=self.call("POST",action,{**build,"week":another},trainer)
        self.call("POST",review,{"week":another,"date":another,"revision":1},trainer)
        _, result=self.call("POST",publish,{**approve,"week":another},trainer)
        original=result["publishedSessions"][0]
        dest="09:00" if original["start"]=="08:00" else "08:00"
        amend=base+"/schedule/amend"
        move={"week":another,"operation":"move","publicationRevision":1,"memberId":ca["id"],
              "sessionId":original["id"],"date":another,"start":dest}
        _, changed=self.call("POST",amend,move,trainer)
        self.assertEqual(len(changed["publishedSessions"]),2)
        _, retry=self.call("POST",amend,move,trainer)
        self.assertEqual(changed["publication"],retry["publication"])
        kept=next(x for x in changed["publishedSessions"] if x["id"]==original["id"])
        self.assertEqual(kept["start"],original["start"])
        self.assertEqual([m["id"] for m in kept["members"]],[cb["id"]])
        detached=next(x for x in changed["publishedSessions"] if x["id"]!=original["id"])
        _, removed=self.call("POST",amend,{**move,"operation":"cancel","publicationRevision":2,"sessionId":detached["id"]},trainer)
        self.assertEqual(removed["publishedSessions"],[kept])
        regular={"week":another,"operation":"book","publicationRevision":3,"memberId":ca["id"],
                 "date":another,"start":original["start"],"cancelledId":detached["id"]}
        self.call("POST",amend,{**regular,"start":"12:00"},trainer,409)
        self.call("POST",amend,regular,client,404)
        _,joined=self.call("POST",amend,regular,trainer)
        self.assertEqual(len(joined["publishedSessions"]),1)
        self.assertEqual({m["id"] for m in joined["publishedSessions"][0]["members"]},{ca["id"],cb["id"]})
        self.assertEqual(joined["cancelledSessions"],[])
        self.assertEqual(joined["draft"]["unassigned"],[])
        _,removed=self.call("POST",amend,{**move,"operation":"cancel","publicationRevision":4,"sessionId":kept["id"]},trainer)
        detached=removed["cancelledSessions"][0]
        _, added=self.call("POST",amend,{"week":another,"operation":"addPersonal","publicationRevision":5,
                          "memberId":ca["id"],"date":another,"start":"14:00"},trainer)
        self.assertEqual(added["publishedSessions"][-1]["trainingType"],"personal")
        book={"week":another,"operation":"book","publicationRevision":6,"memberId":ca["id"],
              "date":another,"start":dest,"cancelledId":detached["id"]}
        self.call("POST",amend,book,trainer,409)  # Already booked for this day.
        extra=added["publishedSessions"][-1]
        _,cancelled=self.call("POST",amend,{"week":another,"operation":"cancel","publicationRevision":6,"sessionId":extra["id"]},trainer)
        _,live=self.call("GET",base+"/calendar?week="+another,cookie=trainer)
        choice=live["days"][0]["bookings"][0]
        self.assertEqual(choice["previous"],"14:00")
        book.update(publicationRevision=7,cancelledId=choice["cancelledId"],start="14:00")
        self.call("POST",amend,{**book,"start":"00:00"},trainer,409)
        _,restored=self.call("POST",amend,book,trainer)
        self.assertEqual(restored["publication"]["state"],"published")
        self.assertEqual(len(restored["publishedSessions"]),2)
        self.assertFalse(any(s["id"]==extra["id"] for s in restored["cancelledSessions"]))
        self.assertEqual(self.call("POST",amend,book,trainer)[1],restored)
        self.call("POST",amend,{**book,"publicationRevision":8},trainer,409)

    def test_weekly_requests_lifecycle_and_privacy(self):
        from datetime import date, timedelta
        trainer_data=self.registration("trainer")
        trainer, _ = self.register(trainer_data)
        outsider, _ = self.register(self.registration("trainer"))
        _, group = self.call("POST","/groups",{"name":"Requests test"},trainer,201)
        base = "/groups/"+group["group"]["id"]
        _, invite = self.call("POST",base+"/invitations",{},trainer,201)
        client, ca = self.register(self.registration("client",invite["token"]))
        _, invite2 = self.call("POST",base+"/invitations",{},trainer,201)
        client2, cb = self.register({**self.registration("client",invite2["token"]),"name":"Synthetic Partner"})
        today = date.today()
        monday = today-timedelta(days=today.weekday())+timedelta(days=14)
        week = monday.isoformat()
        tuesday = (monday+timedelta(days=1)).isoformat()
        query = base+"/requests?week="+week
        body = {"week":week}
        work = {"timezone":"UTC","duration":60,"step":30,
                "days":[{"enabled":True,"start":"08:00","end":"18:00",
                         "breaks":[{"start":"12:00","end":"13:00"}]} for _ in range(2)]+
                       [{"enabled":False} for _ in range(5)]}
        self.call("POST",base+"/work-settings",work,trainer)
        personal = base+"/members/"+ca["id"]+"/training-type"
        self.call("POST",personal,{"trainingType":"personal"},client,404)
        self.call("POST",personal,{"trainingType":"personal"},trainer)
        _, waiting = self.call("GET",query,cookie=client)
        self.assertEqual(waiting["state"],"not_open")
        self.assertNotIn("days",waiting)
        self.call("GET",query,cookie=outsider,expected=404)
        self.call("POST",base+"/requests/open",body,client,404)
        self.call("POST",base+"/requests/remind",body,trainer,409)
        self.call("POST",base+"/requests/open",body,trainer,201)
        self.call("POST",base+"/requests/open",body,trainer)
        _, notice=self.call("GET","/notifications",cookie=client)
        self.assertEqual(notice["unread"],1)
        self.assertEqual([n["kind"] for n in notice["notifications"]],["requests_open"])
        nid=notice["notifications"][0]["id"]
        self.assertEqual(notice["notifications"][0]["data"],{})
        self.call("POST","/notifications/read",{"id":nid},outsider,404)
        self.call("POST","/notifications/read",{"id":nid},client2,404)
        _, read=self.call("POST","/notifications/read",{"id":nid},client)
        self.assertEqual(read["unread"],0)
        _, read_again=self.call("POST","/notifications/read",{"id":nid},client)
        self.assertEqual(read_again,read)
        self.call("POST","/notifications/clear",{"id":nid},client2,404)
        for _ in range(2):
            self.call("POST","/notifications/clear",{"id":nid},client)
            self.assertEqual(self.call("GET","/notifications",cookie=client)[1]["notifications"],[])
        _, other_notice=self.call("GET","/notifications",cookie=client2)
        self.assertEqual(other_notice["unread"],1)
        _, outside_notice=self.call("GET","/notifications",cookie=outsider)
        self.assertEqual(outside_notice["notifications"],[])
        self.call("POST",personal,{"trainingType":"regular"},trainer,409)
        self.call("POST",base+"/work-settings",work,trainer,409)
        self.call("POST",base+"/calendar/exception",{"date":week,"closed":True},trainer,409)
        _, opened = self.call("GET",query,cookie=client)
        self.assertEqual(opened["state"],"open")
        self.assertEqual(opened["trainingType"],"personal")
        self.assertNotIn("clients",opened)
        self.assertEqual(len(opened["days"][0]["slots"]),16)
        self.assertNotIn("breaks",opened["days"][0])
        submission = {**body,"revision":0,"noTraining":False,
                      "selections":{week:["08:00","08:30"],tuesday:["17:00"]}}
        self.call("POST",base+"/requests/submit",{**submission,"selections":{week:["12:00"]}},client,400)
        self.call("POST",base+"/requests/submit",{**submission,"selections":{week:["17:30"]}},client,400)
        self.call("POST",base+"/requests/submit",submission,trainer,403)
        _, first = self.call("POST",base+"/requests/submit",submission,client)
        self.assertEqual(first["response"]["revision"],1)
        self.assertEqual(first["response"]["trainingType"],"personal")
        self.assertEqual(first["response"]["selections"],submission["selections"])
        self.call("POST",base+"/requests/submit",submission,client,409)
        _, duplicate = self.call("POST",base+"/requests/submit",{**submission,"revision":1},client)
        self.assertEqual(duplicate["response"]["revision"],1)
        _, changed = self.call("POST",base+"/requests/submit",{**submission,"revision":1,
                              "selections":{week:["09:00","08:30","08:30"]}},client)
        self.assertEqual(changed["response"]["revision"],2)
        self.assertEqual(changed["response"]["selections"],{week:["08:30","09:00"]})
        # Only the unanswered client receives a reminder; native and web share deduplication.
        path=base+"/requests/remind"
        self.call("POST",path,body,client,404)
        self.call("POST",path,body,outsider,404)
        self.call("POST",path,body,trainer,403,origin="https://invalid.example")
        _, before_remind=self.call("GET",query,cookie=trainer)
        self.assertEqual(before_remind["remindableCount"],1)
        self.assertNotIn("remindableCount",opened)
        _, queued=self.call("POST",path,body,trainer)
        self.assertEqual(queued,{"queued":1})
        _, again=self.call("POST",path,body,trainer)
        self.assertEqual(again,{"queued":0})
        status,_,login=request("POST","/api/native/v1/login",{"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,_,native_reminder=request("POST","/api/native/v1"+path,body,origin=None,bearer=login["accessToken"])
        self.assertEqual((status,native_reminder),(200,{"queued":0}))
        _, answered_notice=self.call("GET","/notifications",cookie=client)
        self.assertNotIn("requests_reminder",[n["kind"] for n in answered_notice["notifications"]])
        _, pending_notice=self.call("GET","/notifications",cookie=client2)
        reminder=pending_notice["notifications"][0]
        self.assertEqual(reminder["kind"],"requests_reminder")
        self.assertEqual(reminder["data"],{})
        self.assertFalse(reminder["read"])
        _, after_remind=self.call("GET",query,cookie=trainer)
        self.assertEqual(after_remind["remindableCount"],0)
        calendar_path = base+"/calendar?week="+week
        _, overlay = self.call("GET",calendar_path,cookie=trainer)
        self.assertEqual(overlay["requestState"],"open")
        slots = {s["start"]:s["requests"] for s in overlay["days"][0]["slots"]}
        person = {"id":ca["id"],"name":ca["name"],"trainingType":"personal"}
        self.assertEqual(slots["08:30"],[person])
        self.assertEqual(slots["09:00"],[person])
        self.assertEqual(slots["08:00"],[])
        self.assertTrue(all(not s["requests"] for s in overlay["days"][1]["slots"]))
        _, private = self.call("GET",calendar_path,cookie=client2)
        self.assertEqual(private["days"][0],{"date":week,"sessions":[]})
        self.assertNotIn("requestState",private)
        self.call("GET",calendar_path,cookie=outsider,expected=404)
        _, other = self.call("GET",query,cookie=client2)
        self.assertIsNone(other["response"])
        self.assertNotIn("clients",other)
        self.call("POST",base+"/requests/submit",{**body,"revision":0,"noTraining":True,"selections":{}},client2)
        _, submitted_notice=self.call("GET","/notifications",cookie=client2)
        self.assertTrue(next(n for n in submitted_notice["notifications"] if n["id"]==reminder["id"])["read"])
        _, trainer_view = self.call("GET",query,cookie=trainer)
        by_id = {c["id"]:c for c in trainer_view["clients"]}
        self.assertEqual(by_id[ca["id"]]["response"]["revision"],2)
        self.assertTrue(by_id[cb["id"]]["response"]["noTraining"])
        generation={**body,"revision":0,"capacity":3,"personalDays":[],"windowDuration":60}
        self.call("POST",base+"/schedule/generate",generation,trainer,409)
        self.call("POST",base+"/requests/close",body,client,404)
        self.call("POST",base+"/requests/close",body,trainer)
        self.call("POST",base+"/requests/close",body,trainer)
        self.call("POST",base+"/requests/remind",body,trainer,409)
        self.call("POST",base+"/requests/submit",{**submission,"revision":2},client,409)
        self.call("POST",base+"/requests/open",body,trainer,409)
        _, closed = self.call("GET",query,cookie=client)
        self.assertEqual(closed["state"],"closed")
        self.assertNotIn("days",closed)
        self.assertEqual(closed["response"]["revision"],2)
        self.call("POST",base+"/work-settings",work,trainer)
        self.call("POST",base+"/schedule/generate",generation,client,404)
        self.call("POST",base+"/schedule/generate",generation,outsider,404)
        _, generated=self.call("POST",base+"/schedule/generate",generation,trainer)
        draft=generated["draft"]
        self.assertEqual(draft["assigned"],1)
        self.assertEqual(draft["requested"],1)
        self.assertEqual(draft["sessions"][0]["trainingType"],"personal")
        self.assertEqual(draft["sessions"][0]["members"],[{"id":ca["id"],"name":ca["name"]}])
        self.call("POST",base+"/schedule/generate",generation,trainer,409)
        _, second_group=self.call("POST","/groups",{"name":"Other draft group"},trainer,201)
        second_base="/groups/"+second_group["group"]["id"]
        _, second_inv=self.call("POST",second_base+"/invitations",{},trainer,201)
        self.call("POST","/join",{"invite":second_inv["token"]},client2)
        self.call("POST",second_base+"/work-settings",work,trainer)
        self.call("POST",second_base+"/requests/open",body,trainer,201)
        self.call("POST",second_base+"/requests/submit",{**body,"revision":0,"noTraining":False,"selections":{week:[draft["sessions"][0]["start"]]}},client2)
        self.call("POST",second_base+"/requests/close",body,trainer)
        _, other_draft=self.call("POST",second_base+"/schedule/generate",generation,trainer)
        self.assertEqual(other_draft["draft"]["assigned"],0)
        self.assertEqual(other_draft["draft"]["unassigned"][0]["id"],cb["id"])
        _, saved=self.call("GET",query,cookie=trainer)
        self.assertEqual(saved["draft"],draft)
        _, mine=self.call("GET",query,cookie=client)
        self.assertNotIn("draft",mine)
        _, private=self.call("GET",calendar_path,cookie=client)
        self.assertEqual(private["days"][0]["sessions"],[])
        _, closed_overlay = self.call("GET",calendar_path,cookie=trainer)
        self.assertEqual(closed_overlay["requestState"],"closed")
        self.assertEqual(closed_overlay["draft"],draft)
        self.assertNotIn("draft",private)
        change={**body,"revision":draft["revision"],"operation":"replace","index":0,"date":week,"start":"08:30" if draft["sessions"][0]["start"]=="09:00" else "09:00","trainingType":"personal","members":[ca["id"]]}
        self.call("POST",base+"/schedule/edit",change,client,404)
        self.call("POST",base+"/schedule/edit",change,outsider,404)
        self.call("POST",base+"/schedule/edit",{**change,"start":"17:00"},trainer,409)
        _, edited=self.call("POST",base+"/schedule/edit",change,trainer)
        self.assertEqual(edited["draft"]["status"],"manual")
        self.assertEqual(edited["draft"]["sessions"][0]["start"],change["start"])
        self.call("POST",base+"/schedule/edit",change,trainer,409)
        _, removed=self.call("POST",base+"/schedule/edit",{**body,"revision":edited["draft"]["revision"],"operation":"delete","index":0},trainer)
        self.assertEqual(removed["draft"]["assigned"],0)
        self.assertEqual(removed["draft"]["unassigned"][0]["id"],ca["id"])
        _, added=self.call("POST",base+"/schedule/edit",{**change,"revision":removed["draft"]["revision"],"operation":"add"},trainer)
        self.assertEqual(added["draft"]["assigned"],1)
        self.call("POST",base+"/schedule/edit",{**change,"revision":added["draft"]["revision"],"operation":"add"},trainer,409)
        _, clientcal=self.call("GET",calendar_path,cookie=client)
        self.assertNotIn("draft",clientcal)
        self.assertEqual(clientcal["days"][0]["sessions"],[])
        publishing={**body,"revision":added["draft"]["revision"],"publicationRevision":0,"acceptIncomplete":False}
        self.call("POST",base+"/schedule/publish",publishing,client,404)
        self.call("POST",base+"/schedule/publish",publishing,outsider,404)
        self.call("POST",base+"/schedule/publish",{**publishing,"revision":draft["revision"]},trainer,409)
        _, publication=self.call("POST",base+"/schedule/publish",publishing,trainer)
        self.assertEqual(publication["publication"]["state"],"published")
        _, again=self.call("POST",base+"/schedule/publish",publishing,trainer)
        self.assertEqual(again,publication)
        _, published=self.call("GET",calendar_path,cookie=client)
        mine=published["days"][0]["sessions"][0]
        self.assertEqual(mine["start"],change["start"])
        self.assertEqual(mine["trainingType"],"personal")
        self.assertEqual(mine["partners"],[])
        self.assertEqual(set(mine),{"id","date","start","end","trainingType","partners"})
        self.assertNotIn("draft",published)
        self.assertNotIn("publication",published)
        _, unrelated=self.call("GET",calendar_path,cookie=client2)
        self.assertTrue(all(not d["sessions"] for d in unrelated["days"]))
        self.assertEqual(self.call("GET",base+"/weeks?kind=calendar",cookie=client2)[1]["items"],[])
        self.assertEqual(self.call("GET",base+"/weeks?kind=calendar",cookie=client)[1]["items"],[{"week":week}])
        self.call("GET",calendar_path,cookie=outsider,expected=404)
        self.call("POST",base+"/schedule/edit",{**body,"revision":added["draft"]["revision"],"operation":"clear"},trainer,409)
        self.call("POST",base+"/schedule/generate",{**generation,"revision":added["draft"]["revision"]},trainer,409)
        self.call("POST",base+"/calendar/exception",{"date":week,"closed":True},trainer,409)
        withdrawal={**body,"publicationRevision":publication["publication"]["revision"]}
        self.call("POST",base+"/schedule/withdraw",withdrawal,client,404)
        _, withdrawn=self.call("POST",base+"/schedule/withdraw",withdrawal,trainer)
        self.assertEqual(withdrawn["publication"]["state"],"withdrawn")
        _, repeat=self.call("POST",base+"/schedule/withdraw",withdrawal,trainer)
        self.assertEqual(withdrawn,repeat)
        self.call("POST",base+"/schedule/publish",publishing,trainer,409)
        _, after=self.call("GET",calendar_path,cookie=client)
        self.assertTrue(all(not d["sessions"] for d in after["days"]))
        self.call("POST",base+"/calendar/exception",{"date":week,"closed":True},trainer,409)
        _, conflict = self.call("GET",calendar_path,cookie=trainer)
        self.assertTrue(conflict["days"][0]["slots"])
        _, cleared=self.call("POST",base+"/schedule/edit",{**body,"revision":added["draft"]["revision"],"operation":"clear"},trainer)
        self.assertEqual(cleared["draft"]["sessions"],[])
        self.assertEqual(cleared["draft"]["assigned"],0)
        incomplete={**body,"revision":cleared["draft"]["revision"],"publicationRevision":withdrawn["publication"]["revision"],"acceptIncomplete":False}
        self.call("POST",base+"/schedule/publish",incomplete,trainer,409)
        _, empty_pub=self.call("POST",base+"/schedule/publish",{**incomplete,"acceptIncomplete":True},trainer)
        self.assertEqual(empty_pub["publishedSessions"],[])
        self.call("POST",base+"/schedule/withdraw",{**body,"publicationRevision":empty_pub["publication"]["revision"]},trainer)
        self.call("POST",base+"/calendar/exception",{"date":week,"closed":True},trainer)
        _, conflict=self.call("GET",calendar_path,cookie=trainer)
        self.assertEqual(conflict["days"][0]["slots"],[])
        self.assertEqual(conflict["days"][0]["unavailableRequests"],
                         [{**person,"start":"08:30"},{**person,"start":"09:00"}])
        # Reuse the same three actors for a real paired publication in a separate week.
        next_week=(monday+timedelta(days=7)).isoformat()
        next_body={"week":next_week}
        self.call("POST",personal,{"trainingType":"regular"},trainer)
        self.call("POST",base+"/requests/open",next_body,trainer,201)
        pair_request={**next_body,"revision":0,"noTraining":False,"selections":{next_week:["08:00","09:00"]}}
        self.call("POST",base+"/requests/submit",pair_request,client)
        self.call("POST",base+"/requests/submit",pair_request,client2)
        self.call("POST",base+"/requests/close",next_body,trainer)
        _, paired=self.call("POST",base+"/schedule/generate",{**generation,**next_body},trainer)
        self.assertEqual(paired["draft"]["assigned"],2)
        self.assertEqual(len(paired["draft"]["sessions"]),1)
        self.call("POST",base+"/schedule/publish",{**next_body,"revision":paired["draft"]["revision"],"publicationRevision":0,"acceptIncomplete":False},trainer)
        pair_calendar=base+"/calendar?week="+next_week
        _, one=self.call("GET",pair_calendar,cookie=client)
        _, two=self.call("GET",pair_calendar,cookie=client2)
        self.assertEqual(one["days"][0]["sessions"][0]["partners"],[cb["name"]])
        self.assertEqual(two["days"][0]["sessions"][0]["partners"],[ca["name"]])
        self.assertEqual(one["days"][0]["sessions"][0]["id"],two["days"][0]["sessions"][0]["id"])
        sid=one["days"][0]["sessions"][0]["id"]
        target="09:00" if one["days"][0]["sessions"][0]["start"]=="08:00" else "08:00"
        amend={**next_body,"publicationRevision":1,"sessionId":sid,"operation":"move","date":next_week,"start":target}
        self.call("POST",base+"/schedule/amend",amend,client,404)
        self.call("POST",base+"/schedule/amend",amend,outsider,404)
        self.call("POST",base+"/schedule/amend",{**amend,"start":"17:00"},trainer,409)
        _, moved=self.call("POST",base+"/schedule/amend",amend,trainer)
        self.assertEqual(moved["publication"]["revision"],2)
        self.assertEqual(moved["publishedSessions"][0]["id"],sid)
        self.assertEqual(moved["draft"]["sessions"][0]["start"],target)
        _, duplicate=self.call("POST",base+"/schedule/amend",amend,trainer)
        self.assertEqual(duplicate,moved)
        self.call("POST",base+"/schedule/amend",{**amend,"operation":"cancel"},trainer,409)
        _, moved_client=self.call("GET",pair_calendar,cookie=client2)
        self.assertEqual(moved_client["days"][0]["sessions"][0]["start"],target)
        self.assertEqual(moved_client["days"][0]["sessions"][0]["id"],sid)
        self.assertEqual(moved_client["days"][0]["sessions"][0]["previous"]["start"],one["days"][0]["sessions"][0]["start"])
        _, notices=self.call("GET","/notifications",cookie=client2)
        own_week=[n for n in notices["notifications"] if n["week"]==next_week]
        self.assertEqual([n["kind"] for n in own_week],["session_moved","schedule_published","requests_closed","requests_open"])
        self.assertEqual(own_week[0]["data"]["start"],target)
        self.assertEqual(set(own_week[0]["data"]),{"date","start","previousDate","previousStart","timezone"})
        self.assertNotIn(ca["name"],json.dumps(own_week))
        self.assertNotIn(ca["id"],json.dumps(own_week))
        _, trainer_notices=self.call("GET","/notifications",cookie=trainer)
        self.assertEqual(trainer_notices["notifications"],[])
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        _, after_block=self.call("GET",pair_calendar,cookie=client2)
        self.assertEqual(after_block["days"][0]["sessions"][0]["partners"],[])
        _,historical=self.call("GET",base+"/schedule/history?week="+next_week+"&revision=1",cookie=client2)
        self.assertEqual(historical["sessions"][0]["partners"],[])
        self.assertNotIn(ca["name"],json.dumps(historical))
        self.assertNotIn(ca["id"],json.dumps(historical))
        self.call("GET",pair_calendar,cookie=client,expected=404)
        cancel={**next_body,"publicationRevision":2,"sessionId":sid,"operation":"cancel"}
        _, cancelled=self.call("POST",base+"/schedule/amend",cancel,trainer)
        self.assertEqual(cancelled["publishedSessions"],[])
        self.assertEqual(cancelled["draft"]["sessions"],[])
        self.assertEqual(cancelled["cancelledSessions"][0]["id"],sid)
        _, repeated=self.call("POST",base+"/schedule/amend",cancel,trainer)
        self.assertEqual(cancelled,repeated)
        _, visible=self.call("GET",pair_calendar,cookie=client2)
        self.assertEqual(visible["days"][0]["sessions"],[])
        own_cancel=visible["days"][0]["cancelledSessions"][0]
        self.assertEqual(own_cancel["id"],sid)
        self.assertTrue(own_cancel["cancelled"])
        self.assertEqual(own_cancel["partners"],[])
        self.assertNotIn("members",own_cancel)
        _, notices=self.call("GET","/notifications",cookie=client2)
        self.assertEqual(notices["notifications"][0]["kind"],"session_cancelled")
        self.assertEqual(notices["notifications"][0]["data"]["start"],target)
        self.assertEqual(sum(n["kind"]=="session_cancelled" for n in notices["notifications"]),1)
        _, revoked=self.call("GET","/notifications",cookie=client)
        self.assertFalse(any(n["groupId"]==group["group"]["id"] for n in revoked["notifications"]))
        self.call("GET",pair_calendar,cookie=client,expected=404)
        self.call("GET",pair_calendar,cookie=outsider,expected=404)
        _, blocked_overlay = self.call("GET",calendar_path,cookie=trainer)
        self.assertEqual(blocked_overlay["days"][0]["unavailableRequests"],[])
        self.call("GET",query,cookie=client,expected=404)
        _, remaining = self.call("GET",query,cookie=trainer)
        self.assertEqual(len(remaining["clients"]),1)
        with db() as c:
            rows = c.execute("""SELECT week, count(*) AS n FROM td_auth.request_revisions
                WHERE group_id=%s AND account_id=%s GROUP BY week ORDER BY week""",
                (group["group"]["id"],ca["id"])).fetchall()
            self.assertEqual([(str(row["week"]), row["n"]) for row in rows],
                             [(week, 2), (next_week, 1)])

    def test_web_push_preferences_and_queue(self):
        from backend import delivery
        from backend.push_probe import key_material
        from tempfile import TemporaryDirectory
        import base64
        from cryptography.hazmat.primitives.asymmetric import ec
        from cryptography.hazmat.primitives import serialization
        trainer,_=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic push"},trainer,201)
        base="/groups/"+group["group"]["id"]
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",invite["token"]))
        _,prefs=self.call("GET","/notifications/preferences",cookie=client)
        self.assertEqual(prefs,{"chat":True,"schedule":True})
        self.call("POST","/notifications/preferences",{"chat":False,"schedule":True},client)
        key=ec.generate_private_key(ec.SECP256R1()).public_key().public_bytes(serialization.Encoding.X962,serialization.PublicFormat.UncompressedPoint)
        b64=lambda x:base64.urlsafe_b64encode(x).decode().rstrip("=")
        sub={"endpoint":"https://fcm.googleapis.com/fcm/send/"+uuid4().hex,
             "keys":{"p256dh":b64(key),"auth":b64(b"0"*16)}}
        self.call("POST","/notifications/web-push",{"enabled":True,"subscription":sub},client,403,origin="https://invalid.example")
        self.call("POST","/notifications/web-push",{"enabled":True,"subscription":{**sub,"endpoint":"https://example.test/invalid"}},client,400)
        self.call("POST","/notifications/web-push",{"enabled":True,"subscription":sub},client)
        self.call("POST",base+"/chat/send",{"text":"Muted synthetic","clientId":str(uuid4())},trainer)
        with db() as c:
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.web_push_jobs WHERE endpoint=%s",(sub["endpoint"],)).fetchone()["n"],0)
        self.call("POST","/notifications/preferences",{"chat":True,"schedule":False},client)
        body={"text":"Synthetic push","clientId":str(uuid4())}
        self.call("POST",base+"/chat/send",body,trainer)
        self.call("POST",base+"/chat/send",body,trainer)
        with db() as c:
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.web_push_jobs WHERE endpoint=%s",(sub["endpoint"],)).fetchone()["n"],1)
        _,history=self.call("GET",base+"/chat",cookie=client)
        self.call("POST",base+"/chat/read",{"id":history["messages"][-1]["id"]},client)
        calls=[];jobs=[]
        self.assertTrue(delivery.process_one(lambda subscription,kind,id:(calls.append((subscription,kind)),jobs.append(id),201)[2]))
        preview_path="/notifications/chat-preview"
        self.call("POST",preview_path,{"job":jobs[0]},trainer,404)
        _,preview=self.call("POST",preview_path,{"job":jobs[0]},client)
        self.assertEqual(preview,{"title":history["messages"][-1]["author"],"body":"Synthetic push"})
        self.assertEqual(calls,[(sub,"chat_message")])
        self.call("POST","/notifications/web-push/test",{},client,202)
        self.call("POST","/logout",{},client)
        with db() as c:
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.web_push_devices WHERE endpoint=%s",(sub["endpoint"],)).fetchone()["n"],0)
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.web_push_jobs WHERE endpoint=%s",(sub["endpoint"],)).fetchone()["n"],0)

    def test_android_push_registration_delivery_and_revocation(self):
        from backend import android_delivery as fcm
        trainer,_=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic Android push"},trainer,201)
        base="/groups/"+group["group"]["id"]
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        data=self.registration("client",invite["token"])
        client,ca=self.register(data)
        status,_,login=request("POST","/api/native/v1/login",{"email":data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        token=login["accessToken"]
        route="/api/native/v1/notifications/android-push"
        def native(method,suffix="",body=None,expected=200):
            status,headers,result=request(method,route+suffix,body,origin=None,bearer=token)
            self.assertEqual(status,expected,result)
            self.assertEqual(headers.get(b"cache-control"),b"no-store")
            return result
        registration="synthetic-fcm:"+uuid4().hex
        body={"enabled":True,"registrationToken":registration}
        with patch.object(fcm,"config",return_value=None):
            self.assertFalse(native("GET")["configured"])
            native("POST",body=body,expected=503)
        public={"projectId":"synthetic-fcm","senderId":"123456789","appId":"1:123456789:android:12345678","apiKey":"synthetic-public-key"}
        with patch.object(fcm,"config",return_value=(public,object())):
            self.assertEqual(native("GET")["config"],public)
            native("POST",body={"enabled":True,"registrationToken":"bad"},expected=400)
            self.call("POST","/notifications/preferences",{"chat":False,"schedule":True},client)
            registered=native("POST",body=body)
            self.assertEqual(native("POST",body=body),registered)
            self.assertEqual(native("GET")["binding"],registered["binding"])
            self.call("POST",base+"/chat/send",{"text":"Muted synthetic","clientId":str(uuid4())},trainer)
            with db() as c:
                self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.android_push_jobs WHERE registration_token=%s",(registration,)).fetchone()["n"],0)
            self.call("POST","/notifications/preferences",{"chat":True,"schedule":True},client)
            msg={"text":"Synthetic native push","clientId":str(uuid4())}
            self.call("POST",base+"/chat/send",msg,trainer)
            self.call("POST",base+"/chat/send",msg,trainer)
            with db() as c:
                self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.android_push_jobs WHERE registration_token=%s",(registration,)).fetchone()["n"],1)
            sent=[];jobs=[]
            self.assertTrue(fcm.process_one(lambda reg,binding,kind,job:(sent.append((reg,str(binding),kind)),jobs.append(job),(200,False))[2]))
            _,history=self.call("GET",base+"/chat",cookie=trainer)
            mid=str(history["messages"][-1]["id"])
            self.assertEqual(history["receipts"][mid],"sent")
            status,_,preview=request("POST","/api/native/v1/notifications/chat-preview",{"job":jobs[0]},origin=None,bearer=token)
            self.assertEqual(status,200)
            self.assertEqual(preview["body"],msg["text"])
            _,history=self.call("GET",base+"/chat",cookie=trainer)
            self.assertEqual(history["receipts"][mid],"delivered")
            self.assertEqual(sent,[(registration,registered["binding"],"chat_message")])
            native("POST","/test",{},202)
            status,_,_=request("POST","/api/native/v1/logout",{},origin=None,bearer=token)
            self.assertEqual(status,200)
            with db() as c:
                self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.android_push_devices WHERE registration_token=%s",(registration,)).fetchone()["n"],0)
                self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.android_push_jobs WHERE registration_token=%s",(registration,)).fetchone()["n"],0)

    def test_isolated_trainer_support(self):
        from backend.owner import COOKIE,ROUNDS,totp
        import base64,hashlib,time
        from backend import support_push
        from psycopg.types.json import Jsonb
        trainer_data=self.registration("trainer")
        trainer,ta=self.register(trainer_data)
        outsider,oa=self.register(self.registration("trainer"))
        status,_,native=request("POST","/api/native/v1/login",{"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        endpoint="https://synthetic.example.test/"+str(uuid4())
        unrelated="https://synthetic.example.test/"+str(uuid4())
        registration="synthetic-"+str(uuid4())
        binding=uuid4()
        with db() as c:
            c.execute("INSERT INTO td_auth.web_push_devices(endpoint,session_hash,account_id,subscription) VALUES (%s,%s,%s,%s)",(endpoint,accounts.digest(trainer),ta["id"],Jsonb({"synthetic":True})))
            c.execute("INSERT INTO td_auth.web_push_devices(endpoint,session_hash,account_id,subscription) VALUES (%s,%s,%s,%s)",(unrelated,accounts.digest(outsider),oa["id"],Jsonb({})))
            c.execute("INSERT INTO td_auth.android_push_devices(registration_token,session_hash,account_id,binding) VALUES (%s,%s,%s,%s)",(registration,accounts.digest(native["accessToken"]),ta["id"],binding))
        _,created=self.call("POST","/groups",{"name":"Synthetic support group"},trainer,201)
        _,inv=self.call("POST","/groups/"+created["group"]["id"]+"/invitations",{},trainer,201)
        client,_=self.register(self.registration("client",inv["token"]))
        tid=str(uuid4());path="/support/"+tid
        body={"id":tid,"category":"application","body":"Synthetic technical issue","privacyConfirmed":True}
        self.call("GET","/support",cookie=client,expected=404)
        self.call("POST","/support",{**body,"privacyConfirmed":False},trainer,400)
        self.call("POST","/support",{**body,"diagnostics":{"platform":"web","version":"0.0.42","issue":"network","token":"forbidden"}},trainer,400)
        body["diagnostics"]={"platform":"web","version":"0.0.42","issue":"network"}
        _,one=self.call("POST","/support",body,trainer)
        self.assertEqual(one["diagnostics"],body["diagnostics"])
        _,same=self.call("POST","/support",body,trainer);self.assertEqual(one,same)
        _,unread=self.call("GET","/support-unread",cookie=trainer);self.assertEqual(unread["unread"],0)
        self.assertNotIn("accountId",one["ticket"])
        self.call("GET",path,cookie=outsider,expected=404)
        self.call("GET",path,cookie=client,expected=404)
        event={"operationId":str(uuid4()),"revision":1,"action":"message","body":"Synthetic follow-up","status":None,"privacyConfirmed":True}
        self.call("POST",path,event,outsider,404)
        self.call("POST",path,{**event,"action":"status","body":"","status":"closed"},trainer,403)
        _,two=self.call("POST",path,event,trainer)
        _,repeat=self.call("POST",path,event,trainer);self.assertEqual(two,repeat)
        self.call("POST",path,{**event,"operationId":str(uuid4())},trainer,409)
        with db() as c:
            for platform in ("web","android"):
                self.assertEqual(c.execute(f"SELECT count(*) AS n FROM td_auth.support_{platform}_push_jobs WHERE ticket_id=%s",(tid,)).fetchone()["n"],0)
        password="synthetic-support-passphrase"
        key=b"synthetic-owner-key!";salt=b"synthetic-salt!!"
        encoded=salt.hex()+":"+hashlib.pbkdf2_hmac("sha256",password.encode(),salt,ROUNDS).hex()
        with patch.dict(os.environ,{"TRENDAY_OWNER_PASSWORD_HASH":encoded,"TRENDAY_OWNER_TOTP_SECRET":base64.b32encode(key).decode()}):
            with db() as c:
                c.execute("DELETE FROM td_auth.rate_limits WHERE bucket='owner-login:global'")
                c.execute("DELETE FROM td_auth.owner_totp");c.execute("DELETE FROM td_auth.owner_sessions")
            code=totp(key,int(time.time())//30)
            status,headers,_=request("POST","/api/owner/login",{"password":password,"code":code})
            self.assertEqual(status,200)
            cookies=SimpleCookie();cookies.load(headers[b"set-cookie"].decode());token=cookies[COOKIE].value
            with patch.object(accounts,"COOKIE",COOKIE):
                status,_,result=request("GET","/api/owner"+path,cookie=token)
                self.assertEqual(status,200);self.assertEqual(result["ticket"]["accountId"],ta["id"])
                self.assertEqual(result["diagnostics"],body["diagnostics"])
                status,_,before=request("GET","/api/owner/support-unread",cookie=token);self.assertEqual(status,200);self.assertGreaterEqual(before["unread"],2)
                status,_,after=request("POST","/api/owner"+path+"/seen",{"revision":2},cookie=token);self.assertEqual(status,200);self.assertEqual(after["unread"],before["unread"]-2)
                answer={**event,"operationId":str(uuid4()),"revision":2,"body":"Synthetic reply"}
                status,_,result=request("POST","/api/owner"+path,answer,cookie=token)
                self.assertEqual(status,200);self.assertEqual(result["events"][-1]["actor"],"owner")
                self.assertEqual(request("POST","/api/owner"+path,answer,cookie=token)[0],200)
                status,_,result=request("POST","/api/owner"+path,{**event,"operationId":str(uuid4()),"revision":3,"action":"status","body":"","status":"closed"},cookie=token)
                self.assertEqual(status,200);self.assertEqual(result["ticket"]["status"],"closed")
        _,closed=self.call("GET",path,cookie=trainer)
        self.assertEqual(closed["ticket"]["status"],"closed")
        _,unread=self.call("GET","/support-unread",cookie=trainer);self.assertEqual(unread["unread"],2)
        self.call("POST",path+"/seen",{"revision":4},outsider,404)
        self.call("POST",path+"/seen",{"revision":5},trainer,409)
        with db() as c:
            web=c.execute("SELECT endpoint,revision FROM td_auth.support_web_push_jobs WHERE ticket_id=%s ORDER BY revision",(tid,)).fetchall()
            android=c.execute("SELECT registration_token,revision FROM td_auth.support_android_push_jobs WHERE ticket_id=%s ORDER BY revision",(tid,)).fetchall()
            self.assertEqual(web,[{"endpoint":endpoint,"revision":3},{"endpoint":endpoint,"revision":4}])
            self.assertEqual(android,[{"registration_token":registration,"revision":3},{"registration_token":registration,"revision":4}])
        _,seen=self.call("POST",path+"/seen",{"revision":3},trainer);self.assertEqual(seen["unread"],1)
        web_calls=[];android_calls=[]
        self.assertTrue(support_push.process_one("web",lambda sub,kind,job:(web_calls.append((sub,kind,job)),201)[1]))
        self.assertTrue(support_push.process_one("android",lambda reg,b,kind,job:(android_calls.append((reg,b,kind,job)),(200,False))[1]))
        self.assertEqual(web_calls[0][:2],({"synthetic":True},"support_update"))
        self.assertEqual(android_calls[0][:3],(registration,binding,"support_update"))
        with db() as c:
            for platform in ("web","android"):
                sent=c.execute(f"SELECT revision FROM td_auth.support_{platform}_push_jobs WHERE ticket_id=%s AND finished_at IS NOT NULL",(tid,)).fetchall()
                self.assertEqual(sent,[{"revision":4}])
        _,seen=self.call("POST",path+"/seen",{"revision":4},trainer);self.assertEqual(seen["unread"],0)
        self.assertFalse(support_push.process_one("web",lambda *args:self.fail("Read support event must not be sent")))
        self.assertFalse(support_push.process_one("android",lambda *args:self.fail("Read support event must not be sent")))
        self.call("POST",path,{**event,"operationId":str(uuid4()),"revision":4},trainer,409)
        self.call("POST","/logout",{},trainer)
        self.assertEqual(request("POST","/api/native/v1/logout",{},origin=None,bearer=native["accessToken"])[0],200)
        with db() as c:
            for platform in ("web","android"):
                self.assertEqual(c.execute(f"SELECT count(*) AS n FROM td_auth.support_{platform}_push_jobs WHERE ticket_id=%s",(tid,)).fetchone()["n"],0)

    def test_platform_announcements_owner_only_and_shared_read(self):
        import base64,hashlib,time
        from backend.owner import COOKIE,ROUNDS,totp
        trainer_data=self.registration("trainer")
        trainer,_=self.register(trainer_data)
        _,g=self.call("POST","/groups",{"name":"Synthetic announcements"},trainer,201)
        _,invite=self.call("POST","/groups/"+g["group"]["id"]+"/invitations",{},trainer,201)
        client,_=self.register(self.registration("client",invite["token"]))
        status,_,native=request("POST","/api/native/v1/login",{"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        aid=str(uuid4())
        body={"id":aid,"title":"Synthetic maintenance","body":"<test>","privacyConfirmed":True}
        self.call("GET","/announcements",expected=401)
        self.assertEqual(request("POST","/api/accounts/announcements",body,cookie=trainer)[0],405)
        password="synthetic-announcement-passphrase"
        key=b"synthetic-owner-key!";salt=b"synthetic-salt!!"
        encoded=salt.hex()+":"+hashlib.pbkdf2_hmac("sha256",password.encode(),salt,ROUNDS).hex()
        with patch.dict(os.environ,{"TRENDAY_OWNER_PASSWORD_HASH":encoded,"TRENDAY_OWNER_TOTP_SECRET":base64.b32encode(key).decode()}):
            with db() as c:
                c.execute("DELETE FROM td_auth.rate_limits WHERE bucket IN ('owner-login:global','owner-announcements:global')")
                c.execute("DELETE FROM td_auth.owner_totp");c.execute("DELETE FROM td_auth.owner_sessions")
            self.assertEqual(request("POST","/api/owner/announcements",body,cookie=trainer)[0],401)
            status,headers,_=request("POST","/api/owner/login",{"password":password,"code":totp(key,int(time.time())//30)})
            self.assertEqual(status,200)
            cookies=SimpleCookie();cookies.load(headers[b"set-cookie"].decode());token=cookies[COOKIE].value
            with patch.object(accounts,"COOKIE",COOKIE):
                def owner_call(method,path,body=None,expected=200,**kw):
                    status,headers,result=request(method,"/api/owner"+path,body,cookie=token,**kw)
                    self.assertEqual(status,expected,result)
                    if expected==200:self.assertEqual(headers.get(b"cache-control"),b"no-store")
                    return result
                owner_call("POST","/announcements",body,403,origin="https://evil.example")
                owner_call("POST","/announcements",{**body,"privacyConfirmed":False},400)
                owner_call("POST","/announcements",{**body,"groupId":g["group"]["id"]},400)
                created=owner_call("POST","/announcements",body)
                self.assertEqual(owner_call("POST","/announcements",body),created)
                owner_call("POST","/announcements",{**body,"title":"Different"},409)
            _,a=self.call("GET","/announcements",cookie=trainer)
            _,b=self.call("GET","/announcements",cookie=client)
            self.assertEqual(a,b)
            row=next(x for x in a["announcements"] if x["id"]==aid)
            self.assertEqual(set(row),{"id","title","body","createdAt"})
            self.assertEqual(row["body"],"<test>")
            status,_,n=request("GET","/api/native/v1/announcements",bearer=native["accessToken"],origin=None)
            self.assertEqual(status,200);self.assertEqual(n,a)
            with patch.object(accounts,"COOKIE",COOKIE):
                removed=owner_call("POST","/announcements/"+aid+"/withdraw",{})
                self.assertEqual(owner_call("POST","/announcements/"+aid+"/withdraw",{}),removed)
                self.assertIsNotNone(removed["announcement"]["withdrawnAt"])
                history=owner_call("GET","/announcements")
                self.assertIn(removed["announcement"],history["announcements"])
            _,after=self.call("GET","/announcements",cookie=client)
            self.assertNotIn(aid,[x["id"] for x in after["announcements"]])

    def test_owner_separate_two_factor_and_minimal_overview(self):
        import base64,hashlib,time
        from backend.owner import COOKIE,ROUNDS,totp
        from backend import owner
        from datetime import datetime,timezone
        trainer_data=self.registration("trainer")
        trainer,a=self.register(trainer_data)
        _,created=self.call("POST","/groups",{"name":"Synthetic owner access"},trainer,201)
        gid=created["group"]["id"]
        status,_,native=request("POST","/api/native/v1/login",{"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        from psycopg.types.json import Jsonb
        endpoint="https://synthetic.example.test/"+str(uuid4())
        registration="synthetic-"+str(uuid4())
        with db() as c:
            c.execute("INSERT INTO td_auth.web_push_devices(endpoint,session_hash,account_id,subscription) VALUES (%s,%s,%s,%s)",(endpoint,accounts.digest(trainer),a["id"],Jsonb({})))
            c.execute("INSERT INTO td_auth.android_push_devices(registration_token,session_hash,account_id,binding) VALUES (%s,%s,%s,%s)",(registration,accounts.digest(native["accessToken"]),a["id"],uuid4()))
            c.execute("INSERT INTO td_auth.web_push_jobs(endpoint) VALUES (%s)",(endpoint,))
            c.execute("INSERT INTO td_auth.android_push_jobs(registration_token) VALUES (%s)",(registration,))
        # Explicit synthetic credentials exist only in this test's patched environment.
        password="synthetic-owner-only-passphrase"
        key=b"synthetic-owner-key!"
        salt=b"synthetic-salt!!"
        encoded=salt.hex()+":"+hashlib.pbkdf2_hmac("sha256",password.encode(),salt,ROUNDS).hex()
        secret=base64.b32encode(key).decode()
        with patch.dict(os.environ,{"TRENDAY_OWNER_PASSWORD_HASH":"","TRENDAY_OWNER_TOTP_SECRET":""}):
            self.assertEqual(request("GET","/api/owner/overview",cookie=trainer)[0],503)
        with patch.dict(os.environ,{"TRENDAY_OWNER_PASSWORD_HASH":encoded,"TRENDAY_OWNER_TOTP_SECRET":secret}):
            with db() as c:
                c.execute("DELETE FROM td_auth.rate_limits WHERE bucket='owner-login:global'")
                c.execute("DELETE FROM td_auth.owner_totp")
                c.execute("DELETE FROM td_auth.owner_sessions")
            code=totp(key,int(time.time())//30)
            body={"password":password,"code":code}
            self.assertEqual(request("GET","/api/owner/overview",cookie=trainer)[0],401)
            self.assertEqual(request("POST","/api/owner/login",body,origin="https://evil.example")[0],403)
            self.assertEqual(request("POST","/api/owner/login",{**body,"password":"wrong-synthetic-password"})[0],401)
            status,headers,_=request("POST","/api/owner/login",body)
            self.assertEqual(status,200)
            cookies=SimpleCookie();cookies.load(headers[b"set-cookie"].decode());token=cookies[COOKIE].value
            self.assertTrue(cookies[COOKIE]["httponly"]);self.assertTrue(cookies[COOKIE]["secure"])
            self.assertEqual(cookies[COOKIE]["path"],"/api/owner/")
            self.assertEqual(request("POST","/api/owner/login",body)[0],401)
            self.assertEqual(request("GET","/api/accounts/me",cookie=token)[0],401)
            # Test helper supports one cookie name; use a temporary name override only for constructing requests.
            with patch.object(accounts,"COOKIE",COOKIE):
                status,h,data=request("GET","/api/owner/overview",cookie=token)
                self.assertEqual(status,200);self.assertEqual(h[b"cache-control"],b"no-store")
                self.assertEqual(set(data),{"version","api","database","counts","pushDeliveryVerified","backupStatus","sessionExpiresIn"})
                status,_,page=request("GET","/api/owner/accounts",cookie=token)
                self.assertEqual(status,200)
                self.assertTrue(all(set(r)=={"id","type","createdAt","blocked","accessRevision"} for r in page["accounts"]))
                block={"accountId":a["id"],"operationId":str(uuid4()),"revision":0,"blocked":True,"reason":"security"}
                self.assertEqual(request("POST","/api/owner/accounts/access",block,cookie=trainer)[0],401)
                self.assertEqual(request("POST","/api/owner/accounts/access",block,cookie=token,origin="https://evil.example")[0],403)
                status,_,result=request("POST","/api/owner/accounts/access",block,cookie=token)
                self.assertEqual(status,200,result);self.assertEqual(result["accessRevision"],1)
                status,_,replay=request("POST","/api/owner/accounts/access",block,cookie=token)
                self.assertEqual(status,200);self.assertTrue(replay["replayed"])
                self.assertEqual(request("POST","/api/owner/accounts/access",{**block,"operationId":str(uuid4()),"blocked":False},cookie=token)[0],409)
                with db() as c:
                    self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.sessions WHERE account_id=%s",(a["id"],)).fetchone()["n"],0)
                    self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.native_sessions WHERE account_id=%s",(a["id"],)).fetchone()["n"],0)
                    self.assertTrue(c.execute("SELECT 1 FROM td_auth.memberships WHERE group_id=%s AND account_id=%s",(gid,a["id"])).fetchone())
                    self.assertIsNone(c.execute("SELECT 1 FROM td_auth.web_push_devices WHERE endpoint=%s",(endpoint,)).fetchone())
                    self.assertIsNone(c.execute("SELECT 1 FROM td_auth.android_push_devices WHERE registration_token=%s",(registration,)).fetchone())
                    self.assertIsNone(c.execute("SELECT 1 FROM td_auth.web_push_jobs WHERE endpoint=%s",(endpoint,)).fetchone())
                    self.assertIsNone(c.execute("SELECT 1 FROM td_auth.android_push_jobs WHERE registration_token=%s",(registration,)).fetchone())
                self.assertEqual(request("GET","/api/accounts/me",cookie=trainer)[0],401)
                self.assertEqual(request("GET","/api/native/v1/me",bearer=native["accessToken"],origin=None)[0],401)
                login={"email":trainer_data["email"],"password":PASSWORD}
                self.assertEqual(request("POST","/api/native/v1/login",login,origin=None)[0],401)
                self.assertEqual(request("POST","/api/accounts/login",login)[0],401)
                restore={**block,"operationId":str(uuid4()),"revision":1,"blocked":False,"reason":"administrative"}
                self.assertEqual(request("POST","/api/owner/accounts/access",restore,cookie=token)[0],200)
                status,_,history=request("GET","/api/owner/accounts/"+a["id"]+"/access-history",cookie=token)
                self.assertEqual(status,200);self.assertEqual([x["blocked"] for x in history["events"]],[False,True])
                self.assertEqual(request("GET","/api/native/v1/me",bearer=native["accessToken"],origin=None)[0],401)
                self.assertEqual(request("POST","/api/native/v1/login",login,origin=None)[0],200)
                self.assertEqual(request("POST","/api/accounts/login",login)[0],200)
                self.assertEqual(request("GET","/api/accounts/me",cookie=trainer)[0],401)
                self.assertEqual(request("POST","/api/owner/logout",{},cookie=token,origin="https://evil.example")[0],403)
                self.assertEqual(request("POST","/api/owner/logout",{},cookie=token)[0],200)
                self.assertEqual(request("GET","/api/owner/overview",cookie=token)[0],401)

    def test_measurements_and_workload_progress_privacy(self):
        from datetime import date,timedelta
        trainer,_=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic progress"},trainer,201)
        base="/groups/"+created["group"]["id"]
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        other,oa=self.register(self.registration("client",inv["token"]))
        path=base+"/progress"
        _,initial=self.call("GET",path+"?clientId="+ca["id"],cookie=trainer)
        day=initial["today"];prev=(date.fromisoformat(day)-timedelta(days=1)).isoformat()
        future=(date.fromisoformat(day)+timedelta(days=1)).isoformat()
        body={"clientId":ca["id"],"date":day,"revision":0,"values":{"weight":70.2,"waist":80}}
        self.call("POST",path,body,client,404)
        self.call("POST",path,body,outsider,404)
        self.call("GET",path+"?clientId="+oa["id"],cookie=client,expected=404)
        self.call("POST",path,{**body,"date":future},trainer,400)
        for values in ({"weight":0},{"waist":80.123},{"weight":True},{"unknown":1}):
            self.call("POST",path,{**body,"values":values},trainer,400)
        self.call("POST",path,{**body,"date":prev,"values":{"weight":71.1}},trainer)
        _,one=self.call("POST",path,body,trainer)
        self.assertEqual(one["revision"],1)
        _,same=self.call("POST",path,body,trainer);self.assertEqual(one,same)
        self.call("POST",path,{**body,"values":{"weight":72}},trainer,409)
        _,fixed=self.call("POST",path,{**body,"revision":1,"values":{"weight":70.1}},trainer)
        self.assertEqual(fixed["values"],{"weight":70.1})
        self.assertEqual(len(fixed["measurements"]),2)
        pp=base+"/programs"
        for d,load in ((prev,12),(day,14)):
            plan={"exerciseId":"base:barbell-squat","exerciseRevision":0,"sets":3,"amount":10,"load":100,"note":""}
            payload={"action":"plan","clientId":ca["id"],"date":d,"revision":0,"rows":[plan,plan]}
            self.call("POST",pp,payload,trainer)
            self.call("POST",pp,{**payload,"action":"actual","revision":1,"rows":[{"sets":2,"amount":8,"load":load,"note":""},{"sets":1,"amount":5,"load":load-1,"note":""}]},trainer)
        _,mine=self.call("GET",path,cookie=client)
        self.assertEqual(mine["workloads"][0]["points"],[{"date":prev,"value":12},{"date":day,"value":14}])
        _,theirs=self.call("GET",path,cookie=other)
        self.assertEqual(theirs["measurements"],[]);self.assertEqual(theirs["workloads"],[])
        with db() as c:
            rows=c.execute("SELECT revision,values_json FROM td_auth.measurement_revisions WHERE group_id=%s AND day=%s ORDER BY revision",(created["group"]["id"],date.fromisoformat(day))).fetchall()
            self.assertEqual(len(rows),2);self.assertEqual(rows[0]["values_json"]["weight"],70.2)

    def check_training_template_snapshot_and_access(self,base,trainer,outsider,client,ca):
        path=base+"/training-templates"
        row={"exerciseId":"base:bench-press","exerciseRevision":0,"sets":3,"amount":12,"load":20,"rest":90,"note":"Test"}
        item={"id":str(uuid4()),"revision":0,"title":"Test day","archived":False,"rows":[row]}
        for denied in (client,outsider):
            self.call("GET",path,cookie=denied,expected=404)
            self.call("POST",path,item,denied,404)
        for rest in (-1,True,3601):
            self.call("POST",path,{**item,"rows":[{**row,"rest":rest}]},trainer,400)
        _,saved=self.call("POST",path,item,trainer)
        self.assertEqual(self.call("POST",path,item,trainer)[1],saved)
        self.call("POST",path,{**item,"title":"Stale"},trainer,409)
        program=base+"/programs"
        day=self.call("GET",program,cookie=client)[1]["today"]
        copy={"action":"plan","date":day,"title":item["title"],"clientId":ca["id"],"revision":0,"rows":[{**row,"load":15}]}
        self.call("POST",program,copy,trainer)
        self.assertEqual(self.call("GET",path,cookie=trainer)[1]["templates"][0]["plan"][0]["load"],20)
        self.call("POST",path,{**item,"title":"Edited","revision":1,"archived":True},trainer)
        _,mine=self.call("GET",program,cookie=client)
        self.assertEqual(mine["title"],"Test day")
        self.assertNotIn("templates",mine)
        self.assertEqual((mine["plan"][0]["load"],mine["plan"][0]["rest"]),(15,90))
        copy.pop("title")
        self.call("POST",program,{**copy,"action":"actual","revision":1,"rows":[{"sets":3,"amount":10,"load":15,"note":""}]},client)

    def test_individual_training_program_and_actual(self):
        trainer,_=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic program"},trainer,201)
        gid=created["group"]["id"];base="/groups/"+gid
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        other,oa=self.register(self.registration("client",inv["token"]))
        path=base+"/programs"
        _,empty=self.call("GET",path+"?clientId="+ca["id"],cookie=trainer)
        day=empty["today"];eid=str(uuid4())
        exercise={"id":eid,"revision":0,"name":"Synthetic row","category":"back","unit":"kg","archived":False}
        self.call("POST",base+"/exercises",exercise,trainer)
        planned={"exerciseId":eid,"exerciseRevision":1,"sets":3,"amount":12,"load":20,"note":"Synthetic plan"}
        body={"action":"plan","clientId":ca["id"],"date":day,"revision":0,"rows":[planned]}
        self.call("POST",path,body,client,404)
        self.call("POST",path,body,outsider,404)
        self.call("GET",path+"?clientId="+oa["id"],cookie=client,expected=404)
        self.call("POST",path,{**body,"rows":[{**planned,"sets":0}]},trainer,400)
        _,one=self.call("POST",path,body,trainer)
        self.assertEqual(one["plan"][0]["name"],"Synthetic row")
        index=base+"/workouts?month="+day[:7]
        _,coach_index=self.call("GET",index,cookie=trainer)
        self.assertEqual({r["clientId"] for r in coach_index["clients"]},{ca["id"],oa["id"]})
        self.assertEqual(coach_index["days"][day][0]["clientId"],ca["id"])
        self.assertFalse(coach_index["days"][day][0]["completed"])
        _,mine_index=self.call("GET",index,cookie=client)
        self.assertEqual(mine_index["clients"],[])
        self.assertEqual(mine_index["days"],coach_index["days"])
        self.assertEqual(self.call("GET",index,cookie=other)[1]["days"],{})
        self.call("GET",index,cookie=outsider,expected=404)
        _,same=self.call("POST",path,body,trainer);self.assertEqual(one,same)
        self.call("POST",base+"/exercises",{**exercise,"revision":1,"name":"Renamed row","archived":True},trainer)
        _,mine=self.call("GET",path,cookie=client)
        self.assertEqual(mine["plan"],one["plan"]);self.assertEqual(mine["exercises"],[])
        _,theirs=self.call("GET",path,cookie=other);self.assertEqual(theirs["plan"],[])
        actual={"action":"actual","clientId":ca["id"],"date":day,"revision":1,
            "rows":[{"sets":2,"amount":10,"load":18.5,"note":"Synthetic actual"}]}
        _,two=self.call("POST",path,actual,trainer)
        self.assertEqual(two["plan"],one["plan"]);self.assertEqual(two["actual"][0]["load"],18.5)
        self.call("POST",path,{**body,"revision":2,"rows":[{**planned,"sets":4}]},trainer,409)
        self.call("POST",path,{**actual,"rows":[{"sets":1,"amount":8,"load":18,"note":""}]},trainer,409)
        _,fixed=self.call("POST",path,{**actual,"revision":2,"rows":[{"sets":0,"amount":0,"load":None,"note":""}]},trainer)
        self.assertEqual(fixed["actual"][0]["sets"],0)
        _,payment=self.call("GET",base+"/payments",cookie=client)
        self.assertEqual(payment["usedUnits"],0)
        self.assertEqual(payment["presentCount"],0)
        with db() as c:
            history=c.execute("SELECT revision,plan,actual FROM td_auth.program_revisions WHERE group_id=%s ORDER BY revision",(gid,)).fetchall()
            self.assertEqual(len(history),3);self.assertIsNone(history[0]["actual"])
        start={**actual,"action":"start","revision":3,"rows":[]}
        _,started=self.call("POST",path,start,client)
        self.assertTrue(started["startedAt"])
        self.assertIsNone(started["finishedAt"])
        self.call("POST",path,{**start,"clientId":oa["id"]},client,404)
        details=[{"amount":10,"load":18.5},{"amount":8,"load":22}]
        finish={**actual,"action":"finish","revision":4,"rows":[{"sets":2,"amount":10,"load":22,"note":"","setDetails":details}]}
        _,finished=self.call("POST",path,finish,client)
        self.assertEqual(finished["actual"][0]["setDetails"],details)
        self.assertEqual(finished["plan"],one["plan"])
        self.assertTrue(finished["finishedAt"])
        self.assertTrue(self.call("GET",index,cookie=trainer)[1]["days"][day][0]["completed"])
        self.assertTrue(self.call("GET",index,cookie=client)[1]["days"][day][0]["completed"])
        self.assertEqual(self.call("GET",path+"?clientId="+ca["id"],cookie=trainer)[1]["actual"],finished["actual"])
        self.call("POST",path,{**finish,"rows":[{"sets":0,"amount":0,"load":None,"note":"","setDetails":[]}]},trainer,409)
        self.call("POST",path,{**finish,"revision":5,"rows":[{"sets":1,"amount":10,"load":22,"note":"","setDetails":[{"amount":10,"load":-1}]}]},trainer,400)
        self.call("POST",path,{**finish,"revision":5,"clientId":oa["id"]},client,404)
        self.assertEqual(self.call("GET",base+"/payments",cookie=client)[1]["usedUnits"],0)


        with self.subTest("trainer template and independent client snapshot"):
            self.check_training_template_snapshot_and_access(base,trainer,outsider,other,oa)

    def test_exercise_catalogue_revision_and_isolation(self):
        trainer_data=self.registration("trainer")
        trainer,_=self.register(trainer_data)
        other,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic exercise catalogue"},trainer,201)
        gid=created["group"]["id"];base="/groups/"+gid
        _,group2=self.call("POST","/groups",{"name":"Other synthetic catalogue"},other,201)
        path=base+"/exercises";path2="/groups/"+group2["group"]["id"]+"/exercises"
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,_=self.register(self.registration("client",inv["token"]))
        _,initial=self.call("GET",path,cookie=trainer)
        self.assertGreaterEqual(len(initial["exercises"]),40)
        self.assertTrue(all(not i["custom"] for i in initial["exercises"]))
        self.call("GET",path,cookie=client,expected=404)
        self.call("GET",path,cookie=other,expected=404)
        eid=str(uuid4())
        body={"id":eid,"revision":0,"name":"Synthetic custom movement","category":"other","unit":"machine","archived":False}
        self.call("POST",path,body,client,404)
        self.call("POST",path,body,other,404)
        self.call("POST",path,body,trainer,403,origin="https://evil.example")
        self.call("POST",path,{**body,"unit":"unknown"},trainer,400)
        self.call("POST",path,{**body,"id":"base:unknown"},trainer,400)
        base_edit={"id":"base:squat","revision":0,"name":"Synthetic renamed squat","category":"legs","unit":"bodyweight","archived":False}
        self.call("POST",path,base_edit,client,404)
        self.call("POST",path,base_edit,other,404)
        _,changed=self.call("POST",path,base_edit,trainer)
        edited=next(i for i in changed["exercises"] if i["id"]=="base:squat")
        self.assertEqual((edited["name"],edited["revision"],edited["custom"]),(base_edit["name"],1,False))
        self.call("POST",path,{**base_edit,"name":"A stale edit"},trainer,409)
        _,hidden=self.call("POST",path,{**base_edit,"revision":1,"archived":True},trainer)
        self.assertTrue(next(i for i in hidden["exercises"] if i["id"]=="base:squat")["archived"])
        _,restored=self.call("POST",path,{**base_edit,"revision":2,"archived":False},trainer)
        self.assertFalse(next(i for i in restored["exercises"] if i["id"]=="base:squat")["archived"])
        _,untouched=self.call("GET",path2,cookie=other)
        self.assertEqual(next(i for i in untouched["exercises"] if i["id"]=="base:squat")["revision"],0)
        # Old snapshots must remain readable after renaming an original exercise.
        from backend.programs import clean_plan
        original={"exerciseId":"base:squat","exerciseRevision":0,"sets":3,"amount":10,"load":None,"note":""}
        with db() as c:
            old=clean_plan(c,gid,[original],[{**original,"name":"Приседания","unit":"bodyweight"}])
            new=clean_plan(c,gid,[{**original,"exerciseRevision":3}],[])
        self.assertEqual(old[0]["name"],"Приседания")
        self.assertEqual(new[0]["name"],base_edit["name"])
        _,one=self.call("POST",path,body,trainer)
        custom=next(i for i in one["exercises"] if i["id"]==eid)
        self.assertEqual(custom["revision"],1)
        _,same=self.call("POST",path,body,trainer);self.assertEqual(one,same)
        self.call("POST",path,{**body,"id":str(uuid4()),"name":" synthetic CUSTOM movement "},trainer,409)
        self.call("POST",path,{**body,"name":"Other name"},trainer,409)
        _,isolated=self.call("GET",path2,cookie=other)
        self.assertNotIn(eid,json.dumps(isolated))
        status,_,login=request("POST","/api/native/v1/login",{"email":trainer_data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200,login)
        status,_,two=request("POST","/api/native/v1"+path,{**body,"revision":1,"name":"Renamed synthetic movement"},bearer=login["accessToken"],origin=None)
        self.assertEqual(status,200,two)
        archived={**body,"revision":2,"name":"Renamed synthetic movement","archived":True}
        _,three=self.call("POST",path,archived,trainer)
        self.assertTrue(next(i for i in three["exercises"] if i["id"]==eid)["archived"])
        _,four=self.call("POST",path,{**archived,"revision":3,"archived":False},trainer)
        self.assertFalse(next(i for i in four["exercises"] if i["id"]==eid)["archived"])
        with db() as c:
            rows=c.execute("SELECT revision,terms FROM td_auth.exercise_revisions WHERE group_id=%s AND exercise_id=%s ORDER BY revision",(gid,eid)).fetchall()
            self.assertEqual(len(rows),4)
            self.assertEqual(rows[0]["terms"]["name"],body["name"])

    def test_account_name_is_self_only(self):
        trainer,t=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic names"},trainer,201)
        base="/groups/"+created["group"]["id"]
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        self.call("POST","/me/name",{"name":"Foreign Name","clientId":ca["id"]},trainer,400)
        self.call("POST","/me/name",{"name":"Single"},client,400)
        self.call("POST","/me/name",{"name":"Synthetic   Renamed"},client)
        card=self.call("GET",base+"/payments?clientId="+ca["id"],cookie=trainer)[1]["card"]
        self.assertEqual((card["name"],card["profile"]["fullName"]),("Synthetic Renamed",)*2)
        self.assertEqual(self.call("GET","/me",cookie=trainer)[1]["account"]["name"],t["name"])
        with db() as c:
            c.execute("DELETE FROM td_auth.groups WHERE id=%s AND owner_id=%s",(created["group"]["id"],t["id"]))
            c.execute("DELETE FROM td_auth.accounts WHERE id=ANY(%s::uuid[]) AND email LIKE %s",
                      ([t["id"],ca["id"]],"%@example.test"))

    def test_client_card_profile_and_private_history(self):
        from datetime import datetime,timezone,timedelta
        from psycopg.types.json import Jsonb
        credentials=self.registration("trainer")
        trainer,_=self.register(credentials)
        outsider,_=self.register(self.registration("trainer"))
        _,created=self.call("POST","/groups",{"name":"Synthetic card"},trainer,201)
        gid=created["group"]["id"];base="/groups/"+gid
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        other,oa=self.register(self.registration("client",inv["token"]))
        path=base+"/payments"
        body={"action":"card_profile","clientId":ca["id"],"revision":0,"goal":"strength","experience":"beginner","preferredDays":[5,1]}
        self.call("POST",path,body,client,404)
        self.call("POST",path,body,outsider,404)
        self.call("GET",path+"?clientId="+oa["id"],cookie=client,expected=404)
        self.call("POST",path,{**body,"medical":"not supported"},trainer,400)
        self.call("POST",path,{**body,"preferredDays":[1,1]},trainer,400)
        _,one=self.call("POST",path,body,trainer)
        self.assertEqual(one["card"]["profile"],{"revision":1,"goal":"strength","experience":"beginner","preferredDays":[1,5],"fullName":ca["name"],"age":None,"heightCm":None,"monthlyGoal":"","preferredStart":"","preferredEnd":"","initialWeightKg":None,"clientSubmitted":False})
        _,same=self.call("POST",path,body,trainer);self.assertEqual(one,same)
        self.call("POST",path,{**body,"goal":"fitness"},trainer,409)
        _,mine=self.call("GET",path,cookie=client);self.assertEqual(mine["card"]["profile"],one["card"]["profile"])
        _,theirs=self.call("GET",path,cookie=other);self.assertEqual(theirs["card"]["profile"]["revision"],0)
        extended={**body,"revision":1,"fullName":"Synthetic Full Name","age":32,"heightCm":175}
        for invalid in ({**extended,"age":True},{**extended,"age":121},{**extended,"heightCm":175.5},{**extended,"fullName":"Invalid\x00name"},{**extended,"medical":"forbidden"}):
            self.call("POST",path,invalid,trainer,400)
        self.call("POST",path,extended,client,404)
        self.call("POST",path,extended,outsider,404)
        _,two=self.call("POST",path,extended,trainer)
        self.assertEqual(two["card"]["profile"]["fullName"],ca["name"])
        self.assertEqual(two["card"]["profile"]["age"],32)
        self.assertEqual(two["card"]["profile"]["heightCm"],175)
        _,same=self.call("POST",path,extended,trainer);self.assertEqual(two,same)
        _,mine=self.call("GET",path,cookie=client);self.assertEqual(mine["card"]["profile"],two["card"]["profile"])
        _,theirs=self.call("GET",path,cookie=other);self.assertEqual(theirs["card"]["profile"]["fullName"],oa["name"])
        self.assertIsNone(theirs["card"]["profile"]["age"])
        preferences={**extended,"revision":2,"monthlyGoal":"Synthetic technique goal","preferredStart":"09:00","preferredEnd":"11:30"}
        for invalid in ({**preferences,"monthlyGoal":"x"*241},{**preferences,"monthlyGoal":4},
                        {**preferences,"preferredStart":"9:00"},{**preferences,"preferredEnd":"24:00"},
                        {**preferences,"preferredEnd":"09:00"},{**preferences,"preferredEnd":""},
                        {**preferences,"preferredStart":"12:00"},{**preferences,"preferredEnd":None},
                        {**preferences,"medical":"forbidden"}):
            self.call("POST",path,invalid,trainer,400)
        self.call("POST",path,preferences,client,404)
        self.call("POST",path,preferences,outsider,404)
        self.call("POST",path,preferences,trainer,403,origin="https://invalid.example")
        status,_,login=request("POST","/api/native/v1/login",{"email":credentials["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,headers,new=request("POST","/api/native/v1"+path,preferences,bearer=login["accessToken"],origin=None)
        self.assertEqual(status,200,new);self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.assertEqual(new["card"]["profile"]["revision"],3)
        for k in ("monthlyGoal","preferredStart","preferredEnd"):
            self.assertEqual(new["card"]["profile"][k],preferences[k])
        _,mine=self.call("GET",path,cookie=client);self.assertEqual(mine["card"]["profile"],new["card"]["profile"])
        _,same=self.call("POST",path,preferences,trainer);self.assertEqual(new,same)
        _,theirs=self.call("GET",path,cookie=other);self.assertEqual(theirs["card"]["profile"]["monthlyGoal"],"")
        self.call("GET",path+"?clientId="+ca["id"],cookie=outsider,expected=404)
        for route in ("/me",base):
            _,public=self.call("GET",route,cookie=client)
            self.assertNotIn("Synthetic technique goal",json.dumps(public))
        _,three=self.call("POST",path,{**body,"revision":3,"goal":"fitness"},trainer)
        self.assertEqual(three["card"]["profile"]["fullName"],ca["name"])
        self.assertEqual(three["card"]["profile"]["age"],32)
        self.assertEqual(three["card"]["profile"]["heightCm"],175)
        for k in ("monthlyGoal","preferredStart","preferredEnd"):
            self.assertEqual(three["card"]["profile"][k],preferences[k])
        self.call("POST",path,{**extended,"fullName":"Stale Name"},trainer,409)
        _,four=self.call("POST",path,{**extended,"revision":4,"goal":"fitness","fullName":"","age":None,"heightCm":None},trainer)
        self.assertEqual(four["card"]["profile"]["fullName"],ca["name"])
        self.assertIsNone(four["card"]["profile"]["age"]);self.assertIsNone(four["card"]["profile"]["heightCm"])
        self.assertEqual(four["card"]["profile"]["monthlyGoal"],preferences["monthlyGoal"])
        _,cleared=self.call("POST",path,{**preferences,"revision":5,"goal":"fitness","fullName":"","age":None,"heightCm":None,
                                        "monthlyGoal":"","preferredStart":"","preferredEnd":""},trainer)
        for k in ("monthlyGoal","preferredStart","preferredEnd"):
            self.assertEqual(cleared["card"]["profile"][k],"")
        initial={**preferences,"action":"card_initial","revision":6,"initialWeightKg":72.5}
        initial.pop("clientId")
        self.call("POST",path,initial,trainer,404)
        _,self_card=self.call("POST",path,initial,client)
        self.assertTrue(self_card["card"]["profile"]["clientSubmitted"])
        self.assertEqual(self_card["card"]["profile"]["initialWeightKg"],72.5)
        self.assertIsNone(self_card["tariff"])
        self.call("POST",path,{**initial,"revision":7,"initialWeightKg":75},client,409)
        _,edited=self.call("POST",path,{**body,"revision":7,"goal":"fitness"},trainer)
        self.assertTrue(edited["card"]["profile"]["clientSubmitted"])
        self.assertEqual(edited["card"]["profile"]["initialWeightKg"],72.5)
        health=base+"/health-form"
        _,empty=self.call("GET",health,cookie=client);self.assertEqual(empty,{"revision":0,"consent":False,"consentVersion":1})
        self.call("GET",health+"?clientId="+ca["id"],cookie=other,expected=404)
        self.call("GET",health+"?clientId="+ca["id"],cookie=outsider,expected=404)
        fields={k:"" for k in ("contraindications","operations","births","chronic","supplements","medications")}
        fields["contraindications"]="Synthetic placeholder"
        submit={"action":"submit","revision":0,"consentVersion":1,"acceptConsent":True,"fields":fields}
        update={"action":"update","revision":0,"clientId":ca["id"],"fields":fields}
        self.call("POST",health,update,trainer,409)
        self.call("POST",health,submit,trainer,404)
        self.call("POST",health,{**submit,"acceptConsent":False},client,400)
        self.call("POST",health,{**submit,"fields":{**fields,"chronic":"x"*201}},client,400)
        self.call("POST",health,submit,client,403,origin="https://invalid.example")
        _,consented=self.call("POST",health,submit,client);self.assertTrue(consented["consent"])
        self.assertEqual(consented["fields"],fields)
        self.call("POST",health,{**submit,"revision":1},client,409)
        self.call("POST",health,{**update,"revision":1},client,404)
        self.call("POST",health,{"action":"revoke","revision":1},trainer,404)
        changed={**fields,"chronic":"Synthetic update"}
        status,headers,native=request("POST","/api/native/v1"+health,{**update,"revision":1,"fields":changed},bearer=login["accessToken"],origin=None)
        self.assertEqual(status,200,native);self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.assertEqual(native["fields"],changed)
        _,own=self.call("GET",health,cookie=client);self.assertEqual(own["fields"],changed)
        _,foreign=self.call("GET",health,cookie=other);self.assertFalse(foreign["consent"])
        _,payments=self.call("GET",path,cookie=client);self.assertNotIn("Synthetic update",json.dumps(payments))
        _,revoked=self.call("POST",health,{"action":"revoke","revision":2},client);self.assertFalse(revoked["consent"]);self.assertNotIn("fields",revoked)
        _,coach=self.call("GET",health+"?clientId="+ca["id"],cookie=trainer);self.assertEqual(coach,revoked)
        self.call("POST",health,{**update,"revision":3},trainer,409)
        with db() as c:
            row=c.execute("SELECT fields,consent_at FROM td_auth.client_health_forms WHERE group_id=%s AND account_id=%s",(gid,ca["id"])).fetchone()
            self.assertIsNone(row["fields"]);self.assertIsNone(row["consent_at"])
        _,new_consent=self.call("POST",health,{**submit,"revision":3},client);self.assertTrue(new_consent["consent"])
        at=datetime.now(timezone.utc)-timedelta(hours=3);week=at.date()-timedelta(days=at.weekday());minute=int(at.timestamp()//60)
        sid=str(uuid4())
        def slot(id,people):
            return {"id":id,"a":minute,"b":minute+60,"date":at.date().isoformat(),
                "start":at.strftime("%H:%M"),"end":(at+timedelta(hours=1)).strftime("%H:%M"),
                "trainingType":"regular","members":[{"id":a["id"],"name":a["name"]} for a in people]}
        pub={"state":"published","timezone":"UTC","publishedAt":at.isoformat(),
             "sessions":[slot(sid,[ca,oa]),slot(str(uuid4()),[oa])],"cancelledSessions":[slot(str(uuid4()),[ca])]}
        with db() as c:
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at) VALUES (%s,%s,%s,now())",(gid,week,Jsonb({})))
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,1,%s)",(gid,week,Jsonb({"sessions":[]})))
            c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,1,1,%s)",(gid,week,Jsonb(pub)))
        self.call("POST",base+"/attendance",{"week":week.isoformat(),"sessionId":sid,"revision":0,"publicationRevision":1,
            "statuses":{ca["id"]:"present",oa["id"]:"absent"}},trainer)
        _,mine=self.call("GET",path,cookie=client)
        hist=mine["card"]["history"]
        self.assertEqual(len(hist),2)
        self.assertEqual(next(r for r in hist if not r["cancelled"])["attendanceStatus"],"present")
        self.assertNotIn(oa["id"],json.dumps(mine))
        self.assertNotIn("absent",json.dumps(hist))
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("GET",health,cookie=client,expected=404)
        self.call("GET",health+"?clientId="+ca["id"],cookie=trainer,expected=404)
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"unblock"},trainer)
        _,returned=self.call("GET",health,cookie=client);self.assertFalse(returned["consent"])


    def test_charge_event_local_time_and_missing_session(self):
        from datetime import date, datetime, timezone
        from backend.charge_ledger import charge_event
        row=dict(week=date(2026,12,28),session_id=uuid4(),attendance_revision=3,
                 delta=-1,created_at=datetime(2026,12,31,16,5,tzinfo=timezone.utc),
                 day="2026-12-30",start_time="10:00",end_time="11:00",
                 mark=None,zone="Asia/Chita")
        event=charge_event(row)
        self.assertEqual(event["operationLocal"],"2027-01-01 01:05")
        self.assertEqual((event["date"],event["markAtEvent"]),("2026-12-30","unmarked"))
        old=charge_event({**row,"day":None,"zone":None})
        self.assertNotIn("date",old)
        self.assertNotIn("operationLocal",old)
        self.assertEqual(old["week"],"2026-12-28")
        self.assertEqual(old["createdAt"],row["created_at"].isoformat())

    def test_attendance_months(self):
        from backend.charge_ledger import attendance_totals
        stats=attendance_totals([
            dict(period="2026-12",kind="regular",mark="absent",debited=True,n=2),
            dict(period="2027-01",kind="regular",mark="absent",debited=False,n=1),
            dict(period="2027-01",kind="personal",mark="present",debited=False,n=3)])
        jan,dec=stats["attendanceMonths"]
        self.assertEqual((jan["month"],dec["month"]),("2027-01","2026-12"))
        self.assertEqual((jan["personalPresent"],jan["unchargedPresent"],jan["unchargedAbsent"]),(3,0,1))
        self.assertEqual((dec["chargedAbsent"],dec["presentCount"]),(2,0))
        self.assertEqual((stats["absentCount"],stats["presentCount"]),(3,3))

    def test_atomic_regular_charges_balance_and_reversals(self):
        from datetime import datetime, timezone, timedelta
        from psycopg.types.json import Jsonb
        trainer,ta=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic charge ledger"},trainer,201)
        gid=group["group"]["id"];base="/groups/"+gid
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        partner,pa=self.register(self.registration("client",inv["token"]))
        self.call("POST",base+"/tariff",{"revision":0,"mode":"per_session","currency":"RUB","priceMinor":100000,"sessionCount":1,"personalPriceMinor":250000},trainer)
        path=base+"/payments"
        def view(aid):
            return self.call("GET",path+"?clientId="+aid,cookie=trainer)[1]
        def receipt(aid):
            v=view(aid)
            body={"action":"receipt","clientId":aid,"operationId":str(uuid4()),"revision":v["revision"],"tariffRevision":1,
                  "amountMinor":100000,"units":1,"paidOn":v["today"],"periodStart":None,"periodEnd":None}
            self.call("POST",path,body,trainer)
            return body
        receipt_a=receipt(ca["id"])
        minimal=path+"?balanceOnly=true&clientId="+ca["id"]
        self.assertEqual(self.call("GET",minimal,cookie=trainer)[1],{"remainingUnits":1,"needsReview":False,"purchasedUnits":1,"chargedPresent":0,"chargedAbsent":0})
        self.call("GET",minimal,cookie=partner,expected=404)
        at=datetime.now(timezone.utc)-timedelta(hours=3)
        week=at.date()-timedelta(days=at.weekday());minute=int(at.timestamp()//60)
        sid,personal,other=[str(uuid4()) for _ in range(3)]
        def slot(id,kind,people):
            return {"id":id,"a":minute,"b":minute+60,"date":at.date().isoformat(),
                    "start":at.strftime("%H:%M"),"end":(at+timedelta(hours=1)).strftime("%H:%M"),
                    "trainingType":kind,"members":[{"id":a["id"],"name":a["name"]} for a in people]}
        pub={"state":"published","timezone":"UTC","publishedAt":at.isoformat(),
             "sessions":[slot(sid,"regular",[ca,pa]),slot(personal,"personal",[ca]),slot(other,"regular",[ca])]}
        with db() as c:
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at) VALUES (%s,%s,%s,now())",(gid,week,Jsonb({})))
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,1,%s)",(gid,week,Jsonb({"sessions":[]})))
            c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,1,1,%s)",(gid,week,Jsonb(pub)))
        url=base+"/attendance"
        a,b=ca["id"],pa["id"]
        body={"week":week.isoformat(),"sessionId":sid,"publicationRevision":1,"revision":0,
              "statuses":{a:"present",b:"absent"},"charges":{a:True,b:True}}
        self.call("POST",url,body,client,404)
        self.call("POST",url,body,trainer,422)
        self.assertEqual(view(a)["usedUnits"],0)
        self.assertEqual(view(a)["presentCount"],0)
        self.assertEqual(view(b)["absentCount"],0)
        diary=base+"/calendar?attendance=true&week="+week.isoformat()
        _,before=self.call("GET",diary,cookie=trainer)
        self.assertEqual(before["diaryCredits"][sid],{a:True,b:False})
        self.assertNotIn(personal,before["diaryCredits"])
        _,private=self.call("GET",diary,cookie=partner)
        self.assertNotIn("diaryCredits",private)
        receipt(pa["id"])
        _,one=self.call("POST",url,body,trainer)
        _,spent=self.call("GET",diary,cookie=trainer)
        self.assertEqual(spent["attendance"][sid]["charges"],{a:True,b:True})
        self.assertEqual(spent["diaryCredits"][other],{a:False})
        def my_paid():
            data=self.call("GET",diary,cookie=client)[1]
            return {s["id"]:s["paidMinor"] for day in data["days"] for s in day["sessions"] if "paidMinor" in s}
        self.assertEqual(my_paid(),{sid:100000})
        journal=base+"/calendar/month?month="+at.strftime("%Y-%m")+"&journal=true"
        def journal_pair():
            _,data=self.call("GET",journal,cookie=trainer)
            events=data["days"][at.date().isoformat()]
            return next(e["people"] for e in events if len(e.get("people",[]))==2)
        self.assertEqual([(p["status"],p["charged"]) for p in journal_pair()],[("present",True),("absent",True)])
        _,own=self.call("GET",journal,cookie=client)
        for key in ("charged","amountMinor","paidMinor","absent"):
            self.assertNotIn(key,json.dumps(own))
        self.assertEqual(one["attendance"]["charges"],{a:True,b:True})
        _,repeat=self.call("POST",url,body,trainer)
        self.assertEqual(one,repeat)
        va,vb=view(a),view(b)
        self.assertEqual((va["usedUnits"],va["remainingUnits"],va["presentCount"]),(1,0,1))
        self.assertEqual((vb["usedUnits"],vb["remainingUnits"],vb["absentCount"],vb["presentCount"]),(1,0,1,0))
        self.assertEqual(len(va["chargeEvents"]),1)
        self.assertEqual((va["chargedPresent"],va["chargedAbsent"]),(1,0))
        for person,visits,misses in ((ca,1,0),(pa,0,1)):
            brief=self.call("GET",path+"?balanceOnly=true&clientId="+person["id"],cookie=trainer)[1]
            self.assertEqual((brief["purchasedUnits"],brief["chargedPresent"],brief["chargedAbsent"],brief["remainingUnits"]),(1,visits,misses,0))
        self.assertEqual((vb["chargedAbsent"],vb["unchargedAbsent"]),(1,0))
        self.assertEqual([m["month"] for m in vb["attendanceMonths"]],[at.strftime("%Y-%m")])
        _,own=self.call("GET",path,cookie=partner)
        self.assertEqual(own["attendanceMonths"],vb["attendanceMonths"])
        self.assertEqual(own["attendanceMonths"][0]["chargedAbsent"],1)
        event=own["chargeEvents"][0]
        self.assertEqual((event["date"],event["start"],event["end"]),
                         (at.date().isoformat(),at.strftime("%H:%M"),(at+timedelta(hours=1)).strftime("%H:%M")))
        self.assertEqual((event["timezone"],event["markAtEvent"]),("UTC","absent"))
        self.assertEqual(event["operationLocal"],datetime.fromisoformat(event["createdAt"]).astimezone(timezone.utc).strftime("%Y-%m-%d %H:%M"))
        self.assertNotIn("members",event)
        self.assertNotIn("statuses",event)
        self.assertNotIn("actor_id",event)
        self.assertEqual(own["chargeEvents"],vb["chargeEvents"])
        self.assertNotIn(a,json.dumps(own))
        self.call("POST",url,{**body,"sessionId":personal,"statuses":{a:"present"},"charges":{a:True}},trainer,400)
        self.call("POST",url,{**body,"sessionId":other,"statuses":{a:"present"},"charges":{a:True}},trainer,422)
        self.call("POST",url,{**body,"sessionId":other,"statuses":{a:"present"},"charges":{a:False}},trainer)
        self.assertEqual(view(a)["presentCount"],2)
        self.assertEqual(view(a)["unchargedPresent"],1)
        reverse={"action":"reverse","clientId":a,"operationId":str(uuid4()),"revision":1,"receiptId":receipt_a["operationId"]}
        self.call("POST",path,reverse,trainer,409)
        self.call("POST",url,{**body,"revision":1,"statuses":{a:"unmarked"},"charges":{}},trainer,409)
        _,fixed=self.call("POST",url,{**body,"revision":1,"statuses":{a:"unmarked",b:"absent"},"charges":{a:False,b:False}},trainer)
        self.assertEqual([(p["status"],p["charged"]) for p in journal_pair()],[(None,False),("absent",False)])
        self.assertEqual(fixed["attendance"]["charges"],{})
        self.assertEqual(my_paid(),{})
        self.assertEqual((view(a)["remainingUnits"],view(a)["presentCount"]),(1,1))
        self.assertEqual((view(b)["remainingUnits"],view(b)["absentCount"]),(1,1))
        corrected=view(b)
        self.assertEqual((corrected["chargedAbsent"],corrected["unchargedAbsent"]),(0,1))
        self.assertEqual(corrected["attendanceMonths"][0]["unchargedAbsent"],1)
        self.assertEqual(view(a)["chargedPresent"],0)
        self.call("POST",url,{**body,"sessionId":personal,"statuses":{a:"absent"},"charges":{}},trainer)
        personal_stats=view(a)
        self.assertEqual((personal_stats["personalAbsent"],personal_stats["unchargedAbsent"]),(1,0))
        self.assertEqual(personal_stats["attendanceMonths"][0]["personalAbsent"],1)
        events=view(a)["chargeEvents"]
        self.assertEqual([x["delta"] for x in events],[-1,1])
        self.assertEqual([x["markAtEvent"] for x in events],["unmarked","present"])
        self.assertEqual([x["sessionId"] for x in events],[sid,sid])
        self.assertEqual([x["markAtEvent"] for x in corrected["chargeEvents"]],["absent","absent"])
        self.assertTrue(corrected["card"]["history"][0]["returned"])
        self.assertFalse(corrected["card"]["history"][0]["charged"])
        _,mine=self.call("GET",path,cookie=client)
        self.assertNotIn(b,json.dumps(mine))
        self.assertEqual(mine["remainingUnits"],1)
        _,reversed_receipt=self.call("POST",path,reverse,trainer)
        self.assertEqual((reversed_receipt["purchasedUnits"],reversed_receipt["remainingUnits"]),(0,0))
        self.call("POST",url,{**body,"revision":2,"statuses":{a:"unmarked"},"charges":{a:True}},trainer,400)
        with db() as c:
            rows=c.execute("SELECT account_id,SUM(delta) AS net,COUNT(*) AS events FROM td_auth.attendance_charge_events WHERE group_id=%s GROUP BY account_id",(gid,)).fetchall()
            self.assertEqual(len(rows),2)
            self.assertTrue(all(r["net"]==0 and r["events"]==2 for r in rows))

        # Expired subscriptions cannot fund a later session. A backdated
        # mark on the last eligible day is valid even after the period ends.
        self.call("POST",base+"/tariff",{"revision":1,"mode":"monthly","currency":"RUB",
            "priceMinor":100000,"sessionCount":2,"personalPriceMinor":250000},trainer)
        def monthly(day):
            v=view(a)
            return self.call("POST",path,{"action":"receipt","clientId":a,"operationId":str(uuid4()),
                "revision":v["revision"],"tariffRevision":2,"amountMinor":100000,"units":2,
                "paidOn":v["today"],"periodStart":day,"periodEnd":day},trainer)
        monthly((at.date()-timedelta(days=2)).isoformat())
        self.assertEqual(view(a)["expiredUnits"],2)
        self.assertEqual(view(a)["remainingUnits"],0)
        debit={**body,"revision":2,"statuses":{a:"present"},"charges":{a:True}}
        self.call("POST",url,debit,trainer,422)
        split={**body,"revision":2,"saveFundedSeparately":True}
        self.call("POST",url,split,client,404)
        _,partial=self.call("POST",url,split,trainer)
        self.assertEqual(partial["unfunded"],[a])
        self.assertEqual(partial["attendance"]["statuses"],{b:"absent"})
        self.assertEqual(partial["attendance"]["charges"],{b:True})
        self.assertEqual(partial["attendance"]["revision"],3)
        self.assertEqual(self.call("POST",url,split,trainer)[1],partial)
        self.assertEqual(view(b)["usedUnits"],1)
        _,still_missing=self.call("POST",url,{**debit,"revision":3,"saveFundedSeparately":True},trainer)
        self.assertEqual(still_missing,partial)
        _,free=self.call("POST",url,{**debit,"revision":3,"charges":{a:False},"saveFundedSeparately":True},trainer)
        self.assertEqual(free["attendance"]["statuses"],{a:"present",b:"absent"})
        self.assertEqual(free["attendance"]["charges"],{b:True})
        self.assertEqual(free["unfunded"],[])
        monthly(at.date().isoformat())
        self.call("POST",url,split,trainer,409)
        self.call("POST",url,{**debit,"revision":4,"saveFundedSeparately":True},trainer)
        self.assertEqual(view(a)["usedUnits"],1)
        self.assertEqual(view(a)["unmatchedUnits"],0)

    def test_attendance_revision_and_privacy(self):
        from datetime import datetime, timezone, timedelta
        from psycopg.types.json import Jsonb
        trainer,ta=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic attendance"},trainer,201)
        gid=group["group"]["id"]
        base="/groups/"+gid
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        partner,pa=self.register(self.registration("client",inv["token"]))
        outsider,oa=self.register(self.registration("trainer"))
        at=datetime.now(timezone.utc)-timedelta(hours=3)
        week=at.date()-timedelta(days=at.weekday())
        minute=int(at.timestamp()//60)
        sid=str(uuid4())
        def slot(id,start,kind="regular"):
            t=datetime.fromtimestamp(start*60,timezone.utc)
            return {"id":id,"a":start,"b":start+60,"date":t.date().isoformat(),
                    "start":t.strftime("%H:%M"),"end":(t+timedelta(hours=1)).strftime("%H:%M"),
                    "trainingType":kind,"members":[{"id":a["id"],"name":a["name"]} for a in (ca,pa)] if kind=="regular" else []}
        future=str(uuid4());cancelled=str(uuid4());window=str(uuid4())
        payload={"state":"published","timezone":"UTC","publishedAt":at.isoformat(),
                 "sessions":[slot(sid,minute),slot(future,minute+600),slot(window,minute,"window")],
                 "cancelledSessions":[slot(cancelled,minute)]}
        with db() as c:
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at) VALUES (%s,%s,%s,now())",(gid,week,Jsonb({})))
            # Preserve the draft shape expected by subsequent cross-group optimizer tests.
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,1,%s)",(gid,week,Jsonb({"sessions":[]})))
            c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,1,1,%s)",(gid,week,Jsonb(payload)))
        body={"week":week.isoformat(),"sessionId":sid,"publicationRevision":1,"revision":0,"statuses":{ca["id"]:"present",pa["id"]:"absent"}}
        self.call("POST",base+"/attendance",body,client,404)
        self.call("POST",base+"/attendance",body,outsider,404)
        self.call("POST",base+"/attendance",{**body,"statuses":{oa["id"]:"present"}},trainer,400)
        for invalid in (future,cancelled,window):
            self.call("POST",base+"/attendance",{**body,"sessionId":invalid},trainer,409)
        _,result=self.call("POST",base+"/attendance",body,trainer)
        self.assertEqual(result["attendance"]["revision"],1)
        _,repeat=self.call("POST",base+"/attendance",body,trainer)
        self.assertEqual(repeat,result)
        self.call("POST",base+"/attendance",{**body,"statuses":{ca["id"]:"absent"}},trainer,409)
        query=base+"/calendar?week="+week.isoformat()+"&attendance=true"
        _,legacy=self.call("GET",base+"/calendar?week="+week.isoformat(),cookie=client)
        self.assertNotIn("attendanceStatus",json.dumps(legacy))
        _,private=self.call("GET",query,cookie=client)
        own=next(s for d in private["days"] for s in d["sessions"] if s["id"]==sid)
        self.assertEqual(own["attendanceStatus"],"present")
        self.assertNotIn("attendance",private)
        self.assertNotIn(pa["id"],json.dumps(private))
        _,other=self.call("GET",query,cookie=partner)
        self.assertEqual(next(s for d in other["days"] for s in d["sessions"] if s["id"]==sid)["attendanceStatus"],"absent")
        _,all_marks=self.call("GET",query,cookie=trainer)
        self.assertEqual(all_marks["attendance"][sid]["statuses"],body["statuses"])
        _,fixed=self.call("POST",base+"/attendance",{**body,"revision":1,"statuses":{ca["id"]:"unmarked"}},trainer)
        self.assertEqual(fixed["attendance"]["revision"],2)
        self.assertEqual(fixed["attendance"]["statuses"],{pa["id"]:"absent"})
        _,own=self.call("GET",base+"/payments",cookie=client)
        self.assertEqual(own["attendanceMonths"],[])
        self.assertEqual((own["presentCount"],own["absentCount"]),(0,0))
        with db() as c:
            history=c.execute("SELECT revision,statuses,actor_id FROM td_auth.attendance_revisions WHERE group_id=%s ORDER BY revision",(gid,)).fetchall()
            self.assertEqual(len(history),2)
            self.assertEqual(history[0]["statuses"],body["statuses"])
            self.assertEqual(str(history[1]["actor_id"]),ta["id"])

    def test_training_reminders_latest_publication_and_recipients(self):
        from datetime import datetime, timezone, timedelta
        from psycopg.types.json import Jsonb
        from backend import reminders
        trainer,ta=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic reminders"},trainer,201)
        gid=group["group"]["id"]
        base="/groups/"+gid
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,ca=self.register(self.registration("client",inv["token"]))
        _,inv2=self.call("POST",base+"/invitations",{},trainer,201)
        other,oa=self.register(self.registration("client",inv2["token"]))
        # Test fixture only: use a real upcoming UTC minute so the delivery
        # guard's clock agrees with the scanner. No production writes.
        now=datetime.now(timezone.utc).replace(second=0,microsecond=0)
        minute=int(now.timestamp()//60)
        at=now+timedelta(minutes=40)
        week=at.date()-timedelta(days=at.weekday())
        sid=str(uuid4())
        def slot(start,kind="regular",id=None):
            date=datetime.fromtimestamp(start*60,timezone.utc)
            return {"id":id or str(uuid4()),"a":start,"b":start+60,
                    "date":date.date().isoformat(),"start":date.strftime("%H:%M"),
                    "end":(date+timedelta(hours=1)).strftime("%H:%M"),"trainingType":kind,
                    "members":[] if kind=="window" else [{"id":ca["id"],"name":ca["name"]}]}
        initial=slot(minute+40,id=sid)
        payload={"state":"published","timezone":"UTC","sessions":[initial,slot(minute+42,"window"),slot(minute+90),slot(minute-10),slot(minute+2)]}
        def publish(c,revision,pub):
            c.execute("INSERT INTO td_auth.schedule_publications(group_id,week,revision,draft_revision,payload) VALUES (%s,%s,%s,1,%s)",(gid,week,revision,Jsonb(pub)))
        with db() as c:
            c.execute("INSERT INTO td_auth.request_weeks(group_id,week,snapshot,closed_at) VALUES (%s,%s,%s,now())",(gid,week,Jsonb({})))
            c.execute("INSERT INTO td_auth.schedule_drafts(group_id,week,revision,payload) VALUES (%s,%s,1,%s)",(gid,week,Jsonb(payload)))
            self.assertEqual(reminders.emit_due(c,gid,week,minute),0)
            publish(c,1,payload)
        reminders.scan(now)
        with db() as c:
            self.assertEqual(reminders.emit_due(c,gid,week,minute),0)
            rows=c.execute("SELECT n.* FROM td_auth.notifications n WHERE group_id=%s AND kind='session_reminder'",(gid,)).fetchall()
            self.assertEqual(len(rows),2)
            self.assertEqual({str(row["account_id"]) for row in rows},{ta["id"],ca["id"]})
            self.assertEqual({row["event_key"] for row in rows},{reminders.event_key(initial)})
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.notifications n WHERE n.group_id=%s AND n.kind='session_reminder'"+reminders.DELIVERY_GUARD,(gid,)).fetchone()["n"],2)
        _,inbox=self.call("GET","/notifications",cookie=client)
        self.assertEqual(inbox["notifications"][0]["kind"],"session_reminder")
        self.assertEqual(inbox["notifications"][0]["data"],{"date":initial["date"],"start":initial["start"],"timezone":"UTC"})
        _,unassigned=self.call("GET","/notifications",cookie=other)
        self.assertEqual(unassigned["notifications"],[])
        moved={**slot(minute+50,id=sid),"changes":[{"date":initial["date"],"start":initial["start"],"end":initial["end"]}]}
        with db() as c:
            publish(c,2,{**payload,"sessions":[moved]})
            reminders.invalidate(c,gid,week)
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.notifications n WHERE group_id=%s AND kind='session_reminder' AND read_at IS NULL",(gid,)).fetchone()["n"],0)
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.notifications n WHERE group_id=%s AND kind='session_reminder'"+reminders.DELIVERY_GUARD,(gid,)).fetchone()["n"],0)
            self.assertEqual(reminders.emit_due(c,gid,week,minute),2)
            self.assertEqual(reminders.emit_due(c,gid,week,minute),0)
            publish(c,3,{**payload,"sessions":[],"cancelledSessions":[moved]})
            reminders.invalidate(c,gid,week)
            self.assertEqual(reminders.emit_due(c,gid,week,minute),0)
            self.assertEqual(c.execute("SELECT count(*) AS n FROM td_auth.notifications n WHERE group_id=%s AND kind='session_reminder' AND read_at IS NULL",(gid,)).fetchone()["n"],0)
            publish(c,4,{**payload,"state":"withdrawn","sessions":[moved]})
            self.assertEqual(reminders.emit_due(c,gid,week,minute),0)

    def test_chat_wait_revision_and_membership(self):
        from backend import chat
        trainer,_=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,g=self.call("POST","/groups",{"name":"Synthetic live chat"},trainer,201)
        base="/groups/"+g["group"]["id"]
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        registration=self.registration("client",inv["token"])
        client,ca=self.register(registration)
        _,initial=self.call("GET",base+"/chat",cookie=client);rev=initial["revision"]
        self.call("GET",base+"/chat/wait?revision="+str(rev),cookie=outsider,expected=404)
        self.call("GET",base+"/chat/wait?revision=-1",cookie=client,expected=400)
        with patch.object(chat,"CHAT_WAIT_SECONDS",0):
            _,same=self.call("GET",base+"/chat/wait?revision="+str(rev),cookie=client)
            self.assertEqual(same,{"revision":rev,"changed":False})
        body={"text":"Synthetic live","clientId":str(uuid4())}
        _,sent=self.call("POST",base+"/chat/send",body,trainer);mid=sent["message"]["id"]
        self.call("POST",base+"/chat/send",body,trainer)
        _,changed=self.call("GET",base+"/chat/wait?revision="+str(rev),cookie=client)
        self.assertEqual(changed,{"revision":rev+1,"changed":True})
        self.call("POST",base+"/chat/reaction",{"id":mid,"reaction":"like"},client)
        self.call("POST",base+"/chat/pin",{"id":mid,"expectedId":None},trainer)
        self.call("POST",base+"/chat/remove",{"id":mid},trainer)
        _,latest=self.call("GET",base+"/chat",cookie=client);self.assertEqual(latest["revision"],rev+4)
        status,_,login=request("POST","/api/native/v1/login",{"email":registration["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,headers,native=request("GET","/api/native/v1"+base+"/chat/wait?revision="+str(rev),origin=None,bearer=login["accessToken"])
        self.assertEqual(status,200);self.assertEqual(native,{"revision":rev+4,"changed":True})
        self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("GET",base+"/chat/wait?revision="+str(rev),cookie=client,expected=404)

    def test_chat_photo_private_storage_and_moderation(self):
        import base64
        from io import BytesIO
        from PIL import Image
        trainer,_=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,g=self.call("POST","/groups",{"name":"Synthetic photo"},trainer,201)
        base="/groups/"+g["group"]["id"]
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        registration=self.registration("client",inv["token"])
        client,ca=self.register(registration)
        out=BytesIO();exif=Image.Exif();exif[270]="Synthetic private metadata"
        Image.new("RGB",(32,24),(10,20,30)).save(out,"JPEG",exif=exif)
        body={"clientId":str(uuid4()),"jpeg":base64.b64encode(out.getvalue()).decode()}
        path=base+"/chat/photo"
        self.call("POST",path,body,outsider,404)
        self.call("POST",path,body,client,403,origin="https://invalid.example")
        self.call("POST",path,{**body,"jpeg":"not base64!"},client,400)
        self.call("POST",path,{**body,"jpeg":base64.b64encode(b"not an image").decode()},client,400)
        _,sent=self.call("POST",path,body,client)
        self.assertTrue(sent["message"]["hasPhoto"])
        mid=sent["message"]["id"]
        _,retry=self.call("POST",path,body,client);self.assertEqual(retry,sent)
        _,history=self.call("GET",base+"/chat",cookie=trainer)
        self.assertTrue(history["messages"][0]["hasPhoto"])
        self.assertNotIn("jpeg",history["messages"][0])
        url=path+"?id="+str(mid)
        self.call("GET",url,cookie=outsider,expected=404)
        _,result=self.call("GET",url,cookie=trainer)
        with Image.open(BytesIO(base64.b64decode(result["jpeg"]))) as image:
            self.assertEqual(image.size,(32,24));self.assertFalse(image.getexif())
        status,_,login=request("POST","/api/native/v1/login",{"email":registration["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,_,native=request("GET","/api/native/v1"+url,origin=None,bearer=login["accessToken"])
        self.assertEqual(status,200);self.assertEqual(result,native)
        _,notice=self.call("GET","/notifications",cookie=trainer)
        self.assertEqual(len(notice["notifications"]),1);self.assertEqual(notice["notifications"][0]["data"],{})
        caption={**body,"clientId":str(uuid4()),"text":"  С тренировки  ","replyToId":mid}
        self.call("POST",path,{**caption,"replyToId":mid+50000},client,409)
        self.call("POST",path,{**caption,"text":"x"*1001},client,400)
        _,combined=self.call("POST",path,caption,client)
        self.assertEqual(combined["message"]["text"],"С тренировки")
        self.assertEqual(combined["message"]["replyTo"]["id"],mid)
        self.assertTrue(combined["message"]["hasPhoto"])
        _,again=self.call("POST",path,caption,client)
        self.assertEqual(combined,again)
        self.call("POST",path,{**caption,"text":"Другая подпись"},client,409)
        self.call("POST",path,{**caption,"replyToId":None},client,409)
        _,history=self.call("GET",base+"/chat",cookie=trainer)
        self.assertEqual(len(history["messages"]),2)
        self.assertEqual(history["messages"][-1]["text"],"С тренировки")
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("GET",url,cookie=client,expected=404)
        self.call("POST",base+"/chat/remove",{"id":mid},trainer)
        self.call("GET",url,cookie=trainer,expected=404)
        with db() as c:
            self.assertFalse(c.execute("SELECT 1 FROM td_auth.group_chat_photos WHERE message_id=%s",(mid,)).fetchone())

    def test_chat_pin_permissions_and_replacement(self):
        trainer,tr=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,g=self.call("POST","/groups",{"name":"Synthetic pin"},trainer,201)
        base="/groups/"+g["group"]["id"]
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        client,_=self.register(self.registration("client",inv["token"]))
        def send(body):
            _,r=self.call("POST",base+"/chat/send",{"text":body,"clientId":str(uuid4())},trainer)
            return r["message"]["id"]
        first=send("First <synthetic>");second=send("Second")
        path=base+"/chat/pin";pin={"id":first,"expectedId":None}
        self.call("POST",path,pin,client,404)
        self.call("POST",path,pin,outsider,404)
        self.call("POST",path,pin,trainer,403,origin="https://invalid.example")
        self.call("POST",path,{**pin,"id":True},trainer,400)
        _,g2=self.call("POST","/groups",{"name":"Synthetic foreign pin"},outsider,201)
        self.call("POST","/groups/"+g2["group"]["id"]+"/chat/pin",pin,outsider,409)
        _,a=self.call("POST",path,pin,trainer)
        self.assertEqual(a["pinned"]["id"],first)
        self.assertEqual(a["pinned"]["text"],"First <synthetic>")
        _,retry=self.call("POST",path,pin,trainer);self.assertEqual(a,retry)
        _,h=self.call("GET",base+"/chat",cookie=client);self.assertEqual(h["pinned"],a["pinned"])
        self.call("POST",path,{"id":second,"expectedId":None},trainer,409)
        self.call("POST",path,{"id":second,"expectedId":first},trainer)
        _,h=self.call("GET",base+"/chat?before="+str(second),cookie=client)
        self.assertEqual(h["pinned"]["id"],second)
        self.call("POST",path,{"id":None,"expectedId":first},trainer,409)
        _,r=self.call("POST",path,{"id":None,"expectedId":second},trainer);self.assertIsNone(r["pinned"])
        _,r=self.call("POST",path,{"id":None,"expectedId":second},trainer);self.assertIsNone(r["pinned"])
        self.call("POST",path,pin,trainer)
        self.call("POST",base+"/chat/remove",{"id":first},trainer)
        _,h=self.call("GET",base+"/chat",cookie=client);self.assertIsNone(h["pinned"])
        self.call("POST",path,pin,trainer,409)
        _,h=self.call("GET",base+"/chat",cookie=trainer);self.assertIsNone(h["pinned"])
        _,notice=self.call("GET","/notifications",cookie=trainer);self.assertEqual(notice["notifications"],[])

    def test_chat_reactions_group_scope_and_idempotence(self):
        trainer,_=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,g=self.call("POST","/groups",{"name":"Synthetic reaction"},trainer,201)
        base="/groups/"+g["group"]["id"]
        _,inv=self.call("POST",base+"/invitations",{},trainer,201)
        registration=self.registration("client",inv["token"])
        client,ca=self.register(registration)
        _,sent=self.call("POST",base+"/chat/send",{"text":"Synthetic","clientId":str(uuid4())},trainer)
        mid=sent["message"]["id"];path=base+"/chat/reaction"
        def reactions(cookie):
            _,h=self.call("GET",base+"/chat",cookie=cookie)
            return h["messages"][0].get("reactions",[])
        like={"id":mid,"reaction":"like"}
        self.call("POST",path,like,outsider,404)
        self.call("POST",path,{**like,"accountId":ca["id"]},client,400)
        self.call("POST",path,{**like,"reaction":"invalid"},client,400)
        self.call("POST",path,{**like,"id":True},client,400)
        self.call("POST",path,{**like,"id":mid+9999},client,409)
        self.call("POST",path,like,client,403,origin="https://invalid.example")
        _,other=self.call("POST","/groups",{"name":"Synthetic reaction foreign"},outsider,201)
        foreign="/groups/"+other["group"]["id"]+"/chat/reaction"
        self.call("POST",foreign,like,outsider,409)
        self.call("POST",path,like,client);self.call("POST",path,like,client)
        self.assertEqual(reactions(client),[{"kind":"like","count":1,"mine":True}])
        self.assertEqual(reactions(trainer),[{"kind":"like","count":1,"mine":False}])
        self.call("POST",path,like,trainer)
        self.assertEqual(reactions(client),[{"kind":"like","count":2,"mine":True}])
        status,_,login=request("POST","/api/native/v1/login",{"email":registration["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        status,_,_=request("POST","/api/native/v1"+path,{**like,"reaction":"heart"},origin=None,bearer=login["accessToken"])
        self.assertEqual(status,200)
        self.assertEqual(reactions(client),[{"kind":"like","count":1,"mine":False},{"kind":"heart","count":1,"mine":True}])
        self.call("POST",path,{**like,"reaction":None},client);self.call("POST",path,{**like,"reaction":None},client)
        self.assertEqual(reactions(trainer),[{"kind":"like","count":1,"mine":True}])
        self.call("POST",path,like,client)
        _,notice=self.call("GET","/notifications",cookie=trainer);self.assertEqual(notice["notifications"],[])
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        self.call("POST",path,like,client,404)
        self.assertEqual(reactions(trainer),[{"kind":"like","count":1,"mine":True}])
        self.call("POST",base+"/chat/remove",{"id":mid},trainer)
        self.assertEqual(reactions(trainer),[])
        self.call("POST",path,like,trainer,409)

    def test_group_chat_membership_and_moderation(self):
        trainer,_=self.register(self.registration("trainer"))
        outsider,_=self.register(self.registration("trainer"))
        _,group=self.call("POST","/groups",{"name":"Synthetic chat"},trainer,201)
        base="/groups/"+group["group"]["id"]
        _,invite=self.call("POST",base+"/invitations",{},trainer,201)
        data=self.registration("client",invite["token"])
        client,ca=self.register(data)
        _,invite2=self.call("POST",base+"/invitations",{},trainer,201)
        partner,_=self.register(self.registration("client",invite2["token"]))
        _,empty=self.call("GET",base+"/chat",cookie=client)
        self.assertEqual(empty["messages"],[])
        self.assertFalse(empty["canModerate"])
        body={"text":"<synthetic>","clientId":str(uuid4())}
        self.call("POST",base+"/chat/send",body,client,403,origin="https://invalid.example")
        self.call("POST",base+"/chat/send",{**body,"text":" "},client,400)
        self.call("POST",base+"/chat/send",body,outsider,404)
        _,sent=self.call("POST",base+"/chat/send",body,client)
        _,again=self.call("POST",base+"/chat/send",body,client)
        self.assertEqual(sent,again)
        self.call("POST",base+"/chat/send",{**body,"text":"Different"},client,409)
        mid=sent["message"]["id"]
        self.assertTrue(sent["message"]["mine"])
        self.assertEqual(set(sent["message"]),{"id","author","role","mine","text","createdAt","removed"})
        _,view=self.call("GET",base+"/chat",cookie=partner)
        self.assertEqual(view["unread"],1)
        self.assertFalse(view["messages"][0]["mine"])
        self.assertEqual(view["messages"][0]["text"],"<synthetic>")
        self.assertEqual(view["receipts"],{})
        def receipt():
            return self.call("GET",base+"/chat",cookie=client)[1]["receipts"][str(mid)]
        self.assertEqual(receipt(),"sent")
        for who,expected in [(partner,"sent"),(trainer,"delivered")]:
            self.call("POST",base+"/chat/read",{"id":mid,"ids":[mid],"deliveredOnly":True},who)
            self.assertEqual(receipt(),expected)
        for recipient in (trainer,partner):
            _,notice=self.call("GET","/notifications",cookie=recipient)
            self.assertEqual(notice["unread"],1)
            self.assertEqual([n["kind"] for n in notice["notifications"]],["chat_message"])
            self.assertEqual(notice["notifications"][0]["data"],{})
            self.assertEqual(notice["chatUnread"],{group["group"]["id"]:1})
            self.assertNotIn("<synthetic>",json.dumps(notice))
            _,bell=self.call("GET","/notifications?excludeChat=true",cookie=recipient)
            self.assertEqual(bell,{"notifications":[],"hasOlder":False,"unread":0,"chatUnread":notice["chatUnread"]})
            _,summary=self.call("GET","/notifications?summary=true&excludeChat=true",cookie=recipient)
            self.assertEqual(summary,{"unread":0,"chatUnread":notice["chatUnread"]})
        for recipient in (client,outsider):
            _,notice=self.call("GET","/notifications",cookie=recipient)
            self.assertEqual(notice["notifications"],[])
        self.call("GET",base+"/chat",cookie=outsider,expected=404)
        _,notice=self.call("GET","/notifications",cookie=partner)
        self.call("POST","/notifications/read",{"id":notice["notifications"][0]["id"]},partner)
        _,summary=self.call("GET","/notifications?summary=true",cookie=partner)
        self.assertEqual(summary,{"unread":0,"chatUnread":{group["group"]["id"]:1}})
        self.call("POST",base+"/chat/remove",{"id":mid},client,404)
        self.call("POST",base+"/chat/read",{"id":mid+9999},partner,404)
        _,read=self.call("POST",base+"/chat/read",{"id":mid},partner)
        self.assertEqual(read,{"lastRead":mid,"unread":0})
        self.assertEqual(receipt(),"delivered")
        self.call("POST",base+"/chat/read",{"id":mid},trainer)
        self.assertEqual(receipt(),"read")
        _,notice=self.call("GET","/notifications?summary=true",cookie=partner)
        self.assertEqual(notice["unread"],0)
        self.assertEqual(notice["chatUnread"],{})
        status,_,login=request("POST","/api/native/v1/login",{"email":data["email"],"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        token=login["accessToken"]
        status,headers,native=request("GET","/api/native/v1"+base+"/chat",origin=None,bearer=token)
        self.assertEqual(status,200)
        self.assertEqual(headers.get(b"cache-control"),b"no-store")
        self.assertEqual(native["messages"][0],sent["message"])
        self.assertEqual(request("GET","/api/native/v1"+base+"/chat",bearer=token)[0],403)
        _,foreign_group=self.call("POST","/groups",{"name":"Synthetic foreign reply"},outsider,201)
        foreign_path="/groups/"+foreign_group["group"]["id"]+"/chat/send"
        _,foreign=self.call("POST",foreign_path,{"text":"Foreign secret","clientId":str(uuid4())},outsider)
        foreign_id=foreign["message"]["id"]
        self.call("POST",base+"/chat/send",{"text":"Invalid reference","clientId":str(uuid4()),"replyToId":foreign_id},client,409)
        self.call("POST",base+"/chat/send",{"text":"Invalid reference","clientId":str(uuid4()),"replyToId":True},client,400)
        reply_body={"text":"Native synthetic","clientId":str(uuid4()),"replyToId":mid}
        status,_,native_sent=request("POST","/api/native/v1"+base+"/chat/send",reply_body,origin=None,bearer=token)
        self.assertEqual(status,200)
        self.assertEqual(native_sent["message"]["replyTo"],{"id":mid,"available":True,"author":sent["message"]["author"],"text":"<synthetic>"})
        _,retry=self.call("POST",base+"/chat/send",reply_body,client);self.assertEqual(retry,native_sent)
        self.call("POST",base+"/chat/send",{**reply_body,"replyToId":None},client,409)
        _,all_messages=self.call("GET",base+"/chat",cookie=partner)
        self.assertEqual(all_messages["messages"][-1]["replyTo"],native_sent["message"]["replyTo"])
        _,older=self.call("GET",base+"/chat?before="+str(native_sent["message"]["id"]),cookie=trainer)
        self.assertEqual([m["id"] for m in older["messages"]],[mid])
        _,removed=self.call("POST",base+"/chat/remove",{"id":mid},trainer)
        self.assertTrue(removed["message"]["removed"])
        self.assertEqual(removed["message"]["text"],"")
        _,after_removal=self.call("GET",base+"/chat",cookie=partner)
        self.assertEqual(after_removal["messages"][-1]["replyTo"],{"id":mid,"available":False,"author":"","text":""})
        self.assertNotIn("<synthetic>",json.dumps(after_removal))
        self.call("POST",base+"/chat/send",{"text":"Reply to deleted","clientId":str(uuid4()),"replyToId":mid},client,409)
        _,same=self.call("POST",base+"/chat/send",body,client)
        self.assertEqual(same["message"]["id"],mid)
        self.assertTrue(same["message"]["removed"])
        _,notice=self.call("GET","/notifications",cookie=trainer)
        self.assertEqual(len(notice["notifications"]),1)
        self.assertEqual(notice["notifications"][0]["kind"],"chat_message")
        self.assertEqual(notice["chatUnread"],{group["group"]["id"]:1})
        self.call("POST",base+"/members/"+ca["id"]+"/status",{"action":"block"},trainer)
        _,notice=self.call("GET","/notifications",cookie=client)
        self.assertEqual(notice["notifications"],[])
        self.assertEqual(notice["chatUnread"],{})
        self.call("GET",base+"/chat",cookie=client,expected=404)
        self.call("POST",base+"/chat/send",body,client,404)
        self.assertEqual(request("GET","/api/native/v1"+base+"/chat",origin=None,bearer=token)[0],404)
        _,still=self.call("GET",base+"/chat",cookie=partner)
        self.assertEqual(len(still["messages"]),2)

    def test_registration_gate_and_origin(self):
        self.call("GET","/me",expected=401)
        data = self.registration("trainer")
        self.call("POST","/register",data,expected=403,origin="https://untrusted.example")
        with patch.object(accounts,"valid_code",return_value=False):
            self.call("POST","/register",data,expected=403)
        with patch.object(accounts,"valid_code",return_value=True):
            self.call("POST","/register",{**data,"email":"real@example.com"},expected=400)
            self.call("POST","/register",{**data,"kind":"owner"},expected=400)
            self.call("POST","/register",{**data,"kind":"client"},expected=400)
        self.call("POST","/register",expected=413,raw=b"x"*9000)

    def test_one_time_account_recovery(self):
        registration=self.registration("trainer")
        cookie,a=self.register(registration)
        email=registration["email"]
        self.call("POST","/recovery/create",{"password":PASSWORD},expected=401)
        self.call("POST","/recovery/create",{"password":PASSWORD},cookie,403,origin="https://invalid.example")
        self.call("POST","/recovery/create",{"password":"wrong-synthetic-password"},cookie,400)
        _,first=self.call("POST","/recovery/create",{"password":PASSWORD},cookie)
        status,_,login=request("POST","/api/native/v1/login",{"email":email,"password":PASSWORD},origin=None)
        self.assertEqual(status,200)
        token=login["accessToken"]
        status,_,second=request("POST","/api/native/v1/recovery/create",{"password":PASSWORD},origin=None,bearer=token)
        self.assertEqual(status,200)
        self.assertNotEqual(first["code"],second["code"])
        with db() as c:
            r=c.execute("SELECT code_hash FROM td_auth.account_recovery WHERE account_id=%s",(a["id"],)).fetchone()
            self.assertEqual(r["code_hash"],accounts.digest(second["code"]))
        body={"email":email,"code":second["code"],"password":"new-synthetic-password"}
        self.call("POST","/recovery/reset",{**body,"code":first["code"]},expected=400)
        self.call("POST","/recovery/reset",body,expected=403,origin="https://invalid.example")
        self.call("POST","/recovery/reset",{**body,"email":"other@example.test"},expected=400)
        status,_,reset=request("POST","/api/native/v1/recovery/reset",body,origin=None)
        self.assertEqual(status,200);self.assertEqual(reset,{"ok":True})
        self.call("GET","/me",cookie=cookie,expected=401)
        self.assertEqual(request("GET","/api/native/v1/me",origin=None,bearer=token)[0],401)
        self.call("POST","/recovery/reset",body,expected=400)
        self.call("POST","/login",{"email":email,"password":PASSWORD},expected=401)
        _,fresh=self.call("POST","/login",{"email":email,"password":body["password"]})
        self.assertEqual(fresh["account"]["id"],a["id"])

    def test_native_sessions_and_privacy(self):
        trainer_data = self.registration("trainer")
        trainer, a = self.register(trainer_data)
        outsider_data = self.registration("trainer")
        outsider, _ = self.register(outsider_data)
        _, group = self.call("POST", "/groups", {"name":"Native test"}, trainer, 201)
        gid = group["group"]["id"]
        _, inv = self.call("POST", "/groups/"+gid+"/invitations", {}, trainer, 201)
        client_data = self.registration("client", inv["token"])
        client, _ = self.register(client_data)
        def native(method, path, body=None, token=None, expected=200, **kw):
            status, headers, result = request(method, "/api/native/v1"+path, body,
                                              origin=kw.pop("origin", None), bearer=token, **kw)
            self.assertEqual(status, expected, result)
            self.assertEqual(headers.get(b"cache-control"), b"no-store")
            self.assertNotIn(b"set-cookie", headers)
            return result
        def credentials(data):
            return {"email":data["email"],"password":PASSWORD}
        native("POST", "/login", credentials(trainer_data), expected=403, origin="https://trenday.ru")
        native("POST", "/login", credentials(trainer_data), expected=403, cookie=trainer)
        native("POST", "/login", {**credentials(trainer_data),"password":"incorrect-password"}, expected=401)
        login = native("POST", "/login", credentials(trainer_data))
        token = login["accessToken"]
        self.assertEqual(login["expiresIn"], 14 * 86400)
        with db() as c:
            remaining = c.execute("SELECT extract(epoch FROM expires_at-now()) AS seconds FROM td_auth.native_sessions WHERE token_hash=%s",
                                  (accounts.digest(token),)).fetchone()["seconds"]
            self.assertAlmostEqual(float(remaining), login["expiresIn"], delta=60)
        self.assertEqual(native("GET", "/me", token=token)["account"]["id"], a["id"])
        self.assertEqual(native("GET", "/me", token=token)["groups"], [group["group"]])
        native("GET", "/me", token=token, expected=403, origin="https://trenday.ru")
        native("GET", "/me", token=token, expected=403, cookie=trainer)
        native("GET", "/me", token=trainer, expected=401)
        self.call("GET", "/me", cookie=token, expected=401)
        self.call("GET", "/me", bearer=token, expected=401)
        self.call("GET", "/me", cookie=trainer)
        native("GET", "/groups/"+gid, token=token)
        native("GET", "/groups/"+gid+"/calendar", token=token)
        ct = native("POST", "/login", credentials(client_data))["accessToken"]
        detail = native("GET", "/groups/"+gid, token=ct)
        self.assertNotIn("members", detail)
        self.assertNotIn("workSettings", detail)
        self.assertNotIn("invitations", detail)
        cal = native("GET", "/groups/"+gid+"/calendar", token=ct)
        self.assertEqual(cal["role"], "client")
        self.assertTrue(all(set(d)=={"date","sessions"} for d in cal["days"]))
        ot = native("POST", "/login", credentials(outsider_data))["accessToken"]
        native("GET", "/groups/"+gid, token=ot, expected=404)
        native("GET", "/groups/"+gid+"/calendar", token=ot, expected=404)
        self.call("POST", "/groups", {"name":"Forbidden"}, bearer=ct, expected=401)
        from datetime import date, timedelta
        monday = date.today()-timedelta(days=date.today().weekday())+timedelta(days=7)
        day = monday.isoformat()
        base = "/groups/"+gid
        work = {"timezone":"UTC","duration":60,"step":30,
                "days":[{"enabled":True,"start":"08:00","end":"18:00","breaks":[]} for _ in range(7)]}
        # Native mutations reuse the web authorization, validation and storage.
        for denied in (ct, ot):
            native("POST",base+"/rename",{"name":"Forbidden"},denied,404)
            native("POST",base+"/work-settings",work,denied,404)
        native("POST",base+"/rename",{"name":"Native renamed"},token)
        _, browser_group = self.call("GET",base,cookie=trainer)
        self.assertEqual(browser_group["group"]["name"],"Native renamed")
        native("POST",base+"/rename",{"name":"Mixed"},token,403,cookie=trainer)
        native("POST",base+"/work-settings",{**work,"timezone":"not/a/zone"},token,400)
        invalid_day = {"enabled":True,"start":"08:00","end":"18:00",
                       "breaks":[{"start":"12:00","end":"13:00"},{"start":"12:30","end":"14:00"}]}
        native("POST",base+"/work-settings",{**work,"days":[invalid_day]+work["days"][1:]},token,400)
        native("POST",base+"/work-settings",work,token,403,origin="https://trenday.ru")
        native("POST",base+"/work-settings",work,token)
        _, browser_group = self.call("GET",base,cookie=trainer)
        self.assertEqual(browser_group["workSettings"],work)
        client_id = native("GET","/me",token=ct)["account"]["id"]
        member = base+"/members/"+client_id+"/status"
        for denied in (ct, ot):
            native("POST",member,{"action":"block"},denied,404)
        native("POST",base+"/members/"+a["id"]+"/status",{"action":"block"},token,403)
        native("POST",member,{"action":"block"},token)
        native("GET",base,token=ct,expected=404)
        self.call("GET",base,cookie=client,expected=404)
        _, fresh = self.call("POST",base+"/invitations",{},trainer,201)
        native("POST","/join",{"invite":fresh["token"]},ct,403)
        native("POST",member,{"action":"unblock"},token)
        native("GET",base,token=ct)
        native("POST",member,{"action":"remove"},token)
        native("GET",base,token=ct,expected=404)
        native("POST","/join",{"invite":fresh["token"]},ct)
        native("GET",base,token=ct)
        path=base+"/calendar/exception"
        change={"date":day,"closed":False,"breaks":[{"start":"12:00","end":"13:00"}]}
        native("POST",path,change,ct,404)
        native("POST",path,change,ot,404)
        native("POST",path,change,token,403,origin="https://trenday.ru")
        native("POST",path,change,token,403,cookie=trainer)
        self.call("POST",path,change,bearer=token,expected=401)
        native("POST",path,change,token)
        _, browser = self.call("GET",base+"/calendar?week="+day,cookie=trainer)
        self.assertEqual(len(browser["days"][0]["slots"]),16)
        native("POST",path,{"date":day,"reset":True},token)
        self.assertEqual(len(native("GET",base+"/calendar?week="+day,token=token)["days"][0]["slots"]),19)
        requests_path=base+"/requests"
        format_path=base+"/members/"+client_id+"/training-type"
        week_body={"week":day}
        native("GET",requests_path+"?week="+day,token=ot,expected=404)
        native("GET",requests_path+"?week="+day,token=token,expected=403,origin="https://trenday.ru")
        native("POST",format_path,{"trainingType":"personal"},ct,404)
        native("POST",format_path,{"trainingType":"personal"},token)
        native("POST",requests_path+"/open",week_body,ct,404)
        native("POST",requests_path+"/open",week_body,token,201)
        native("POST",requests_path+"/open",week_body,token)
        native("POST",format_path,{"trainingType":"regular"},token,409)
        own=native("GET",requests_path+"?week="+day,token=ct)
        self.assertEqual(own["state"],"open")
        self.assertEqual(own["trainingType"],"personal")
        self.assertNotIn("clients",own)
        submission={**week_body,"revision":0,"noTraining":False,"selections":{day:["08:00","08:30"]}}
        native("POST",requests_path+"/submit",submission,token,403)
        native("POST",requests_path+"/submit",{**submission,"selections":{day:["17:30"]}},ct,400)
        first=native("POST",requests_path+"/submit",submission,ct)
        self.assertEqual(first["response"]["revision"],1)
        self.assertEqual(first["response"]["selections"],submission["selections"])
        native("POST",requests_path+"/submit",submission,ct,409)
        _, browser_requests=self.call("GET",requests_path+"?week="+day,cookie=trainer)
        self.assertEqual(browser_requests["clients"][0]["response"],first["response"])
        _, revised=self.call("POST",requests_path+"/submit",{**submission,"revision":1,"noTraining":True,"selections":{}},client)
        self.assertTrue(revised["response"]["noTraining"])
        self.assertEqual(native("GET",requests_path+"?week="+day,token=ct)["response"],revised["response"])
        native("POST",path,change,token,409)
        native("POST",base+"/work-settings",work,token,409)
        self.call("POST",base+"/work-settings",work,trainer,409)
        native("POST",requests_path+"/close",week_body,ct,404)
        native("POST",requests_path+"/close",week_body,token)
        native("POST",requests_path+"/submit",{**submission,"revision":2},ct,409)
        closed=native("GET",requests_path+"?week="+day,token=ct)
        self.assertEqual(closed["state"],"closed")
        self.assertNotIn("days",closed)
        self.assertEqual(closed["response"]["revision"],2)
        native("POST",requests_path+"/open",week_body,token,409)
        generation={**week_body,"revision":0,"capacity":3,"personalDays":[],"windowDuration":60}
        native("POST",base+"/schedule/generate",generation,ct,404)
        native("POST",base+"/schedule/generate",generation,token,403,origin="https://trenday.ru")
        generated=native("POST",base+"/schedule/generate",generation,token)["draft"]
        self.assertEqual(generated["requested"],0)
        self.assertEqual(generated["sessions"],[])
        _, browser=self.call("GET",requests_path+"?week="+day,cookie=trainer)
        self.assertEqual(browser["draft"],generated)
        clear={**week_body,"revision":generated["revision"],"operation":"clear"}
        native("POST",base+"/schedule/edit",clear,ct,404)
        native("POST",base+"/schedule/edit",clear,token,403,origin="https://trenday.ru")
        revised=native("POST",base+"/schedule/edit",clear,token)["draft"]
        self.assertEqual(revised["revision"],generated["revision"]+1)
        self.assertEqual(revised["status"],"manual")
        _, browser=self.call("GET",requests_path+"?week="+day,cookie=trainer)
        self.assertEqual(browser["draft"],revised)
        publishing={**week_body,"revision":revised["revision"],"publicationRevision":0,"acceptIncomplete":False}
        native("POST",base+"/schedule/publish",publishing,ct,404)
        native("POST",base+"/schedule/publish",publishing,token,403,origin="https://trenday.ru")
        published=native("POST",base+"/schedule/publish",publishing,token)
        _, browser=self.call("GET",requests_path+"?week="+day,cookie=trainer)
        self.assertEqual(browser["publication"],published["publication"])
        native("POST",base+"/schedule/withdraw",{**week_body,"publicationRevision":published["publication"]["revision"]},token)
        with db() as c:
            stored = c.execute("SELECT token_hash FROM td_auth.native_sessions WHERE token_hash=%s",
                               (accounts.digest(token),)).fetchone()
            self.assertEqual(stored["token_hash"], accounts.digest(token))
            self.assertNotEqual(stored["token_hash"], token)
        rotated = native("POST", "/login", credentials(trainer_data), token=token)["accessToken"]
        self.assertNotEqual(rotated, token)
        native("GET", "/me", token=token, expected=401)
        native("GET", "/me", token=rotated)
        with db() as c:
            c.execute("UPDATE td_auth.native_sessions SET expires_at=now() WHERE token_hash=%s",
                      (accounts.digest(ct),))
        native("GET", "/me", token=ct, expected=401)
        native("POST", "/logout", {}, token=rotated)
        native("POST", "/logout", {}, token=rotated)
        native("GET", "/me", token=rotated, expected=401)
        self.call("GET", "/me", cookie=trainer)

    def test_native_registration_and_group_management(self):
        def native(method, path, body=None, token=None, expected=200, **kw):
            status, headers, result = request(method, "/api/native/v1"+path, body,
                                              origin=kw.pop("origin", None), bearer=token, **kw)
            self.assertEqual(status, expected, result)
            self.assertEqual(headers.get(b"cache-control"), b"no-store")
            self.assertNotIn(b"set-cookie", headers)
            return result
        trainer = self.registration("trainer")
        with patch("backend.accounts.valid_code", side_effect=lambda code: code == CODE):
            native("POST", "/register", trainer, expected=403, origin="https://trenday.ru")
            native("POST", "/register", {**trainer, "testCode":"0000000000000000"}, expected=403)
            registered = native("POST", "/register", trainer)
            token = registered["accessToken"]
            native("POST", "/register", trainer, expected=409)
            group = native("POST", "/groups", {"name":"Native parity"}, token, 201)["group"]
            gid = group["id"]
            base = "/groups/"+gid
            invite = native("POST", base+"/invitations", {}, token, 201)
            client = self.registration("client", invite["token"])
            ct = native("POST", "/register", client)["accessToken"]
            native("POST", "/register", self.registration("client", invite["token"]), expected=400)
            native("POST", "/groups", {"name":"Forbidden"}, ct, 403)
            native("POST", base+"/invitations", {}, ct, 404)
            native("POST", base+"/invitations", {}, token, 403, origin="https://trenday.ru")
            invite2 = native("POST", base+"/invitations", {}, token, 201)
            native("POST", base+"/invitations/"+invite2["id"]+"/revoke", {}, token)
            native("POST", "/join", {"invite":invite2["token"]}, ct, 400)
            second = native("POST", "/register", self.registration("trainer"))["accessToken"]
            native("POST", base+"/invitations", {}, second, 404)
            invite3 = native("POST", base+"/invitations", {}, token, 201)
            self.assertEqual(native("POST", "/join", {"invite":invite3["token"]}, second)["groupId"], gid)
            native("POST", "/join", {"invite":invite3["token"]}, second, 400)
            _, web = self.call("POST", "/login", {"email":trainer["email"],"password":PASSWORD})
            self.assertEqual(web["account"]["id"], registered["account"]["id"])
            self.assertEqual(native("GET", "/me", token=ct)["groups"][0]["id"], gid)

    def test_persistent_rate_limit(self):
        bucket = "test:"+uuid4().hex
        accounts.rate((bucket,1))
        with self.assertRaises(accounts.HTTPException) as ctx:
            accounts.rate((bucket,1))
        self.assertEqual(ctx.exception.status_code,429)


if __name__ == "__main__":
    unittest.main()
