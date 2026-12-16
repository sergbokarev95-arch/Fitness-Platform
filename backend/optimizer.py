"""Bounded deterministic CP-SAT weekly draft. No database or publication."""
from collections import defaultdict
from time import monotonic
from ortools.sat.python import cp_model


def overlap(a,b):
    return a["a"] < b["b"] and b["a"] < a["b"]


def draft_detail(visit, candidates, sessions, capacity):
    """Describe this solution only. Never return other groups' reservations."""
    if not candidates:
        return "unavailable"
    reasons=set()
    for slot, _ in candidates:
        busy=next((s for s in sessions if overlap(slot,s)),None)
        if busy is None:
            return "conflict"  # A time-limited solution may still have room.
        if busy["trainingType"]=="window":
            reasons.add("window")
        elif busy["trainingType"]=="personal":
            reasons.add("personal")
        elif busy["a"]!=slot["a"] or visit["trainingType"]=="personal":
            reasons.add("occupied")
        elif len(busy["members"])>=capacity:
            reasons.add("full")
        else:
            return "conflict"
    return next(iter(reasons)) if len(reasons)==1 else "occupied"


def solve(visits, slots, windows, personal_days, occupied, trainer, capacity=3, seconds=4):
    # All a/b fields are absolute UTC minutes. Each visit is one client/day.
    if capacity not in (1,2,3) or len(visits)>700:
        raise ValueError("model limit")
    deadline=monotonic()+seconds
    model=cp_model.CpModel()
    by_day=defaultdict(list)
    for s in slots:
        if not any(trainer in o["people"] and overlap(s,o) for o in occupied):
            by_day[s["date"]].append(s)
    choices=defaultdict(list)
    edges=defaultdict(list)
    sessions=[]
    intervals=[]
    people=defaultdict(list)
    def interval(s,present):
        return model.new_optional_fixed_size_interval_var(s["a"],s["b"]-s["a"],present,"")
    def add_session(s,kind,eligible):
        if not eligible:return
        present=model.new_bool_var("")
        assigns=[]
        for i in eligible:
            x=model.new_bool_var("")
            assigns.append((i,x))
            choices[i].append(x)
            edges[i].append((s,x))
            people[visits[i]["id"]].append(interval(s,x))
        n=sum(x for _,x in assigns)
        model.add(n>=present)
        model.add(n<=(1 if kind=="personal" else capacity)*present)
        pair=model.new_bool_var("")
        if kind=="regular":
            model.add(n==2).only_enforce_if(pair)
            model.add(n!=2).only_enforce_if(pair.Not())
        else:model.add(pair==0)
        sessions.append((s,kind,present,assigns,pair))
        intervals.append(interval(s,present))
    visits_by_day=defaultdict(list)
    for i,v in enumerate(visits):visits_by_day[v["date"]].append(i)
    for day,items in sorted(by_day.items()):
        for s in items:
            eligible=[i for i in visits_by_day[day] if s["start"] in visits[i]["times"] and
                      not any(visits[i]["id"] in o["people"] and overlap(s,o) for o in occupied)]
            for kind in ("regular","personal"):
                add_session(s,kind,[i for i in eligible if visits[i]["trainingType"]==kind])
            if sum(len(x) for x in choices.values())>30000:raise ValueError("model limit")
    for xs in choices.values():model.add(sum(xs)<=1)
    for xs in people.values():model.add_no_overlap(xs)
    personal=[]
    for day in personal_days:
        options=[]
        for s in windows:
            if s["date"]!=day or any(trainer in o["people"] and overlap(s,o) for o in occupied):continue
            before=[p for t,_,p,_,_ in sessions if t["date"]==day and t["b"]<=s["a"]]
            after=[p for t,_,p,_,_ in sessions if t["date"]==day and t["a"]>=s["b"]]
            if not before or not after:continue
            x=model.new_bool_var("")
            model.add_bool_or(before).only_enforce_if(x)
            model.add_bool_or(after).only_enforce_if(x)
            intervals.append(interval(s,x));options.append(x);personal.append((s,x))
        if options:model.add(sum(options)<=1)
    model.add_no_overlap(intervals)
    # Idle time = span of used intervals minus total occupied duration, per local day.
    idle=[]
    for day in sorted(by_day):
        uses=[(s,p) for s,_,p,_,_ in sessions if s["date"]==day]+[(s,p) for s,p in personal if s["date"]==day]
        if not uses:continue
        lo=min(s["a"] for s,_ in uses); hi=max(s["b"] for s,_ in uses)
        starts=[hi+(s["a"]-hi)*p for s,p in uses]
        ends=[lo+(s["b"]-lo)*p for s,p in uses]
        first=model.new_int_var(lo,hi,"");last=model.new_int_var(lo,hi,"")
        model.add_min_equality(first,starts);model.add_max_equality(last,ends)
        span=model.new_int_var(0,hi-lo,"");model.add_max_equality(span,[last-first,0])
        idle.append(span-sum((s["b"]-s["a"])*p for s,p in uses))
    # Lexicographic objectives; only lock a level when its optimum is proven.
    levels=[sum(x for xs in choices.values() for x in xs),
            sum(x for _,x in personal),sum(pair for _,_,_,_,pair in sessions),
            -sum(p for _,kind,p,_,_ in sessions if kind=="regular"),
            -sum(idle),
            -sum((int(s["start"][:2])*60+int(s["start"][3:]))*x for s,_,_,xs,_ in sessions for _,x in xs)]
    best=None; proven=0
    for objective in levels:
        remaining=deadline-monotonic()
        if remaining<=0:break
        model.maximize(objective)
        solver=cp_model.CpSolver()
        solver.parameters.max_time_in_seconds=remaining
        solver.parameters.num_search_workers=1
        solver.parameters.random_seed=0
        status=solver.solve(model)
        if status not in (cp_model.OPTIMAL,cp_model.FEASIBLE):break
        best=solver
        if status!=cp_model.OPTIMAL:break
        proven+=1
        model.add(objective==round(solver.objective_value))
        model.clear_hints()
        for _,_,p,xs,pair in sessions:
            model.add_hint(p,solver.value(p));model.add_hint(pair,solver.value(pair))
            for _,x in xs:model.add_hint(x,solver.value(x))
        for _,x in personal:model.add_hint(x,solver.value(x))
    if best is None:return None
    assigned=set();result=[]
    for s,kind,p,xs,_ in sessions:
        if best.value(p):
            members=[i for i,x in xs if best.value(x)]
            assigned.update(members)
            result.append({**s,"trainingType":kind,"members":[{"id":visits[i]["id"],"name":visits[i]["name"]} for i in members]})
    for s,p in personal:
        if best.value(p):result.append({**s,"trainingType":"window","members":[]})
    missing=[{"id":v["id"],"name":v["name"],"date":v["date"],"times":v["times"],
              "detail":draft_detail(v,edges[i],result,capacity),
              "reason":"conflict" if choices[i] else "unavailable"} for i,v in enumerate(visits) if i not in assigned]
    window_dates={s["date"] for s in result if s["trainingType"]=="window"}
    return {"status":"optimal" if proven==len(levels) else "feasible","provenLevels":proven,
            "sessions":sorted(result,key=lambda s:(s["a"],s["b"])),
            "unassigned":missing,"requested":len(visits),"assigned":len(assigned),
            "missingWindows":[d for d in personal_days if d not in window_dates]}
