-- In-place upgrade for existing ferry_system databases (no drop, no re-import).
-- Run via seed\migrate-db.cmd (with --default-character-set=utf8mb4).
-- Safe to run repeatedly: every statement is idempotent.
USE ferry_system;

-- 1) route_fare (same definition as database.sql)
CREATE TABLE IF NOT EXISTS route_fare (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    route_id BIGINT NOT NULL COMMENT '所属航线',
    base_price DECIMAL(10,2) NOT NULL COMMENT '基础票价',
    extra_fee DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '航程附加费（按航程时长手动填写）',
    deleted BIGINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0=未删除，非0=删除时写入的行id',
    FOREIGN KEY (route_id) REFERENCES route(id),
    UNIQUE KEY uk_route_fare_route (route_id, deleted) COMMENT '一条航线只保留一条未删除的票价标准',
    CHECK (base_price > 0),
    CHECK (extra_fee >= 0)
) ENGINE=InnoDB COMMENT='航线票价标准（基础价+航程附加费）';

-- Seed rows from database.sql; INSERT IGNORE skips routes that already have a fare
-- (uk_route_fare_route makes route_id + deleted unique).
INSERT IGNORE INTO route_fare (route_id, base_price, extra_fee) VALUES
(1, 100.00, 50.00),
(2, 120.00, 80.00),
(3, 100.00, 20.00);

-- 2) ship.home_port: MySQL 8 has no ADD COLUMN IF NOT EXISTS, so check
-- information_schema and run ALTER TABLE only when the column is missing.
-- NOT NULL DEFAULT '广州港' fills existing rows (including the test ship) with 广州港;
-- existing values are never overwritten on a re-run.
SET @has_home_port = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = 'ferry_system' AND table_name = 'ship' AND column_name = 'home_port'
);
SET @ddl = IF(@has_home_port = 0,
    'ALTER TABLE ship ADD COLUMN home_port VARCHAR(50) NOT NULL DEFAULT ''广州港'' COMMENT ''定位港：新建船舶时填写；没有班次时作为在港位置'' AFTER ship_name',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
