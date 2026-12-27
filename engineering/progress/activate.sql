-- Never drop the archive FK unless both replacements and the insert trigger exist.
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 5;
SET SESSION foreign_key_checks = 1;

CREATE TEMPORARY TABLE progress_cutover_check (
  ready TINYINT NOT NULL CHECK (ready = 1)
);
INSERT INTO progress_cutover_check
SELECT (SELECT COUNT(*) FROM information_schema.key_column_usage
        WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
          AND ((constraint_name = 'fk_progress_mapping'
                AND referenced_table_schema = DATABASE() AND referenced_table_name = 'nova_catalog_local'
                AND ((ordinal_position = 1 AND column_name = 'drama_id' AND referenced_column_name = 'id')
                  OR (ordinal_position = 2 AND column_name = 'catalog_drama_id' AND referenced_column_name = 'shared_id')))
            OR (constraint_name = 'fk_progress_episode'
                AND referenced_table_schema = '__CATALOG__' AND referenced_table_name = 'nova_shared_episode'
                AND ((ordinal_position = 1 AND column_name = 'catalog_drama_id' AND referenced_column_name = 'drama_id')
                  OR (ordinal_position = 2 AND column_name = 'episode_number' AND referenced_column_name = 'number'))))) = 4
   AND EXISTS (SELECT 1 FROM information_schema.triggers
               WHERE trigger_schema = DATABASE() AND event_object_table = 'nova_progress'
                 AND trigger_name = 'nova_progress_map_insert' AND action_timing = 'BEFORE'
                 AND event_manipulation = 'INSERT')
   AND EXISTS (SELECT 1 FROM information_schema.key_column_usage
               WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
                 AND column_name = 'subject' AND referenced_table_schema = DATABASE()
                 AND referenced_table_name = 'nova_user' AND referenced_column_name = 'subject');

-- Check structure first so a missing column stops at the precondition above.
INSERT INTO progress_cutover_check
SELECT NOT EXISTS (
     SELECT 1 FROM nova_progress p
     LEFT JOIN nova_catalog_local l ON l.id = p.drama_id AND l.shared_id = p.catalog_drama_id
     LEFT JOIN `__CATALOG__`.nova_shared_episode e
       ON e.drama_id = l.shared_id AND e.number = p.episode_number
     WHERE e.drama_id IS NULL
   );
ALTER TABLE nova_progress DROP FOREIGN KEY fk_nova_progress_episode,
  ALGORITHM=INPLACE, LOCK=NONE;
