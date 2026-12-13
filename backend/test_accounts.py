"""Integration tests against the disposable PostgreSQL instance in CI."""
import asyncio
from http.cookies import SimpleCookie
import json
import os
import unittest
from unittest.mock import patch
from uuid import uuid4

from backend.app import app
from backend import accounts
from backend.accounts_db import db, initialize

PASSWORD = "synthetic-only-password"
CODE = "0123456789abcdef"


def request(method, path, body=None, cookie=None, origin="https://trenday.ru", raw=None):
    route, _, query = path.partition("?")
    async def perform():
        messages = []
        sent = False
        payload = raw if raw is not None else (json.dumps(body).encode() if body is not None else b"")
        headers = [(b"host", b"trenday.ru"), (b"origin", origin.encode()),
                   (b"content-type", b"application/json")]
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
        trainer, a = self.register(self.registration("trainer"))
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

    def test_persistent_rate_limit(self):
        bucket = "test:"+uuid4().hex
        accounts.rate((bucket,1))
        with self.assertRaises(accounts.HTTPException) as ctx:
            accounts.rate((bucket,1))
        self.assertEqual(ctx.exception.status_code,429)


if __name__ == "__main__":
    unittest.main()
