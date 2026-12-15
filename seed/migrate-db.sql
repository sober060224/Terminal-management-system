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

-- 3) ship_blocked_seat：船级不可用座位配置
CREATE TABLE IF NOT EXISTS ship_blocked_seat (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    ship_id BIGINT NOT NULL,
    seat_no VARCHAR(10) NOT NULL COMMENT '被设为不可用的座位号',
    FOREIGN KEY (ship_id) REFERENCES ship(id),
    UNIQUE KEY uk_ship_blocked_seat (ship_id, seat_no),
    CONSTRAINT ck_ship_blocked_seat_no CHECK (seat_no REGEXP '^[A-Z]{1,2}[1-4]$')
) ENGINE=InnoDB COMMENT='船舶不可用座位配置';

-- 4) seat.seat_status 增加「不可用」枚举值
ALTER TABLE seat MODIFY COLUMN seat_status ENUM('可选', '已售', '锁定', '不可用') NOT NULL DEFAULT '可选';

-- 5) 重建座位实时状态与班次余票视图（与 database.sql 保持一致）
CREATE OR REPLACE VIEW v_seat_state AS
SELECT
    s.id,
    s.schedule_id,
    s.seat_no,
    CASE
        WHEN s.seat_status = '不可用' THEN '不可用'
        WHEN o.status IN ('已支付', '已检票', '已完成') THEN '已售'
        WHEN s.lock_until IS NOT NULL AND s.lock_until > NOW() THEN '锁定'
        WHEN o.id IS NOT NULL AND o.status = '待支付' AND o.expire_at > NOW() THEN '锁定'
        ELSE '可选'
    END AS seat_status,
    s.order_id
FROM seat s
LEFT JOIN orders o ON s.order_id = o.id;

CREATE OR REPLACE VIEW v_schedule_remaining AS
SELECT
    sch.id AS schedule_id,
    sch.total_seats,
    COALESCE(SUM(CASE WHEN st.seat_status = '已售'
                           OR st.seat_status = '不可用'
                           OR (st.seat_status = '锁定'
                               AND (st.lock_until IS NULL OR st.lock_until > NOW()))
                      THEN 1 ELSE 0 END), 0) AS sold_count,
    sch.total_seats - COALESCE(SUM(CASE WHEN st.seat_status = '已售'
                                            OR st.seat_status = '不可用'
                                            OR (st.seat_status = '锁定'
                                                AND (st.lock_until IS NULL OR st.lock_until > NOW()))
                                       THEN 1 ELSE 0 END), 0) AS remaining_seats
FROM schedule sch
LEFT JOIN seat st ON sch.id = st.schedule_id
WHERE sch.deleted = 0
GROUP BY sch.id, sch.total_seats;

-- 6) 座位生成触发器：按船级不可用座位配置生成「不可用」座位
DROP TRIGGER IF EXISTS trg_schedule_generate_seats;
DELIMITER //
CREATE TRIGGER trg_schedule_generate_seats
AFTER INSERT ON schedule
FOR EACH ROW
BEGIN
    DECLARE v_seat_count INT DEFAULT 1;
    DECLARE v_row_letter VARCHAR(2);
    DECLARE v_row_num INT;
    DECLARE v_seat_in_row INT;
    DECLARE v_seat_no VARCHAR(10);

    WHILE v_seat_count <= NEW.total_seats DO
        SET v_row_num = CEIL(v_seat_count / 4);
        SET v_seat_in_row = ((v_seat_count - 1) MOD 4) + 1;
        SET v_row_letter = IF(v_row_num <= 26,
                              CHAR(64 + v_row_num),
                              CONCAT(CHAR(64 + FLOOR((v_row_num - 1) / 26)),
                                     CHAR(65 + MOD(v_row_num - 1, 26))));
        SET v_seat_no = CONCAT(v_row_letter, v_seat_in_row);

        INSERT INTO seat (schedule_id, seat_no, seat_status)
        VALUES (NEW.id, v_seat_no,
                IF(EXISTS(SELECT 1 FROM ship_blocked_seat b
                          WHERE b.ship_id = NEW.ship_id AND b.seat_no = v_seat_no),
                   '不可用', '可选'));

        SET v_seat_count = v_seat_count + 1;
    END WHILE;
END //
DELIMITER ;
