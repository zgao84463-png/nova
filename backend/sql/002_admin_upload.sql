-- 管理后台与视频上传/转码增量表。应用启动时也会幂等创建这些结构。
ALTER TABLE nova_user ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE';
CREATE TABLE IF NOT EXISTS nova_transcode_job (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  drama_id INT NOT NULL,
  episode_number INT NOT NULL,
  title VARCHAR(160) NOT NULL,
  original_name VARCHAR(255) NOT NULL,
  source_path VARCHAR(1024) NOT NULL,
  output_path VARCHAR(1024),
  status VARCHAR(20) NOT NULL,
  progress INT NOT NULL DEFAULT 0,
  error_message VARCHAR(1000),
  created_by VARCHAR(255) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_nova_job_status(status),
  CONSTRAINT fk_nova_job_drama FOREIGN KEY (drama_id) REFERENCES nova_drama(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
