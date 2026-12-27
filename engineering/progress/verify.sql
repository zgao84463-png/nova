-- Run in one non-reconnecting client. No account identifiers are returned.
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 5;
SET SESSION foreign_key_checks = 1;
CREATE TEMPORARY TABLE progress_probe_check (
  ready TINYINT NOT NULL CHECK (ready = 1)
);
INSERT INTO progress_probe_check
SELECT EXISTS (SELECT 1 FROM information_schema.tables
               WHERE table_schema = DATABASE() AND table_name = 'nova_progress' AND engine = 'InnoDB')
   AND NOT EXISTS (SELECT 1 FROM information_schema.key_column_usage
                   WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
                     AND referenced_table_name = 'nova_catalog_archive_episode')
   AND (SELECT COUNT(DISTINCT constraint_name) FROM information_schema.key_column_usage
        WHERE table_schema = DATABASE() AND table_name = 'nova_progress'
          AND constraint_name IN ('fk_nova_progress_user','fk_progress_mapping','fk_progress_episode')) = 3
   AND NOT EXISTS (
      SELECT 1 FROM nova_progress p
      LEFT JOIN nova_catalog_local l ON l.id=p.drama_id AND l.shared_id=p.catalog_drama_id
      LEFT JOIN `__CATALOG__`.nova_shared_episode e
        ON e.drama_id=l.shared_id AND e.number=p.episode_number
      LEFT JOIN nova_user u ON u.subject=p.subject
      WHERE e.drama_id IS NULL OR u.subject IS NULL
   );

-- Only use an absent progress key. Plain INSERT first, so a race is a safe failure.
-- The member key stays entirely inside MySQL. No changes to accounts or existing progress.
START TRANSACTION;
SET @actor = (SELECT subject FROM nova_user LIMIT 1);
SET @drama = NULL, @episode = NULL, @catalog = NULL;
SELECT e.drama_id, e.number, l.shared_id INTO @drama, @episode, @catalog
FROM nova_episode e
JOIN nova_catalog_local l ON l.id=e.drama_id AND l.published=1
LEFT JOIN nova_catalog_archive_episode a ON a.drama_id=e.drama_id AND a.number=e.number
LEFT JOIN nova_progress p ON p.subject=@actor AND p.drama_id=e.drama_id
WHERE a.drama_id IS NULL AND p.drama_id IS NULL
LIMIT 1;
INSERT INTO progress_probe_check SELECT @actor IS NOT NULL AND @drama IS NOT NULL;

INSERT INTO nova_progress(subject,drama_id,episode_number,seconds)
VALUES (@actor,@drama,@episode,1.25);
INSERT INTO nova_progress(subject,drama_id,episode_number,seconds)
VALUES (@actor,@drama,@episode,2.5)
ON DUPLICATE KEY UPDATE episode_number=VALUES(episode_number),
                        seconds=VALUES(seconds), updated_at=CURRENT_TIMESTAMP;
INSERT INTO progress_probe_check
SELECT COUNT(*)=1 FROM nova_progress
WHERE subject=@actor AND drama_id=@drama AND episode_number=@episode
  AND catalog_drama_id=@catalog AND seconds=2.5;
ROLLBACK;
INSERT INTO progress_probe_check
SELECT COUNT(*)=0 FROM nova_progress WHERE subject=@actor AND drama_id=@drama;
SELECT 'PASS progress insert, update, read and rollback';
