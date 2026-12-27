-- Only after activation. A row absent from the archive must stop the downgrade.
-- Run this successfully on BOTH sites before removing any new constraint.
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 5;
SET SESSION foreign_key_checks = 1;

ALTER TABLE nova_progress
  ADD CONSTRAINT fk_nova_progress_episode FOREIGN KEY (drama_id, episode_number)
    REFERENCES nova_catalog_archive_episode (drama_id, number),
  ALGORITHM=COPY, LOCK=SHARED;
