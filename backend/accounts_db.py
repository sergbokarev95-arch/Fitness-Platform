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
    "ALTER TABLE td_auth.accounts ADD COLUMN IF NOT EXISTS blocked boolean NOT NULL DEFAULT false",
    "ALTER TABLE td_auth.accounts ADD COLUMN IF NOT EXISTS access_revision integer NOT NULL DEFAULT 0",
    """CREATE TABLE IF NOT EXISTS td_auth.account_recovery (
        account_id uuid PRIMARY KEY REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        code_hash text UNIQUE NOT NULL CHECK(char_length(code_hash)=64),
        created_at timestamptz NOT NULL DEFAULT now()
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.owner_access_events (
        operation_id uuid PRIMARY KEY, account_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        revision integer NOT NULL CHECK(revision>0), blocked boolean NOT NULL,
        reason text NOT NULL CHECK(reason IN ('security','abuse','administrative','other')),
        created_at timestamptz NOT NULL DEFAULT now(),
        UNIQUE(account_id,revision)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.sessions (
        token_hash text PRIMARY KEY,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        expires_at timestamptz NOT NULL
    )""",
    """CREATE INDEX IF NOT EXISTS sessions_account_idx ON td_auth.sessions(account_id)""",
    """CREATE TABLE IF NOT EXISTS td_auth.native_sessions (
        token_hash text PRIMARY KEY,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        expires_at timestamptz NOT NULL
    )""",
    "CREATE INDEX IF NOT EXISTS native_sessions_account_idx ON td_auth.native_sessions(account_id)",
    """CREATE TABLE IF NOT EXISTS td_auth.groups (
        id uuid PRIMARY KEY,
        name text NOT NULL,
        owner_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now()
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.group_profiles (
        group_id uuid PRIMARY KEY REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        revision integer NOT NULL CHECK(revision>0),
        gym text NOT NULL CHECK(char_length(gym)<=100),
        address text NOT NULL CHECK(char_length(address)<=240),
        logo bytea CHECK(logo IS NULL OR octet_length(logo)<=131072),
        updated_at timestamptz NOT NULL DEFAULT now()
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
    """CREATE TABLE IF NOT EXISTS td_auth.inactive_members (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        status text NOT NULL CHECK (status IN ('blocked','removed')),
        changed_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (group_id,account_id)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.group_work_settings (
        group_id uuid PRIMARY KEY REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        settings jsonb NOT NULL,
        updated_at timestamptz NOT NULL DEFAULT now()
    )""",
    """CREATE OR REPLACE FUNCTION td_auth.prevent_blocked_membership()
    RETURNS trigger LANGUAGE plpgsql AS $body$
    BEGIN
        PERFORM id FROM td_auth.groups WHERE id=NEW.group_id FOR UPDATE;
        IF EXISTS (SELECT 1 FROM td_auth.inactive_members
                   WHERE group_id=NEW.group_id AND account_id=NEW.account_id
                   AND status='blocked') THEN
            RAISE EXCEPTION 'Membership blocked' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END;
    $body$""",
    """DO $body$ BEGIN
        IF NOT EXISTS (SELECT 1 FROM pg_trigger
            WHERE tgname='prevent_blocked_membership' AND tgrelid='td_auth.memberships'::regclass) THEN
            CREATE TRIGGER prevent_blocked_membership BEFORE INSERT ON td_auth.memberships
            FOR EACH ROW EXECUTE FUNCTION td_auth.prevent_blocked_membership();
        END IF;
    END;
    $body$""",
    """CREATE TABLE IF NOT EXISTS td_auth.work_exceptions (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        day date NOT NULL,
        settings jsonb NOT NULL,
        updated_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (group_id,day)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.client_training_formats (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        training_type text NOT NULL CHECK(training_type IN ('regular','personal')),
        PRIMARY KEY(group_id,account_id)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.request_weeks (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        week date NOT NULL CHECK(EXTRACT(ISODOW FROM week)=1),
        snapshot jsonb NOT NULL,
        opened_at timestamptz NOT NULL DEFAULT now(),
        closed_at timestamptz,
        PRIMARY KEY(group_id,week)
    )""",
    "ALTER TABLE td_auth.request_weeks ADD COLUMN IF NOT EXISTS saved_days text[] NOT NULL DEFAULT '{}'",
    "ALTER TABLE td_auth.request_weeks ADD COLUMN IF NOT EXISTS excluded_clients uuid[] NOT NULL DEFAULT '{}'",
    """CREATE TABLE IF NOT EXISTS td_auth.request_revisions (
        group_id uuid NOT NULL,
        week date NOT NULL,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        revision integer NOT NULL CHECK(revision>0),
        training_type text NOT NULL CHECK(training_type IN ('regular','personal')),
        no_training boolean NOT NULL,
        selections jsonb NOT NULL,
        submitted_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,week,account_id,revision),
        FOREIGN KEY(group_id,week) REFERENCES td_auth.request_weeks(group_id,week) ON DELETE CASCADE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.schedule_drafts (
        group_id uuid NOT NULL, week date NOT NULL, revision integer NOT NULL CHECK(revision>0),
        payload jsonb NOT NULL, PRIMARY KEY(group_id,week,revision),
        FOREIGN KEY(group_id,week) REFERENCES td_auth.request_weeks(group_id,week) ON DELETE CASCADE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.schedule_publications (
        group_id uuid NOT NULL, week date NOT NULL, revision integer NOT NULL CHECK(revision>0),
        draft_revision integer NOT NULL, payload jsonb NOT NULL,
        PRIMARY KEY(group_id,week,revision),
        FOREIGN KEY(group_id,week,draft_revision) REFERENCES td_auth.schedule_drafts(group_id,week,revision) ON DELETE CASCADE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.attendance_revisions (
        group_id uuid NOT NULL, week date NOT NULL, session_id uuid NOT NULL,
        revision integer NOT NULL CHECK(revision>0), statuses jsonb NOT NULL,
        actor_id uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,week,session_id,revision),
        FOREIGN KEY(group_id,week) REFERENCES td_auth.request_weeks(group_id,week) ON DELETE CASCADE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.attendance_charge_events (
        group_id uuid NOT NULL, week date NOT NULL, session_id uuid NOT NULL,
        attendance_revision integer NOT NULL, account_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        delta integer NOT NULL CHECK(delta IN (-1,1)),
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,week,session_id,attendance_revision,account_id),
        FOREIGN KEY(group_id,week,session_id,attendance_revision)
            REFERENCES td_auth.attendance_revisions(group_id,week,session_id,revision) ON DELETE CASCADE
    )""",
    "CREATE INDEX IF NOT EXISTS attendance_charges_client ON td_auth.attendance_charge_events(group_id,account_id)",
    """CREATE TABLE IF NOT EXISTS td_auth.group_messages (
        id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        author_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        author_name text NOT NULL, author_role text NOT NULL CHECK(author_role IN ('trainer','client')),
        client_id uuid NOT NULL, body text,
        created_at timestamptz NOT NULL DEFAULT now(),
        removed_at timestamptz,
        UNIQUE(group_id,author_id,client_id),
        CHECK((removed_at IS NULL AND body IS NOT NULL AND char_length(body) BETWEEN 1 AND 1000)
           OR (removed_at IS NOT NULL AND body IS NULL))
    )""",
    "CREATE INDEX IF NOT EXISTS group_messages_history ON td_auth.group_messages(group_id,id DESC)",
    "ALTER TABLE td_auth.group_messages ADD COLUMN IF NOT EXISTS reply_to_id bigint",
    """CREATE TABLE IF NOT EXISTS td_auth.group_chat_revisions (
        group_id uuid PRIMARY KEY REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        revision bigint NOT NULL CHECK(revision>=0)
    )""",
    "CREATE UNIQUE INDEX IF NOT EXISTS group_messages_group_id_unique ON td_auth.group_messages(group_id,id)",
    """CREATE TABLE IF NOT EXISTS td_auth.group_chat_photos (
        group_id uuid NOT NULL, message_id bigint NOT NULL, jpeg bytea NOT NULL,
        source_hash text NOT NULL CHECK(char_length(source_hash)=64),
        PRIMARY KEY(group_id,message_id),
        CHECK(octet_length(jpeg) BETWEEN 1 AND 524288),
        FOREIGN KEY(group_id,message_id) REFERENCES td_auth.group_messages(group_id,id) ON DELETE CASCADE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.group_message_reactions (
        group_id uuid NOT NULL, message_id bigint NOT NULL, account_id uuid NOT NULL,
        reaction text NOT NULL CHECK(reaction IN ('like','heart','fire','laugh','clap')),
        PRIMARY KEY(group_id,message_id,account_id),
        FOREIGN KEY(group_id,message_id) REFERENCES td_auth.group_messages(group_id,id) ON DELETE CASCADE,
        FOREIGN KEY(group_id,account_id) REFERENCES td_auth.memberships(group_id,account_id) ON DELETE CASCADE
    )""",
    "CREATE INDEX IF NOT EXISTS group_message_reactions_member ON td_auth.group_message_reactions(group_id,account_id)",
    """CREATE TABLE IF NOT EXISTS td_auth.group_chat_pins (
        group_id uuid PRIMARY KEY, message_id bigint NOT NULL,
        FOREIGN KEY(group_id,message_id) REFERENCES td_auth.group_messages(group_id,id) ON DELETE CASCADE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.group_message_reads (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        last_id bigint NOT NULL CHECK(last_id>=0),
        PRIMARY KEY(group_id,account_id)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.notifications (
        id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
        group_id uuid NOT NULL, account_id uuid NOT NULL,
        event_key text NOT NULL,
        kind text NOT NULL CONSTRAINT notifications_kind_check CHECK(kind IN ('requests_open','requests_closed','schedule_published','schedule_withdrawn','session_moved','session_cancelled','chat_message','session_reminder','requests_reminder','session_removed','session_added','session_members_changed')),
        week date NOT NULL, payload jsonb NOT NULL DEFAULT '{}'::jsonb,
        created_at timestamptz NOT NULL DEFAULT now(), read_at timestamptz,
        FOREIGN KEY(group_id,account_id) REFERENCES td_auth.memberships(group_id,account_id) ON DELETE CASCADE,
        UNIQUE(group_id,account_id,event_key)
    )""",
    """ALTER TABLE td_auth.notifications ADD COLUMN IF NOT EXISTS cleared_at timestamptz""",
    # Widen existing notification kinds additively; retain all rows.
    """DO $body$
    BEGIN
        IF EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='td_auth.notifications'::regclass
                   AND conname='notifications_kind_check' AND pg_get_constraintdef(oid) NOT LIKE '%session_members_changed%') THEN
            ALTER TABLE td_auth.notifications DROP CONSTRAINT notifications_kind_check;
            ALTER TABLE td_auth.notifications ADD CONSTRAINT notifications_kind_check
                CHECK(kind IN ('requests_open','requests_closed','schedule_published','schedule_withdrawn','session_moved','session_cancelled','chat_message','session_reminder','requests_reminder','session_removed','session_added','session_members_changed'));
        END IF;
    END;
    $body$""",
    "ALTER TABLE td_auth.notifications ADD COLUMN IF NOT EXISTS chat_delivered_at timestamptz",
    "CREATE INDEX IF NOT EXISTS chat_notification_message ON td_auth.notifications(group_id,event_key) WHERE kind='chat_message'",
    "CREATE INDEX IF NOT EXISTS notifications_account_history ON td_auth.notifications(account_id,id DESC)",
    "CREATE INDEX IF NOT EXISTS notifications_account_unread ON td_auth.notifications(account_id,id DESC) WHERE read_at IS NULL",
    """CREATE TABLE IF NOT EXISTS td_auth.notification_preferences (
        account_id uuid PRIMARY KEY REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        chat boolean NOT NULL DEFAULT true, schedule boolean NOT NULL DEFAULT true
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.web_push_devices (
        endpoint text PRIMARY KEY, session_hash text UNIQUE NOT NULL REFERENCES td_auth.sessions(token_hash) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        subscription jsonb NOT NULL
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.web_push_jobs (
        id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
        endpoint text NOT NULL REFERENCES td_auth.web_push_devices(endpoint) ON DELETE CASCADE,
        notification_id bigint REFERENCES td_auth.notifications(id) ON DELETE CASCADE,
        created_at timestamptz NOT NULL DEFAULT now(), due_at timestamptz NOT NULL DEFAULT now(),
        attempts integer NOT NULL DEFAULT 0, finished_at timestamptz,
        UNIQUE(endpoint,notification_id)
    )""",
    "CREATE INDEX IF NOT EXISTS web_push_pending ON td_auth.web_push_jobs(due_at,id) WHERE finished_at IS NULL",
    """CREATE OR REPLACE FUNCTION td_auth.enqueue_web_push() RETURNS trigger LANGUAGE plpgsql AS $body$
    BEGIN
        INSERT INTO td_auth.web_push_jobs(endpoint,notification_id)
        SELECT d.endpoint,NEW.id FROM td_auth.web_push_devices d
        JOIN td_auth.sessions s ON s.token_hash=d.session_hash AND s.account_id=d.account_id
        LEFT JOIN td_auth.notification_preferences p ON p.account_id=d.account_id
        WHERE d.account_id=NEW.account_id AND s.expires_at>now()
        AND CASE WHEN NEW.kind='chat_message' THEN COALESCE(p.chat,true) ELSE COALESCE(p.schedule,true) END
        ON CONFLICT(endpoint,notification_id) DO NOTHING;
        RETURN NEW;
    END;
    $body$""",
    """DO $body$
    BEGIN
        IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgrelid='td_auth.notifications'::regclass
                       AND tgname='enqueue_web_push') THEN
            CREATE TRIGGER enqueue_web_push AFTER INSERT ON td_auth.notifications
                FOR EACH ROW EXECUTE FUNCTION td_auth.enqueue_web_push();
        END IF;
    END;
    $body$""",
    """CREATE TABLE IF NOT EXISTS td_auth.android_push_devices (
        registration_token text PRIMARY KEY,
        session_hash text UNIQUE NOT NULL REFERENCES td_auth.native_sessions(token_hash) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id) ON DELETE CASCADE,
        binding uuid NOT NULL UNIQUE
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.android_push_jobs (
        id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
        registration_token text NOT NULL REFERENCES td_auth.android_push_devices(registration_token) ON DELETE CASCADE,
        notification_id bigint REFERENCES td_auth.notifications(id) ON DELETE CASCADE,
        created_at timestamptz NOT NULL DEFAULT now(), due_at timestamptz NOT NULL DEFAULT now(),
        attempts integer NOT NULL DEFAULT 0, finished_at timestamptz,
        UNIQUE(registration_token,notification_id)
    )""",
    "CREATE INDEX IF NOT EXISTS android_push_pending ON td_auth.android_push_jobs(due_at,id) WHERE finished_at IS NULL",
    """CREATE OR REPLACE FUNCTION td_auth.enqueue_android_push() RETURNS trigger LANGUAGE plpgsql AS $body$
    BEGIN
        INSERT INTO td_auth.android_push_jobs(registration_token,notification_id)
        SELECT d.registration_token,NEW.id FROM td_auth.android_push_devices d
        JOIN td_auth.native_sessions s ON s.token_hash=d.session_hash AND s.account_id=d.account_id
        LEFT JOIN td_auth.notification_preferences p ON p.account_id=d.account_id
        WHERE d.account_id=NEW.account_id AND s.expires_at>now()
        AND CASE WHEN NEW.kind='chat_message' THEN COALESCE(p.chat,true) ELSE COALESCE(p.schedule,true) END
        ON CONFLICT(registration_token,notification_id) DO NOTHING;
        RETURN NEW;
    END;
    $body$""",
    """DO $body$
    BEGIN
        IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgrelid='td_auth.notifications'::regclass
                       AND tgname='enqueue_android_push') THEN
            CREATE TRIGGER enqueue_android_push AFTER INSERT ON td_auth.notifications
                FOR EACH ROW EXECUTE FUNCTION td_auth.enqueue_android_push();
        END IF;
    END;
    $body$""",
    """CREATE TABLE IF NOT EXISTS td_auth.tariff_revisions (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        revision integer NOT NULL CHECK(revision>0),
        terms jsonb NOT NULL,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,revision)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.payment_events (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        revision integer NOT NULL CHECK(revision>0),
        operation_id uuid NOT NULL, receipt_id uuid NOT NULL,
        kind text NOT NULL CHECK(kind IN ('receipt','reverse')),
        payload jsonb NOT NULL, request_body jsonb NOT NULL,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,account_id,revision),
        UNIQUE(group_id,account_id,operation_id),
        UNIQUE(group_id,account_id,receipt_id,kind)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.personal_payment_events (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        revision integer NOT NULL CHECK(revision>0), operation_id uuid NOT NULL, session_id uuid NOT NULL,
        kind text NOT NULL CHECK(kind IN ('receipt','reverse')),
        payload jsonb NOT NULL, request_body jsonb NOT NULL,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,account_id,revision),
        UNIQUE(group_id,account_id,operation_id)
    )""",
    "CREATE INDEX IF NOT EXISTS personal_payments_session ON td_auth.personal_payment_events(group_id,account_id,session_id,revision DESC)",
    """CREATE TABLE IF NOT EXISTS td_auth.client_card_revisions (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        revision integer NOT NULL CHECK(revision>0), profile jsonb NOT NULL,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,account_id,revision)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.client_health_forms (
        group_id uuid NOT NULL, account_id uuid NOT NULL,
        revision integer NOT NULL CHECK(revision>0), consent_version integer,
        fields jsonb, consent_at timestamptz, updated_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,account_id),
        FOREIGN KEY(group_id,account_id) REFERENCES td_auth.memberships(group_id,account_id) ON DELETE CASCADE,
        CHECK ((consent_version IS NULL AND fields IS NULL AND consent_at IS NULL)
            OR (consent_version IS NOT NULL AND consent_version=1 AND fields IS NOT NULL AND consent_at IS NOT NULL))
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.exercise_revisions (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        exercise_id uuid NOT NULL, revision integer NOT NULL CHECK(revision>0),
        terms jsonb NOT NULL, archived boolean NOT NULL DEFAULT false,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,exercise_id,revision)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.program_revisions (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id), day date NOT NULL,
        revision integer NOT NULL CHECK(revision>0), plan jsonb NOT NULL, actual jsonb,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id), created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,account_id,day,revision)
    )""",
    "ALTER TABLE td_auth.program_revisions ADD COLUMN IF NOT EXISTS title text NOT NULL DEFAULT ''",
    "ALTER TABLE td_auth.program_revisions ADD COLUMN IF NOT EXISTS started_at timestamptz",
    "ALTER TABLE td_auth.program_revisions ADD COLUMN IF NOT EXISTS finished_at timestamptz",
    """CREATE TABLE IF NOT EXISTS td_auth.training_templates (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        id uuid NOT NULL, revision integer NOT NULL CHECK(revision>0), title text NOT NULL,
        plan jsonb NOT NULL, archived boolean NOT NULL DEFAULT false,
        PRIMARY KEY(group_id,id)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.measurement_revisions (
        group_id uuid NOT NULL REFERENCES td_auth.groups(id) ON DELETE CASCADE,
        account_id uuid NOT NULL REFERENCES td_auth.accounts(id), day date NOT NULL,
        revision integer NOT NULL CHECK(revision>0), values_json jsonb NOT NULL,
        actor_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(group_id,account_id,day,revision)
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.owner_sessions (
        token_hash text PRIMARY KEY, config_hash text NOT NULL, expires_at timestamptz NOT NULL
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.owner_totp (
        config_hash text PRIMARY KEY, last_counter bigint NOT NULL
    )""",
    """CREATE TABLE IF NOT EXISTS td_auth.support_tickets (
        id uuid PRIMARY KEY, account_id uuid NOT NULL REFERENCES td_auth.accounts(id),
        category text NOT NULL CHECK(category IN ('login','schedule','notifications','application','other')),
        status text NOT NULL DEFAULT 'new' CHECK(status IN ('new','in_progress','resolved','closed')),
        revision integer NOT NULL DEFAULT 1 CHECK(revision>0),
        created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
    )""",
    "CREATE INDEX IF NOT EXISTS support_tickets_account ON td_auth.support_tickets(account_id,updated_at DESC)",
    """CREATE TABLE IF NOT EXISTS td_auth.support_events (
        ticket_id uuid NOT NULL REFERENCES td_auth.support_tickets(id),
        revision integer NOT NULL CHECK(revision>0), operation_id uuid NOT NULL,
        actor text NOT NULL CHECK(actor IN ('trainer','owner')),
        kind text NOT NULL CHECK(kind IN ('message','status')), body text NOT NULL,
        status text NOT NULL CHECK(status IN ('new','in_progress','resolved','closed')),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY(ticket_id,revision), UNIQUE(ticket_id,operation_id)
    )""",
    "ALTER TABLE td_auth.support_tickets ADD COLUMN IF NOT EXISTS diagnostics jsonb",
    "ALTER TABLE td_auth.support_tickets ADD COLUMN IF NOT EXISTS trainer_seen integer NOT NULL DEFAULT 0",
    "ALTER TABLE td_auth.support_tickets ADD COLUMN IF NOT EXISTS owner_seen integer NOT NULL DEFAULT 0",
    """CREATE TABLE IF NOT EXISTS td_auth.support_web_push_jobs (
        id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
        endpoint text NOT NULL REFERENCES td_auth.web_push_devices(endpoint) ON DELETE CASCADE,
        ticket_id uuid NOT NULL, revision integer NOT NULL,
        created_at timestamptz NOT NULL DEFAULT now(), due_at timestamptz NOT NULL DEFAULT now(),
        attempts integer NOT NULL DEFAULT 0, finished_at timestamptz,
        FOREIGN KEY(ticket_id,revision) REFERENCES td_auth.support_events(ticket_id,revision) ON DELETE CASCADE,
        UNIQUE(endpoint,ticket_id,revision)
    )""",
    "CREATE INDEX IF NOT EXISTS support_web_push_pending ON td_auth.support_web_push_jobs(due_at,id) WHERE finished_at IS NULL",
    """CREATE TABLE IF NOT EXISTS td_auth.support_android_push_jobs (
        id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
        registration_token text NOT NULL REFERENCES td_auth.android_push_devices(registration_token) ON DELETE CASCADE,
        ticket_id uuid NOT NULL, revision integer NOT NULL,
        created_at timestamptz NOT NULL DEFAULT now(), due_at timestamptz NOT NULL DEFAULT now(),
        attempts integer NOT NULL DEFAULT 0, finished_at timestamptz,
        FOREIGN KEY(ticket_id,revision) REFERENCES td_auth.support_events(ticket_id,revision) ON DELETE CASCADE,
        UNIQUE(registration_token,ticket_id,revision)
    )""",
    "CREATE INDEX IF NOT EXISTS support_android_push_pending ON td_auth.support_android_push_jobs(due_at,id) WHERE finished_at IS NULL",
    """CREATE TABLE IF NOT EXISTS td_auth.platform_announcements (
        id uuid PRIMARY KEY, title text NOT NULL CHECK(char_length(title) BETWEEN 1 AND 100),
        body text NOT NULL CHECK(char_length(body) BETWEEN 1 AND 1000),
        created_at timestamptz NOT NULL DEFAULT now(), withdrawn_at timestamptz
    )""",
    "CREATE INDEX IF NOT EXISTS platform_announcements_active ON td_auth.platform_announcements(created_at DESC,id) WHERE withdrawn_at IS NULL",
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

