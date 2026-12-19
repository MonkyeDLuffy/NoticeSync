-- Phase 6: admin sent history, FCM device tokens, and durable push events.
-- Additive migration — safe to apply on existing data.

-- Recipient count is recorded when the notice is sent so admin history can
-- show what the Worker actually resolved at send time. Backfill existing rows
-- from their durable delivery records.
ALTER TABLE group_notices ADD COLUMN recipient_count INTEGER NOT NULL DEFAULT 0;

UPDATE group_notices
SET recipient_count = (
  SELECT COUNT(*) FROM notice_deliveries d WHERE d.notice_id = group_notices.id
);

-- FCM registration tokens. A token identifies one app install and may move
-- between accounts on the same device; the token is the primary key and is
-- reassigned on account switch. Invalid tokens are deleted by the Worker.
CREATE TABLE IF NOT EXISTS device_tokens (
  token         TEXT PRIMARY KEY,
  user_id       TEXT NOT NULL,
  platform      TEXT NOT NULL DEFAULT 'android',
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL,
  last_seen_at  TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_device_tokens_user
  ON device_tokens(user_id);

-- Push events are persisted before any FCM attempt. The stable id prevents a
-- retried send (or a retried membership insert) from producing a second alert.
CREATE TABLE IF NOT EXISTS push_events (
  id              TEXT PRIMARY KEY,
  type            TEXT NOT NULL,             -- 'group_added' | 'group_notice'
  user_id         TEXT NOT NULL,
  group_id        TEXT NOT NULL,
  notice_id       TEXT,
  created_at      TEXT NOT NULL,
  status          TEXT NOT NULL DEFAULT 'pending',
  attempts        INTEGER NOT NULL DEFAULT 0,
  last_attempt_at TEXT,
  sent_at         TEXT,
  error           TEXT
);

CREATE INDEX IF NOT EXISTS idx_push_events_user_created
  ON push_events(user_id, created_at);

CREATE INDEX IF NOT EXISTS idx_push_events_status
  ON push_events(status);
