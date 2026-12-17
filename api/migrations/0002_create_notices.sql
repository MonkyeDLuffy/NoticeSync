-- Phase 2: notices table for the VGU class-rep pilot.
--
-- Stable identifiers (used by the pilot):
--   class_id   e.g. "CSE-2024"   (a whole class)
--   section_id e.g. "A", "B"      (a section within a class)
--
-- audience = 'class'  -> visible to every member of that class (section_id NULL)
-- audience = 'section' -> visible only to members of that section (section_id set)

CREATE TABLE IF NOT EXISTS notices (
  id            TEXT PRIMARY KEY,      -- server-generated ULID/uuid
  title         TEXT NOT NULL,
  body          TEXT NOT NULL,
  deadline      TEXT,                  -- ISO-8601 timestamp, nullable
  publisher_id  TEXT NOT NULL,         -- supabase auth users.id (sub) who published
  audience      TEXT NOT NULL DEFAULT 'class',  -- 'class' | 'section'
  class_id      TEXT NOT NULL,         -- stable class identifier
  section_id    TEXT,                  -- stable section identifier (NULL = whole class)
  created_at    TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at    TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE INDEX IF NOT EXISTS idx_notices_class_section
  ON notices(class_id, section_id);

CREATE INDEX IF NOT EXISTS idx_notices_publisher
  ON notices(publisher_id);
