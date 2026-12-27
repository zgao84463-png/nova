-- MySQL 8.0.23+. Run separately in each site schema using the mysql client.
-- Substitute __CATALOG__ with the verified shared schema name, never a host name.
-- Stop on the first error. The archive constraint stays in force during this phase.
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 5;
SET SESSION foreign_key_checks = 1;

CREATE TEMPORARY TABLE progress_prepare_check (
  ready TINYINT NOT NULL CHECK (ready = 1)
);
INSERT INTO progress_prepare_check
SELECT (SELECT COUNT(*) FROM information_schema.key_column_usage
        WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
          AND constraint_name = 'fk_nova_progress_episode'
          AND referenced_table_schema = DATABASE()
          AND referenced_table_name = 'nova_catalog_archive_episode'
          AND ((ordinal_position = 1 AND column_name = 'drama_id' AND referenced_column_name = 'drama_id')
            OR (ordinal_position = 2 AND column_name = 'episode_number' AND referenced_column_name = 'number'))) = 2
   AND EXISTS (SELECT 1 FROM information_schema.key_column_usage
               WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
                 AND column_name = 'subject' AND referenced_table_schema = DATABASE()
                 AND referenced_table_name = 'nova_user' AND referenced_column_name = 'subject')
   AND NOT EXISTS (SELECT 1 FROM information_schema.triggers
                   WHERE trigger_schema = DATABASE() AND event_object_table = 'nova_progress')
   AND EXISTS (SELECT 1 FROM information_schema.key_column_usage
               WHERE table_schema = DATABASE() AND table_name = 'nova_catalog_local'
                 AND column_name = 'shared_id' AND referenced_table_schema = '__CATALOG__'
                 AND referenced_table_name = 'nova_shared_drama' AND referenced_column_name = 'id')
   AND NOT EXISTS (
     SELECT 1 FROM nova_progress p
     LEFT JOIN nova_catalog_local l ON l.id = p.drama_id
     LEFT JOIN `__CATALOG__`.nova_shared_episode e
       ON e.drama_id = l.shared_id AND e.number = p.episode_number
     LEFT JOIN nova_user u ON u.subject = p.subject
     WHERE e.drama_id IS NULL OR u.subject IS NULL
   );

-- Session-private snapshot of the existing values. Only counts leave the session.
CREATE TEMPORARY TABLE progress_before ENGINE=InnoDB AS
  SELECT subject, drama_id, episode_number, seconds, updated_at FROM nova_progress;

ALTER TABLE nova_catalog_local
  ADD UNIQUE INDEX uq_progress_mapping (id, shared_id),
  ALGORITHM=INPLACE, LOCK=NONE;

ALTER TABLE nova_progress
  ADD COLUMN catalog_drama_id INT NOT NULL DEFAULT 0 INVISIBLE;

-- Both the player and guest-to-member merge use INSERT ... ON DUPLICATE KEY.
-- Never trust an ID supplied by the caller for a different site's mapping.
CREATE TRIGGER nova_progress_map_insert
BEFORE INSERT ON nova_progress FOR EACH ROW
SET NEW.catalog_drama_id = (
  SELECT shared_id FROM nova_catalog_local WHERE id = NEW.drama_id
);

-- Preserve the ON UPDATE timestamp, including when two accounts are later merged.
UPDATE nova_progress p
JOIN nova_catalog_local l ON l.id = p.drama_id
SET p.catalog_drama_id = l.shared_id, p.updated_at = p.updated_at
WHERE p.catalog_drama_id <> l.shared_id;

-- MySQL validates every row during this short copy. Reads remain available.
ALTER TABLE nova_progress
  ADD INDEX ix_progress_mapping (drama_id, catalog_drama_id),
  ADD INDEX ix_progress_episode (catalog_drama_id, episode_number),
  ADD CONSTRAINT fk_progress_mapping FOREIGN KEY (drama_id, catalog_drama_id)
    REFERENCES nova_catalog_local (id, shared_id),
  ADD CONSTRAINT fk_progress_episode FOREIGN KEY (catalog_drama_id, episode_number)
    REFERENCES `__CATALOG__`.nova_shared_episode (drama_id, number),
  ALGORITHM=COPY, LOCK=SHARED;

-- Do not overwrite concurrent saves. Refuse cutover on loss or time regression.
INSERT INTO progress_prepare_check
SELECT NOT EXISTS (
  SELECT 1 FROM progress_before b
  LEFT JOIN nova_progress p ON p.subject=b.subject AND p.drama_id=b.drama_id
  WHERE p.subject IS NULL OR p.updated_at < b.updated_at
);
SELECT 'PREPARED', COUNT(*),
       COALESCE(SUM(p.updated_at=b.updated_at AND p.seconds=b.seconds
                    AND p.episode_number=b.episode_number),0)
FROM progress_before b JOIN nova_progress p USING (subject, drama_id);
