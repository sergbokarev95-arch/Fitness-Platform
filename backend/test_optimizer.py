import unittest
from backend.optimizer import solve,overlap

DAY="2027-01-04"
NEXT="2027-01-05"
def slot(start,end,day=DAY,offset=0):
    def m(t):return int(t[:2])*60+int(t[3:])+offset
    return {"date":day,"start":start,"end":end,"a":m(start),"b":m(end)}
def visit(id,times,day=DAY,kind="regular"):
    return {"id":id,"name":id,"date":day,"times":times,"trainingType":kind}
def run(v,s,windows=(),days=(),occupied=(),capacity=3):
    return solve(v,s,windows,days,occupied,"trainer",capacity,seconds=4)
class OptimizerTests(unittest.TestCase):
    def test_draft_details(self):
        from backend.optimizer import draft_detail
        a=slot("08:00","09:00")
        b=slot("09:00","10:00")
        v=visit("a",["08:00","09:00"])
        full={**a,"trainingType":"regular","members":[{},{}]}
        personal={**b,"trainingType":"personal"}
        def detail(sessions,options=(a,),client=v):
            return draft_detail(client,[(s,None) for s in options],sessions,2)
        self.assertEqual(detail([full]),"full")
        self.assertEqual(detail([full],client={**v,"trainingType":"personal"}),"occupied")
        self.assertEqual(detail([personal],[b]),"personal")
        self.assertEqual(detail([{**a,"trainingType":"window"}]),"window")
        self.assertEqual(detail([full,personal],[a,b]),"occupied")
        self.assertEqual(detail([full],[slot("08:30","09:30")]),"occupied")
        self.assertEqual(detail([full],[a,b]),"conflict")
        self.assertEqual(detail([{**full,"members":[{}]}]),"conflict")
        self.assertEqual(detail([],[]),"unavailable")

    def test_pairs_and_alternatives(self):
        slots=[slot("08:00","09:00"),slot("08:30","09:30"),slot("09:00","10:00"),
               slot("08:00","09:00",NEXT,1440)]
        visits=[visit("a",["08:00","08:30","09:00"]),visit("b",["08:00"]),visit("c",["09:00"]),
                visit("d",["09:00"]),visit("a",["08:00"],NEXT)]
        result=run(visits,slots)
        self.assertEqual(result["assigned"],5)
        self.assertEqual([len(s["members"]) for s in result["sessions"]],[2,2,1])
        self.assertEqual(result["status"],"optimal")
        self.assertFalse(any(overlap(a,b) for i,a in enumerate(result["sessions"]) for b in result["sessions"][i+1:]))
    def test_personal_and_cross_group(self):
        slots=[slot("08:00","09:00"),slot("08:30","09:30"),slot("09:00","10:00")]
        visits=[visit("a",["08:00","08:30","09:00"],kind="personal"),visit("b",["09:00"]),visit("c",["09:00"])]
        result=run(visits,slots,occupied=[{"a":480,"b":540,"people":{"trainer"}}])
        self.assertEqual(result["assigned"],2)
        self.assertTrue(all(s["a"]>=540 for s in result["sessions"]))
        result=run(visits,slots,occupied=[{"a":540,"b":600,"people":{"a"}}])
        self.assertEqual(result["assigned"],3)
        self.assertEqual([len(s["members"]) for s in result["sessions"] if s["trainingType"]=="personal"],[1])
    def test_window_does_not_sacrifice_visits(self):
        slots=[slot("08:00","09:00"),slot("09:00","10:00"),slot("10:00","11:00")]
        windows=[slot("09:00","10:00")]
        v=[visit("a",["08:00"]),visit("b",["10:00"])]
        result=run(v,slots,windows,[DAY])
        self.assertEqual(result["missingWindows"],[])
        self.assertEqual(result["assigned"],2)
        self.assertIn("window",[s["trainingType"] for s in result["sessions"]])
        result=run(v+[visit("c",["09:00"])],slots,windows,[DAY])
        self.assertEqual(result["assigned"],3)
        self.assertEqual(result["missingWindows"],[DAY])
    def test_capacity_and_missing(self):
        slots=[slot("17:00","18:00")]
        v=[visit("a",["17:00"]),visit("b",["17:00"]),visit("c",["17:00"]),visit("d",["17:30"])]
        result=run(v,slots,capacity=2)
        self.assertEqual(result["assigned"],2)
        self.assertEqual(len(result["unassigned"]),2)
        self.assertCountEqual([v["detail"] for v in result["unassigned"]],["full","unavailable"])
        self.assertEqual(next(x for x in result["unassigned"] if x["id"]=="d")["reason"],"unavailable")
    def test_empty(self):
        result=run([],[])
        self.assertEqual(result["assigned"],0)
        self.assertEqual(result["sessions"],[])


