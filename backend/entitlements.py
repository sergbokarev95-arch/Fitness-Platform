"""Reconstruct ordinary credits from unreversed receipts and net session debits."""
from heapq import heappush, heappop


def allocate(receipts, days, today):
    # All dates are canonical ISO local dates. Assign the earliest usable
    # expiry first, preserving unlimited per-session credits for other dates.
    unlimited = sum(r["units"] for r in receipts if not r["periodStart"])
    periods = sorted((r["periodStart"], r["periodEnd"], r["units"])
                     for r in receipts if r["periodStart"])
    active = []
    pos = unmatched = 0
    for day in sorted(d for d in days if d):
        while pos < len(periods) and periods[pos][0] <= day:
            _, end, units = periods[pos]
            heappush(active, (end, units))
            pos += 1
        while active and active[0][0] < day:
            heappop(active)
        if active:
            end, units = heappop(active)
            if units > 1:
                heappush(active, (end, units - 1))
        elif unlimited:
            unlimited -= 1
        else:
            unmatched += 1
    unmatched += days.count(None)
    available = unlimited + sum(n for end, n in active if end >= today)
    future = 0
    for start, end, units in periods[pos:]:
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


def balance(c, gid, aid, today, *, extra_day=None, exclude=None):
    receipts = c.execute("""SELECT DISTINCT ON (receipt_id) receipt_id,kind,payload
        FROM td_auth.payment_events WHERE group_id=%s AND account_id=%s
        ORDER BY receipt_id,revision DESC""", (gid, aid)).fetchall()
    rows = c.execute("""WITH debits AS (
        SELECT week,session_id FROM td_auth.attendance_charge_events
        WHERE group_id=%s AND account_id=%s GROUP BY week,session_id HAVING SUM(delta)=1
        )
        SELECT (SELECT item->>'date' FROM jsonb_array_elements(p.payload->'sessions') AS item
                WHERE item->>'id'=d.session_id::text LIMIT 1) AS day
        FROM debits d LEFT JOIN LATERAL (
            SELECT payload FROM td_auth.schedule_publications
            WHERE group_id=%s AND week=d.week ORDER BY revision DESC LIMIT 1
        ) p ON true""", (gid, aid, gid)).fetchall()
    days = [r["day"] for r in rows]
    if extra_day:
        days.append(extra_day)
    return allocate([r["payload"] for r in receipts if r["kind"]=="receipt"
                     and r["receipt_id"] != exclude], days, today)
