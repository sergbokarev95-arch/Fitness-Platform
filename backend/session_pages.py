"""Stable descending order for published session history."""
from uuid import UUID
from backend.accounts import fail


def session_boundary(before):
    if before is None:
        return 9223372036854775807, UUID(int=(1 << 128)-1)
    try:
        minute, sid = before.split(".")
        minute = int(minute)
        if not -(1 << 63) <= minute < (1 << 63):
            raise ValueError()
        return minute, UUID(sid)
    except ValueError:
        fail(400, "Некорректная граница истории занятий.")


def session_cursor(rows):
    if len(rows) <= 100:
        return None
    last = rows[99]["s"]
    return f"{last['a']}.{last['id']}"