class ManualDraftTests(unittest.TestCase):
    def setUp(self):
        from backend.schedules import manual_payload
        self.edit=manual_payload
        self.slots=[slot("08:00","09:00"),slot("08:30","09:30"),slot("09:00","10:00"),slot("10:00","11:00")]
        self.visits=[visit("a",["08:00","08:30","09:00"]),visit("b",["08:30","09:00"]),visit("c",["10:00"],kind="personal")]
        self.prev={"revision":1,"capacity":2,"sessions":[{**self.slots[0],"trainingType":"regular","members":[{"id":"a","name":"a"}]}]}
    def change(self,op="add",time="09:00",kind="regular",members=None,occupied=None):
        return self.edit(self.prev,self.visits,self.slots,[],[],occupied or [],"trainer",op,0,DAY,time,kind,members if members is not None else ["b"])
    def test_move_and_remove(self):
        result=self.change("replace",members=["a","b"])
        self.assertEqual(result["assigned"],2)
        self.assertEqual(result["status"],"manual")
        self.assertEqual(result["sessions"][0]["start"],"09:00")
        self.assertEqual(self.prev["sessions"][0]["start"],"08:00")
        self.assertEqual(self.change("delete")["assigned"],0)
    def test_conflicts_and_membership(self):
        from fastapi import HTTPException
        for kwargs in [{"time":"08:30"},{"members":["a"]},{"members":["c"]},{"kind":"personal","members":["a","b"]},{"members":["unknown"]},{"occupied":[{"a":540,"b":600,"people":{"trainer"}}]},{"occupied":[{"a":540,"b":600,"people":{"b"}}]}]:
            with self.subTest(kwargs=kwargs),self.assertRaises(HTTPException) as ctx:
                self.change(**kwargs)
            self.assertEqual(ctx.exception.status_code,409)
        self.assertEqual(self.change(time="10:00",kind="personal",members=["c"])["assigned"],2)


    def test_atomic_merge_and_split(self):
        from fastapi import HTTPException
        def edit(prev,op,index=0,start=None,members=None,target=None,occupied=None):
            return self.edit(prev,self.visits,self.slots,[],[],occupied or [],"trainer",op,index,None,start,None,members or [],target)
        separate={**self.prev,"sessions":[*self.prev["sessions"],{**self.slots[2],"trainingType":"regular","members":[{"id":"b","name":"b"}]}]}
        merged=edit(separate,"merge",target=1)
        self.assertEqual(len(separate["sessions"]),2)
        self.assertEqual(len(merged["sessions"]),1)
        self.assertEqual(merged["sessions"][0]["start"],"09:00")
        self.assertEqual(merged["assigned"],2)
        split=edit(merged,"split",start="08:00",members=["a"])
        self.assertEqual([(s["start"],[m["id"] for m in s["members"]]) for s in split["sessions"]],[("08:00",["a"]),("09:00",["b"])])
        self.assertEqual(split["assigned"],2)
        for args in [
            (separate,"merge",{"target":0}), (separate,"merge",{"index":1,"target":0}),
            ({**separate,"capacity":1},"merge",{"target":1}),
            (merged,"split",{"start":"08:30","members":["a"]}),
            (merged,"split",{"start":"08:00","members":["b"]}),
            (merged,"split",{"start":"08:00","members":["unknown"]}),
            (merged,"split",{"start":"08:00","members":["a"],"occupied":[{"a":480,"b":540,"people":{"trainer"}}]}),
            ({**separate,"sessions":[{**separate["sessions"][0],"trainingType":"personal"},separate["sessions"][1]]},"merge",{"target":1})
        ]:
            with self.subTest(args=args),self.assertRaises(HTTPException):
                edit(args[0],args[1],**args[2])
        self.assertEqual(len(merged["sessions"][0]["members"]),2)


    def test_atomic_swap(self):
        from fastapi import HTTPException
        visits=[visit("a",["08:00","09:00"]),visit("b",["08:00","09:00"],kind="personal")]
        separate={**self.prev,"sessions":[self.prev["sessions"][0],{**self.slots[2],"trainingType":"personal","members":[{"id":"b","name":"b"}]}]}
        def swap(prev=separate,available=visits,target=1,occupied=None):
            return self.edit(prev,available,self.slots,[],[],occupied or [],"trainer","swap",0,None,None,None,[],target)
        result=swap()
        self.assertEqual([(s["start"],s["trainingType"],[m["id"] for m in s["members"]]) for s in result["sessions"]],
                         [("08:00","personal",["b"]),("09:00","regular",["a"])])
        self.assertEqual(result["assigned"],2)
        self.assertEqual(separate["sessions"][0]["start"],"08:00")
        self.assertEqual(separate["sessions"][1]["start"],"09:00")
        for kwargs in [
            {"target":0},{"target":True},{"target":2},
            {"available":[visits[0],visit("b",["09:00"],kind="personal")]},
            {"available":[visit("a",["08:00"]),visits[1]]},
            {"occupied":[{"a":540,"b":600,"people":{"a"}}]},
            {"prev":{**separate,"sessions":[separate["sessions"][0],{**separate["sessions"][1],"date":NEXT}]}},
            {"prev":{**separate,"sessions":[separate["sessions"][0],{**separate["sessions"][1],"trainingType":"window","members":[]}]}},
        ]:
            with self.subTest(kwargs=kwargs),self.assertRaises(HTTPException):
                swap(**kwargs)
        self.assertEqual(separate["sessions"][0]["start"],"08:00")
        self.assertEqual(separate["sessions"][1]["start"],"09:00")


