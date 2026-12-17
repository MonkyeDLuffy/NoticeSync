-- Phase 2: scoped class-rep memberships.
--
-- Maps a Supabase Auth user (subject "sub") to a trusted class/section
-- membership with a server-managed role ('rep' | 'student'). This is
-- separate from the editable profile fields (profiles.role is always
-- 'student'), so editing a profile's section never grants access to
-- another section's notices or publishing rights.
--
-- Pilot assignment (run the documented seed SQL after deploying this
-- migration):
--   1 rep    -> class "CSE-2024", section "B", role "rep"
--   2 students -> class "CSE-2024", section "B", role "student"

CREATE TABLE IF NOT EXISTS class_memberships (
  id           TEXT PRIMARY KEY,
  user_id      TEXT NOT NULL,    -- supabase auth users.id (sub)
  class_id     TEXT NOT NULL,    -- stable class identifier
  section_id   TEXT,             -- stable section identifier (NULL = whole class)
  role         TEXT NOT NULL DEFAULT 'student',  -- 'rep' | 'student'
  created_at   TEXT NOT NULL DEFAULT (datetime('now')),
  UNIQUE(user_id, class_id, section_id)
);

CREATE INDEX IF NOT EXISTS idx_class_memberships_user
  ON class_memberships(user_id);

CREATE INDEX IF NOT EXISTS idx_class_memberships_class_section
  ON class_memberships(class_id, section_id);
