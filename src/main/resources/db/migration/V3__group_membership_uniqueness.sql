-- Concurrent joins and owner-side adds must converge on one membership row.
-- If an old database already contains duplicates, fail the migration loudly so
-- they can be reconciled before enabling the unique invariant.
SET @exist := (
  SELECT COUNT(*)
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'group_member'
    AND index_name = 'uk_group_member_group_user'
);
SET @sql := IF(
  @exist = 0,
  'CREATE UNIQUE INDEX uk_group_member_group_user ON group_member (group_id, user_id)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*)
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'conversation'
    AND index_name = 'uk_conversation_direct_pair'
);
SET @sql := IF(
  @exist = 0,
  'CREATE UNIQUE INDEX uk_conversation_direct_pair ON conversation (type, usera_id, userb_id)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*)
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'conversation'
    AND index_name = 'uk_conversation_group'
);
SET @sql := IF(
  @exist = 0,
  'CREATE UNIQUE INDEX uk_conversation_group ON conversation (type, group_id)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