class PublicationProjectionTests(unittest.TestCase):
    def test_only_own_sessions_and_partner_names(self):
        from backend.schedules import client_sessions,can_withdraw
        def s(id,a,kind,ids):
            return {"id":id,"date":DAY,"start":"08:00","end":"09:00","a":a,"b":a+60,"trainingType":kind,"members":[{"id":i,"name":i.upper()} for i in ids]}
        pub={"state":"published","sessions":[s("s1",480,"regular",["a","b"]),s("s2",540,"personal",["c"]),s("s3",600,"window",[])]}
        mine=client_sessions(pub,"a",{"a","b","c"})
        self.assertEqual(mine,[{"id":"s1","date":DAY,"start":"08:00","end":"09:00","trainingType":"regular","partners":["B"]}])
        self.assertEqual(client_sessions(pub,"b",{"a","b","c"})[0]["partners"],["A"])
        self.assertEqual(client_sessions(pub,"a",{"a","c"})[0]["partners"],[])
        self.assertEqual(client_sessions(pub,"c",{"a","b","c"})[0]["partners"],[])
        self.assertEqual(client_sessions(pub,"d",{"a","b","c","d"}),[])
        self.assertEqual(client_sessions({**pub,"state":"withdrawn"},"a",{"a","b"}),[])
        self.assertTrue(can_withdraw(pub,479))
        self.assertFalse(can_withdraw(pub,480))


