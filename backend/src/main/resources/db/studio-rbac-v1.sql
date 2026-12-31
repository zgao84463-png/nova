-- Primary Studio database only. No copying into demo or workspace databases.
CREATE TABLE IF NOT EXISTS studio_role (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(50) NOT NULL UNIQUE,
    description VARCHAR(200) NOT NULL,
    enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS studio_role_permission (
    role_id BIGINT NOT NULL,
    permission VARCHAR(64) NOT NULL,
    PRIMARY KEY(role_id,permission),
    FOREIGN KEY (role_id) REFERENCES studio_role(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS studio_staff (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    failed_attempts INT NOT NULL DEFAULT 0,
    locked_until DATETIME(3),
    last_login DATETIME(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS studio_staff_role (
    staff_id BIGINT NOT NULL,
    site VARCHAR(128) NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY(staff_id,site,role_id),
    FOREIGN KEY (staff_id) REFERENCES studio_staff(id),
    FOREIGN KEY (role_id) REFERENCES studio_role(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS studio_access_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor VARCHAR(128) NOT NULL,
    action VARCHAR(48) NOT NULL,
    target VARCHAR(128) NOT NULL,
    detail TEXT NOT NULL,
    created_at DATETIME(3) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
