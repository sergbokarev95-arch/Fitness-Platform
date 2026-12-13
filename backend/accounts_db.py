"""Additive schema for the isolated synthetic-account pilot."""
import os

import psycopg
from psycopg.rows import dict_row


def db():
    return psycopg.connect(
        os.environ.get("TRENDAY_DATABASE_DSN",
                       "dbname=trenday user=trenday host=/var/run/postgresql"),
        connect_timeout=3, row_factory=dict_row,
        options="-c statement_timeout=5000 -c lock_timeout=3000",
    )


DDL = (
    "CREATE SCHEMA IF NOT EXISTS td_auth",
    """CREATE TABLE IF NOT EXISTS td_auth.accounts (
        id uuid PRIMARY KEY,
        email text UNIQUE NOT NULL,
        display_name text NOT NULL,
        password_hash text NOT NULL,
        can_create_group boolean NOT NULL,
        created_at timestamptz NOT NULL DEFAULT now(),
        CHECK (email LIKE '%@%.test')
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.sessions (
        token_hash text PRIMARY KEY,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        expires_at timestamptz NOT NULL
    )""",
    """CREATE INDEX IF NOT EXISTS sessions_account_idx ON td_auth.sessions(account_id)""",
    """CREATE TABLE IF NOT EXISTS td_auth.groups (
        id uuid PRIMARY KEY,
        name text NOT NULL,
        owner_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now()
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.memberships (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        role text NOT NULL CHECK (role IN ('trainer','client')),
        PRIMARY KEY (group_id, account_id)
    )""",
    """CREATE INDEX IF NOT EXISTS memberships_account_idx ON td_auth.memberships(account_id)""",
    """CREATE TABLE IF NOT EXISTS td_auth.invitations (
        id uuid PRIMARY KEY,
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        token_hash text UNIQUE NOT NULL,
        expires_at timestamptz NOT NULL,
        used_at timestamptz,
        revoked_at timestamptz,
        created_at timestamptz NOT NULL DEFAULT now()
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.rate_limits (
        bucket text NOT NULL,
        window_start bigint NOT NULL,
        attempts integer NOT NULL,
        PRIMARY KEY (bucket, window_start)
    )""",
)


def initialize():
    with db() as conn:
        conn.execute("SELECT pg_advisory_xact_lock(847120701)")
        for statement in DDL:
            conn.execute(statement)