class PublishedAmendmentTests(unittest.TestCase):
    def test_replace_member_with_explicit_availability_override(self):
        from backend.schedules import replace_published_member
        from fastapi import HTTPException
        first={**slot("08:00","09:00"),"id":"first","trainingType":"regular","members":[{"id":"a","name":"A"},{"id":"b","name":"B"}]}
        second={**slot("10:00","11:00"),"id":"second","trainingType":"regular","members":[{"id":"d","name":"D"}]}
        pub={"sessions":[first,second]}
        candidate={"id":"c","name":"C","trainingType":"regular"}
        slots=[slot("08:00","09:00"),slot("10:00","11:00")]
        def update(member=candidate,confirmed=True,visits=(),occupied=(),now=479,slots=slots,capacity=2):
            return replace_published_member(pub,"first","a",member,confirmed,visits,slots,occupied,"trainer",now,capacity)
        active,cancelled=update()
        self.assertEqual(active[0]["members"],[{"id":"c","name":"C"},{"id":"b","name":"B"}])
        self.assertEqual(active[0]["start"],first["start"])
        self.assertEqual(active[1],second)
        self.assertEqual(first["members"][0]["id"],"a")
        self.assertEqual(cancelled,[])
        self.assertEqual(update(confirmed=False,visits=[visit("c",["08:00"])])[0],active)
        for args in [
            {"confirmed":False},{"member":None},{"member":{**candidate,"id":"b"}},
            {"member":{**candidate,"id":"d"}},{"member":{**candidate,"trainingType":"personal"}},
            {"occupied":[{"a":480,"b":540,"people":{"c"}}]},{"now":480},{"slots":[]},{"capacity":1}
        ]:
            with self.subTest(args=args),self.assertRaises(HTTPException):
                update(**args)

    def test_move_cancel_and_preserve_unrelated_sessions(self):
        from backend.schedules import revise_session
        from fastapi import HTTPException
        first={**slot("08:00","09:00"),"id":"first","trainingType":"regular","members":[{"id":"a","name":"A"}]}
        second={**slot("10:00","11:00"),"id":"second","trainingType":"regular","members":[{"id":"b","name":"B"}]}
        pub={"sessions":[first,second]}
        visits=[visit("a",["08:00","09:00","10:00"])]
        slots=[slot("09:00","10:00"),slot("10:00","11:00")]
        def change(op="move",start="09:00",now=479,occupied=(),visits=visits):
            return revise_session(pub,"first",op,DAY,start,visits,slots,[],occupied,"trainer",now)
        active,cancelled=change()
        self.assertEqual(active[0]["id"],"first")
        self.assertEqual(active[0]["changes"],[{"date":DAY,"start":"08:00","end":"09:00"}])
        self.assertEqual(active[1],second)
        self.assertEqual(pub["sessions"][0],first)
        self.assertEqual(cancelled,[])
        active,cancelled=change("cancel")
        self.assertEqual(active,[second])
        self.assertTrue(cancelled[0]["cancelled"])
        for kw in [{"now":480},{"start":"10:00"},{"visits":[]},{"occupied":[{"a":540,"b":600,"people":{"a"}}]}]:
            with self.subTest(kw=kw),self.assertRaises(HTTPException):
                change(**kw)
        with self.assertRaises(HTTPException):
            change("cancel",now=480)


class DiaryCalendarTests(unittest.TestCase):
    def test_swap_atomic_preserves_people_ids_and_other_intervals(self):
        from backend.schedules import swap_lessons
        from fastapi import HTTPException
        a,b=slot("09:00","10:00"),slot("13:00","14:00")
        left={**a,"id":"a","members":[{"id":"u"}],"trainingType":"regular"}
        right={**b,"id":"b","members":[{"id":"v"}],"trainingType":"personal"}
        pub={"sessions":[left,right]}
        def swap(now=0,busy=(),available=(a,b)):
            return swap_lessons(pub,left,right,available,busy,"trainer",now,{"u","v"})
        result=swap()
        self.assertEqual([(v["id"],v["start"],v["members"][0]["id"]) for v in result],[("b","09:00","v"),("a","13:00","u")])
        self.assertEqual(left["start"],"09:00")
        self.assertEqual(result[0]["changes"][0]["start"],"13:00")
        for args in ({"now":a["a"]},{"available":[a]},{"busy":[{**b,"people":{"u"}}]}):
            with self.assertRaises(HTTPException):swap(**args)

    def test_manual_length_respects_break_and_hours(self):
        from backend.schedules import lesson_length,lesson_resolver
        from fastapi import HTTPException
        from unittest.mock import Mock
        db=Mock()
        db.execute.return_value.fetchone.return_value=None
        settings={"timezone":"UTC","step":30,"duration":60,"days":[{"enabled":True,"start":"08:00","end":"17:00","breaks":[{"start":"12:00","end":"13:00"}]}]*7}
        resolve=lesson_resolver(db,"g",settings)
        length=lesson_length({"lessonMinutes":90},"addPersonal")
        self.assertEqual(resolve(slot("09:00","10:00"),length)["end"],"10:30")
        for at in ("11:00","16:00"):
            with self.assertRaises(HTTPException):resolve(slot(at,"17:00"),length)
        with self.assertRaises(HTTPException):lesson_length({"lessonMinutes":True},"addRegular")
