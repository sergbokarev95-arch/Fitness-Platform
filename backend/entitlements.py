"""Reconstruct ordinary credits from unreversed receipts and net session debits."""
from heapq import heappush, heappop


def allocate(receipts, days, today, *, assigned=None):
    # All dates are canonical ISO local dates. Assign the earliest usable
    # expiry first, preserving unlimited per-session credits for other dates.
    unlimited = sum(r["units"] for r in receipts if not r["periodStart"])
    periods = sorted((r["periodStart"], r["periodEnd"], r["units"], i)
                     for i,r in enumerate(receipts) if r["periodStart"])
    if assigned is not None:
        prepaid = iter((i,r["units"]) for i,r in enumerate(receipts) if not r["periodStart"])
        left = 0
    active = []
    pos = unmatched = 0
    for day in sorted(d for d in days if d):
        while pos < len(periods) and periods[pos][0] <= day:
            _, end, units, i = periods[pos]
            heappush(active, (end, units, i))
            pos += 1
        while active and active[0][0] < day:
            heappop(active)
        if active:
            end, units, i = heappop(active)
            if units > 1:
                heappush(active, (end, units - 1, i))
        elif unlimited:
            unlimited -= 1
            if assigned is not None:
                if not left:
                    i,left = next(prepaid)
                units = left
                left -= 1
        else:
            unmatched += 1
            if assigned is not None:
                assigned.append(None)
            continue
        if assigned is not None:
            receipt = receipts[i]
            # Split subscription kopecks exactly across its units.
            price, remainder = divmod(receipt["amountMinor"],receipt["units"])
            assigned.append(price + (receipt["units"]-units < remainder))
    unmatched += days.count(None)
    available = unlimited + sum(n for end, n, _ in active if end >= today)
    future = 0
    for start, end, units, _ in periods[pos:]:
        if start > today:
            future += units
        elif end >= today:
            available += units
    # Pre-period accounting allowed debits outside the validity interval.
    # Preserve the journal and flag those accounts for explicit correction.
    expired = sum(r["units"] for r in receipts) - available - future - len(days) + unmatched
    return dict(usedUnits=len(days), remainingUnits=available if not unmatched else 0,
                expiredUnits=expired, futureUnits=future, unmatchedUnits=unmatched,
                prepaidUnits=unlimited)


def balance(c, gid, aid, today, *, extra_day=None, exclude=None, prices=None):
    receipts = c.execute("""SELECT DISTINCT ON (receipt_id) receipt_id,kind,payload
        FROM td_auth.payment_events WHERE group_id=%s AND account_id=%s
        ORDER BY receipt_id,revision DESC""", (gid, aid)).fetchall()
    rows = c.execute("""WITH debits AS (
        SELECT week,session_id FROM td_auth.attendance_charge_events
        WHERE group_id=%s AND account_id=%s GROUP BY week,session_id HAVING SUM(delta)=1
        )
        SELECT d.session_id, (SELECT item->>'date' FROM jsonb_array_elements(p.payload->'sessions') AS item
                WHERE item->>'id'=d.session_id::text LIMIT 1) AS day
        FROM debits d LEFT JOIN LATERAL (
            SELECT payload FROM td_auth.schedule_publications
            WHERE group_id=%s AND week=d.week ORDER BY revision DESC LIMIT 1
        ) p ON true""", (gid, aid, gid)).fetchall()
    days = [r["day"] for r in rows]
    if extra_day:
        days.append(extra_day)
    valid = [r["payload"] for r in receipts if r["kind"]=="receipt" and r["receipt_id"] != exclude]
    assigned = None
    if prices is not None:
        # Ordinary debits have no receipt FK. Use oldest payment first for equal priority.
        valid.sort(key=lambda r:r.get("paidOn",""))
        assigned = []
    result = allocate(valid,days,today,assigned=assigned)
    if prices is not None:
        ordered = sorted((r["day"],str(r["session_id"])) for r in rows if r["day"])
        prices.update({sid:amount for (_,sid),amount in zip(ordered,assigned) if amount is not None})
    return result


def diary_credits(c, gid, sessions, marks):
    """Can a single debit be made on this date? This preview never reserves units."""
    slots = [s for s in sessions if s["trainingType"] == "regular"]
    ids = list({m["id"] for s in slots for m in s["members"]})
    if not ids:
        return {}
    receipts = {aid: [] for aid in ids}
    days = {aid: [] for aid in ids}
    for row in c.execute("""SELECT DISTINCT ON (account_id,receipt_id) account_id,kind,payload
            FROM td_auth.payment_events WHERE group_id=%s AND account_id=ANY(%s::uuid[])
            ORDER BY account_id,receipt_id,revision DESC""", (gid, ids)).fetchall():
        if row["kind"] == "receipt":
            receipts[str(row["account_id"])].append(row["payload"])
    for row in c.execute("""WITH debits AS (
            SELECT account_id,week,session_id FROM td_auth.attendance_charge_events
            WHERE group_id=%s AND account_id=ANY(%s::uuid[])
            GROUP BY account_id,week,session_id HAVING SUM(delta)=1
        ), latest AS (
            SELECT DISTINCT ON (week) week,payload FROM td_auth.schedule_publications
            WHERE group_id=%s AND week IN (SELECT week FROM debits) ORDER BY week,revision DESC
        )
        SELECT d.account_id,(SELECT s->>'date' FROM jsonb_array_elements(p.payload->'sessions') s
            WHERE s->>'id'=d.session_id::text LIMIT 1) AS day
        FROM debits d LEFT JOIN latest p USING (week)""", (gid, ids, gid)).fetchall():
        days[str(row["account_id"])].append(row["day"])
    available = {}
    result = {}
    for s in slots:
        sid, day = s["id"], s["date"]
        charged = marks.get(sid, {}).get("charges", {})
        for member in s["members"]:
            aid = member["id"]
            if charged.get(aid):
                continue
            key = (aid, day)
            if key not in available:
                available[key] = not allocate(receipts[aid], days[aid] + [day], day)["unmatchedUnits"]
            result.setdefault(sid, {})[aid] = available[key]
    return result
