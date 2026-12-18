-- Phase 5: permanent public Notice IDs (NID), lightweight groups, and durable
-- group-notice delivery. Additive migration — safe to apply on existing data.

-- Public, permanent Notice ID for each profile. Existing rows are assigned an
-- NID lazily by the Worker (GET/PUT /me). The Supabase Auth subject (`id`)
-- remains the internal account identifier.
ALTER TABLE profiles ADD COLUMN nid TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS idx_profiles_nid_unique
  ON profiles(nid) WHERE nid IS NOT NULL;

-- Every issued NID is reserved here forever. Rows are never deleted when a
-- profile is deleted, so an issued NID can never be reassigned.
CREATE TABLE IF NOT EXISTS nid_registry (
  nid        TEXT PRIMARY KEY,
  user_id    TEXT NOT NULL,
  issued_at  TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_nid_registry_user
  ON nid_registry(user_id);

-- Lightweight groups. No chat/messages table.
CREATE TABLE IF NOT EXISTS groups (
  id          TEXT PRIMARY KEY,
  name        TEXT NOT NULL,
  created_by  TEXT NOT NULL,
  created_at  TEXT NOT NULL,
  updated_at  TEXT NOT NULL
);

-- Group membership with server-enforced role and an optional configured
-- audience label assigned by a group admin.
CREATE TABLE IF NOT EXISTS group_members (
  group_id        TEXT NOT NULL,
  user_id         TEXT NOT NULL,
  role            TEXT NOT NULL DEFAULT 'member',   -- 'admin' | 'member'
  audience_label  TEXT,
  created_at      TEXT NOT NULL,
  updated_at      TEXT NOT NULL,
  PRIMARY KEY (group_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_group_members_user
  ON group_members(user_id);

CREATE INDEX IF NOT EXISTS idx_group_members_group_role
  ON group_members(group_id, role);

-- Audience labels configured per group, with matching aliases stored as a
-- JSON array of strings. Labels are case-insensitively unique per group.
CREATE TABLE IF NOT EXISTS group_labels (
  id            TEXT PRIMARY KEY,
  group_id      TEXT NOT NULL,
  label         TEXT NOT NULL,
  aliases_json  TEXT NOT NULL DEFAULT '[]',
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_group_labels_group_label_lower
  ON group_labels(group_id, lower(label));

-- A notice published by a group admin. (sender_id, group_id, client_key) is
-- unique so retries of the same Send are idempotent and never duplicate.
CREATE TABLE IF NOT EXISTS group_notices (
  id                 TEXT PRIMARY KEY,
  group_id           TEXT NOT NULL,
  sender_id          TEXT NOT NULL,
  client_key         TEXT NOT NULL,
  title              TEXT NOT NULL,
  body               TEXT NOT NULL,
  original_text      TEXT,
  intended_audience  TEXT NOT NULL DEFAULT '',
  audience_label     TEXT,
  deadline           TEXT,
  send_to_all        INTEGER NOT NULL DEFAULT 0,
  created_at         TEXT NOT NULL,
  UNIQUE (sender_id, group_id, client_key)
);

CREATE INDEX IF NOT EXISTS idx_group_notices_group_created
  ON group_notices(group_id, created_at);

-- Durable per-recipient delivery rows resolved by the Worker from trusted
-- group_members. A notice is readable only by users listed here.
CREATE TABLE IF NOT EXISTS notice_deliveries (
  notice_id       TEXT NOT NULL,
  group_id        TEXT NOT NULL,
  user_id         TEXT NOT NULL,
  audience_label  TEXT,
  delivered_at    TEXT NOT NULL,
  PRIMARY KEY (notice_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_notice_deliveries_user
  ON notice_deliveries(user_id);

CREATE INDEX IF NOT EXISTS idx_notice_deliveries_group
  ON notice_deliveries(group_id);
