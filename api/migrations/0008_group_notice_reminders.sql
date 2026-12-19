-- Admin-selected reminder offsets (minutes before the notice deadline) stored
-- as a JSON array of positive integers. Additive and backward compatible:
-- existing notices and older clients use an empty admin reminder list.
ALTER TABLE group_notices ADD COLUMN reminder_offsets TEXT NOT NULL DEFAULT '[]';
