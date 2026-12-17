-- Phase 1: profiles table backed by Supabase Auth subject IDs.
CREATE TABLE IF NOT EXISTS profiles (
  id             TEXT PRIMARY KEY,      -- supabase auth users.id (subject "sub")
  full_name      TEXT NOT NULL,
  username       TEXT NOT NULL UNIQUE,
  college        TEXT NOT NULL,
  course_branch  TEXT NOT NULL,
  batch_year     INTEGER NOT NULL,
  semester       INTEGER NOT NULL,
  section        TEXT NOT NULL,
  lab_group      TEXT,
  roll_number    TEXT,                  -- optional, private
  erp_number     TEXT,                  -- optional, private
  role           TEXT NOT NULL DEFAULT 'student',
  created_at     TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at     TEXT NOT NULL DEFAULT (datetime('now'))
);

-- Case-insensitive username uniqueness: looking up by lower(username) must
-- also be unique so "Alice" and "ALICE" cannot both exist.
CREATE UNIQUE INDEX IF NOT EXISTS idx_profiles_username_lower
  ON profiles(lower(username));
