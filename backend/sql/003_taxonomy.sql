-- 类型、标签字典和短剧 ID 序列；应用启动时会自动执行等价的幂等升级。
CREATE TABLE IF NOT EXISTS nova_catalog_sequence (
  name VARCHAR(20) PRIMARY KEY,
  next_id BIGINT NOT NULL
) ENGINE=InnoDB;
INSERT INTO nova_catalog_sequence(name, next_id)
SELECT 'DRAMA', COALESCE(MAX(id), 0) + 1 FROM nova_drama
ON DUPLICATE KEY UPDATE next_id = GREATEST(next_id, VALUES(next_id));

CREATE TABLE IF NOT EXISTS nova_taxonomy (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  kind VARCHAR(10) NOT NULL,
  name VARCHAR(40) NOT NULL,
  UNIQUE KEY uk_nova_taxonomy(kind, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

INSERT INTO nova_taxonomy(kind, name)
SELECT 'GENRE', genre FROM nova_drama WHERE genre IS NOT NULL AND TRIM(genre) <> ''
ON DUPLICATE KEY UPDATE name = VALUES(name);