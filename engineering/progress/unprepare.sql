-- Only for fully prepared sites with the old constraint still in force or restored.
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 5;
SET SESSION foreign_key_checks = 1;
CREATE TEMPORARY TABLE progress_rollback_check (
  ready TINYINT NOT NULL CHECK (ready = 1)
);
INSERT INTO progress_rollback_check
SELECT (SELECT COUNT(*) FROM information_schema.key_column_usage
        WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
          AND constraint_name = 'fk_nova_progress_episode'
          AND referenced_table_schema = DATABASE()
          AND referenced_table_name = 'nova_catalog_archive_episode'
          AND ((ordinal_position = 1 AND column_name = 'drama_id' AND referenced_column_name = 'drama_id')
            OR (ordinal_position = 2 AND column_name = 'episode_number' AND referenced_column_name = 'number'))) = 2;
ALTER TABLE nova_progress
  DROP FOREIGN KEY fk_progress_mapping,
  DROP FOREIGN KEY fk_progress_episode;
DROP TRIGGER nova_progress_map_insert;
ALTER TABLE nova_progress
  DROP INDEX ix_progress_mapping, DROP INDEX ix_progress_episode,
  DROP COLUMN catalog_drama_id;
ALTER TABLE nova_catalog_local DROP INDEX uq_progress_mapping;
