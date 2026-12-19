-- Phase 8: typed academic group kept separate from the class section.
-- Additive migration — safe to apply on existing data. Legacy profiles keep
-- their free-text lab_group; the Worker derives simple typed values on read.
ALTER TABLE profiles ADD COLUMN group_type TEXT NOT NULL DEFAULT 'NONE';
ALTER TABLE profiles ADD COLUMN group_value TEXT;
