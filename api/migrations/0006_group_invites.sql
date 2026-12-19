-- One stable, revocable invite per group. Issued on first admin request.
-- Rotating replaces the single row, so the previous code stops resolving
-- immediately; existing memberships are untouched.
CREATE TABLE IF NOT EXISTS group_invites (
  group_id TEXT PRIMARY KEY NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
  code TEXT NOT NULL UNIQUE
);
