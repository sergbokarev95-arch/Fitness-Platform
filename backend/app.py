"""Technical TrenDay backend; no real user data."""
import os
import asyncio
from contextlib import closing, asynccontextmanager

import psycopg
from fastapi import FastAPI, HTTPException
from backend.version import VERSION
from backend.pwa import router as pwa_router
from backend.push_probe import router as push_router
from backend.accounts import router as accounts_router, native_router
from backend.accounts_db import initialize
import backend.calendar  # register calendar routes before including accounts_router
import backend.requests  # register weekly collection routes
import backend.schedules  # trainer-only schedule drafts
import backend.chat  # group-only message routes
import backend.notifications  # recipient-only notification history
import backend.attendance  # actual attendance, separate from billing
import backend.tariffs  # versioned group tariff terms only
import backend.payments  # external receipts and corrections
import backend.health_forms  # isolated, explicitly consented synthetic questionnaire
import backend.exercises  # group-scoped exercise catalogue
import backend.programs  # individual dated training plans and actual execution
import backend.progress  # private measurements and actual workload history
from backend.delivery import delivery_loop
from backend.android_delivery import android_delivery_loop
from backend.reminders import reminder_loop
from backend.owner import router as owner_router
import backend.support  # isolated trainer-owner support routes
import backend.announcements  # platform-wide notices, independent of groups
from backend.support_push import loop as support_push_loop


@asynccontextmanager
async def lifespan(app):
    initialize()
    tasks=[asyncio.create_task(delivery_loop()),asyncio.create_task(android_delivery_loop()),asyncio.create_task(reminder_loop()),
           asyncio.create_task(support_push_loop("web")),asyncio.create_task(support_push_loop("android"))]
    try:
        yield
    finally:
        for task in tasks:task.cancel()
        await asyncio.gather(*tasks,return_exceptions=True)

app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)
app.include_router(pwa_router)
app.include_router(push_router)
app.include_router(accounts_router)
app.include_router(native_router)
app.include_router(owner_router)

@app.get("/api/health")
def health():
    dsn = os.environ.get(
        "TRENDAY_DATABASE_DSN",
        "dbname=trenday user=trenday host=/var/run/postgresql",
    )
    try:
        with closing(psycopg.connect(dsn, connect_timeout=3)) as conn:
            conn.execute("SELECT 1").fetchone()
    except psycopg.Error:
        raise HTTPException(status_code=503, detail="Database unavailable") from None
    return {"app": "TrenDay", "status": "online", "database": "connected"}


@app.get("/api/native/v1/version")
@app.get("/api/version")
def version():
    return {"app": "TrenDay", "version": VERSION}

