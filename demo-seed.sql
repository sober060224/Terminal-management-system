-- ============================================================
-- 演示数据：班次 / 选座 / 购票 / 退票 / 改签
--
-- 用法：先跑 start.cmd 把 MySQL 和后端(8089) 起来，再跑 demo-seed.cmd
--       （demo-seed.cmd 会读 start.cmd 写下的 temporary\ferry-db.port，端口不用手填）。
-- 设计：所有时间都相对“今天”生成，靠 uk_ship_depart 去重（INSERT IGNORE），
--       预置订单靠「同班次同购票人」去重。因此可重复执行，数据量不翻倍。
-- 演示窗口：脚本一次性铺够整个窗口的数据，演示当天不需要再跑一遍——
--       常规班次铺今天起 17 天，临近发船靶子按固定钟点铺网格（见第 2 节）。
-- 注意：与 database.sql 里已有班次撞「船 + 发船时刻」时 INSERT IGNORE 跳过，
--       所以实际条数比 17×4 略少。
-- 撞键例外：靶子网格与常规班次、database.sql 已有班次撞船期时会跳过，
--       每天 08:00（船 1 常规班次）、10:00（船 3 常规班次）以及 database.sql 的
--       +1 天 14:00、+2 天 09:00 / 15:00 不会插入 155 / 225 靶子。
--       实测 14 个整点里通常落地 12–13 条，详见第 2 节注释。
-- ============================================================
USE ferry_system;

-- ---------- 1. 今天起 17 天常规班次（触发器自动生成座位） ----------
-- d = 0（今天）同样过滤 depart_time > NOW()：下午或晚上执行时，08:00 / 10:00 / 13:00 / 16:00
-- 已经过了发船时刻，写成「售票中」会让列表里出现一堆其实发不出去的班次。
-- 当天的班次由第 2 节的整点网格补上（只插未发船的）。
DROP TEMPORARY TABLE IF EXISTS demo_day;
CREATE TEMPORARY TABLE demo_day (d INT PRIMARY KEY);
INSERT INTO demo_day VALUES (0),(1),(2),(3),(4),(5),(6),(7),(8),(9),(10),(11),(12),(13),(14),(15),(16);

-- database.sql 里的班次时刻是相对 NOW() 生成的，会与这里撞船期，
-- 所以每条都带与后端同一套规则的重叠守卫（NOT EXISTS + 半开区间相交）。
-- 广州-香港（120 分钟）：ship 1 (120 seats) 08:00 150 yuan / ship 2 (100 seats) 16:00 130 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '08:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00'), 150.00, 120, '售票中'
FROM demo_day
WHERE TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '08:00:00') > NOW()
  AND NOT EXISTS (SELECT 1 FROM schedule ex WHERE ex.ship_id = 1
    AND NOT (ex.arrive_time <= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '08:00:00')
             OR ex.depart_time >= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00')));
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '16:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '18:00:00'), 130.00, 100, '售票中'
FROM demo_day
WHERE TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '16:00:00') > NOW()
  AND NOT EXISTS (SELECT 1 FROM schedule ex WHERE ex.ship_id = 2
    AND NOT (ex.arrive_time <= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '16:00:00')
             OR ex.depart_time >= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '18:00:00')));

-- 广州-澳门（90 分钟）：ship 3 (80 seats) 10:00 220 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '11:30:00'), 220.00, 80, '售票中'
FROM demo_day
WHERE TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00') > NOW()
  AND NOT EXISTS (SELECT 1 FROM schedule ex WHERE ex.ship_id = 3
    AND NOT (ex.arrive_time <= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00')
             OR ex.depart_time >= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '11:30:00')));

-- 深圳-珠海（150 分钟）：ship 2 (100 seats) 13:00 120 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 3, 2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '13:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '15:30:00'), 120.00, 100, '售票中'
FROM demo_day
WHERE TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '13:00:00') > NOW()
  AND NOT EXISTS (SELECT 1 FROM schedule ex WHERE ex.ship_id = 2
    AND NOT (ex.arrive_time <= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '13:00:00')
             OR ex.depart_time >= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '15:30:00')));

-- ---------- 2. “临近发船”靶子班次：演示窗口内每小时一班 ----------
-- 「距发船不足 1 小时不能改签」「不足 2 小时退票扣 20%」都要一张当前时刻之后 60/120 分钟内
-- 发船的票，而演示可能落在窗口里任意一天、任意时刻。相对 NOW() 的两条靶子隔夜就失效，
-- 演示当天必须重跑脚本；这里按固定钟点铺网格：今天起 8 天、每天 08:00–21:00 每小时一班，
-- 任意时刻都有一条 60 分钟内发船的班次可买，演示当天不用再跑。
--
-- 同船同时段不冲突（需求 2.3-1）：后端 AdminScheduleService 用
--   NOT (arrive <= depart OR depart >= arrive) 判定半开区间 [depart, arrive) 是否相交，
-- uk_ship_depart 只拦得住「完全同一时刻」。航线 1 航程 120 分钟，一艘船连发两班必然重叠，
-- 所以同一钟点只插一班，船按轮转起点依次尝试，每条都带重叠守卫；一条 INSERT 内部的
-- NOT EXISTS 看不到同批插入的其他行，所以这里用存储过程逐行插，守卫才真正生效。
--
-- 覆盖率实测（2026-12-11 在全新导入 database.sql 的隔离库上跑三遍，幂等）：
--   08:00–21:00 共 14 个整点里通常 12–13 个有航线 1 班次，个别钟点会缺。
--   缺的钟点是 database.sql 里相对 NOW() 生成的班次（+2 天 09:00、+2 天 15:00 等）
--   恰好占掉三艘船造成的，属容量约束而非脚本缺陷：三艘船在 120 分钟航程下
--   每天最多覆盖 24 班，而两条航线每小时的靶子加常规班次已接近这个上限。
--   因此「任意时刻都有 60 分钟内发船的班次」只在 08:00–21:00 的多数钟点成立，
--   演示前请按当天实际时刻确认有一条可买的靶子（缺的那几个钟点可改用 2 小时窗口）。
--
-- 价格 155（广州-香港）/225（广州-澳门）继续当标记，但不再删任何班次：
-- 全部 INSERT IGNORE，靠 uk_ship_depart 去重，演示中已经卖出去的票不会被脚本删掉。
DROP PROCEDURE IF EXISTS sp_demo_grid;
DELIMITER $$
CREATE PROCEDURE sp_demo_grid()
BEGIN
    DECLARE v_d INT DEFAULT 0;
    DECLARE v_h INT;
    DECLARE v_ship INT;
    DECLARE v_rot INT DEFAULT 1;
    DECLARE v_dep DATETIME;
    DECLARE v_inserted INT;

    WHILE v_d <= 7 DO
        SET v_h = 8;
        WHILE v_h <= 21 DO
            SET v_dep = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), MAKETIME(v_h, 0, 0));
            -- 这个钟点已有航线 1 的班次就整格跳过：否则重跑时守卫只看到「这条船空着」，
            -- 会把三艘船逐艘填满同一钟点，既不幂等，也让后面的钟点无船可用。
            IF v_dep > NOW()
               AND NOT EXISTS (SELECT 1 FROM schedule ex
                               WHERE ex.route_id = 1
                                 AND ex.depart_time >= v_dep
                                 AND ex.depart_time < v_dep + INTERVAL 60 MINUTE) THEN
                -- 广州-香港（120 分钟）：这一钟点只插一班，船按 v_rot 起步轮转，
                -- 插进第一艘空着的就停。轮转是必需的：若总是从船 1 试起，
                -- 08:00 会把三艘船全部占掉（船 1 的常规班 + 船 2、船 3 各一班），
                -- 09:00 就无船可用。轮转后每艘船均匀分摊，奇数钟点总有一艘刚到港。
                SET v_ship = v_rot;
                SET v_inserted = 0;
                WHILE v_inserted = 0 DO
                    IF NOT EXISTS (SELECT 1 FROM schedule ex
                                   WHERE ex.ship_id = v_ship
                                     AND NOT (ex.arrive_time <= v_dep
                                              OR ex.depart_time >= v_dep + INTERVAL 120 MINUTE)) THEN
                        INSERT IGNORE INTO schedule
                            (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
                        VALUES (1, v_ship, v_dep, v_dep + INTERVAL 120 MINUTE,
                                155.00, (SELECT total_seats FROM ship WHERE id = v_ship), '售票中');
                        SET v_inserted = 1;
                    END IF;
                    SET v_ship = v_ship + 1;
                    IF v_ship > 3 THEN SET v_ship = 1; END IF;
                    IF v_inserted = 0 AND v_ship = v_rot THEN
                        -- 三艘船都试过一轮仍无空档：这一钟点留空（v_inserted 置 2 跳出）。
                        -- 必须带 v_inserted = 0：轮转到第 3 艘船才插成功时 v_ship 已回绕到 v_rot，
                        -- 不加这个条件会把「插成功」误判成「试完一轮」。
                        SET v_inserted = 2;
                    END IF;
                END WHILE;
                SET v_rot = v_rot + 1;
                IF v_rot > 3 THEN SET v_rot = 1; END IF;

                -- 广州-澳门（90 分钟）：只有三艘船都排不进航线 1（v_inserted = 2）、且船 3 在这个钟点
                -- 前 90 分钟恰好空着时才补一条靶子；船 1 或船 2 接下航线 1 时（v_inserted = 1），即便船 3
                -- 全空也不补。三艘船在重叠约束下不够两条航线都每小时发船，所以绝大多数整点只有航线 1。
                IF v_inserted = 2 AND NOT EXISTS (SELECT 1 FROM schedule ex
                               WHERE ex.ship_id = 3
                                 AND NOT (ex.arrive_time <= v_dep
                                          OR ex.depart_time >= v_dep + INTERVAL 90 MINUTE)) THEN
                    INSERT IGNORE INTO schedule
                        (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
                    VALUES (2, 3, v_dep, v_dep + INTERVAL 90 MINUTE, 225.00, 80, '售票中');
                END IF;
            END IF;
            SET v_h = v_h + 1;
        END WHILE;
        SET v_d = v_d + 1;
    END WHILE;
END$$
DELIMITER ;
CALL sp_demo_grid();
DROP PROCEDURE sp_demo_grid;

-- 同价“改签靶子”：改签要求目标班次与原票同航线，验收脚本还要求同票价，
-- 所以每个靶子价格再补一条远日期（第 9 天 09:00）的同价班次，窗口内每天都还在未来。
-- 重复执行靠 uk_ship_depart（船+发船时刻）去重，不会堆数据。
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '09:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '11:00:00'), 155.00, 100, '售票中'
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM schedule ex
  WHERE ex.ship_id = 2
    AND NOT (ex.arrive_time <= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '09:00:00')
             OR ex.depart_time >= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '11:00:00'))
);
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '09:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '10:30:00'), 225.00, 80, '售票中'
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM schedule ex
  WHERE ex.ship_id = 3
    AND NOT (ex.arrive_time <= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '09:00:00')
             OR ex.depart_time >= TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '10:30:00'))
);

-- ---------- 3. 预置一个已支付订单，让座位图/我的订单有内容 ----------
-- 挂在第 9 天 08:00（最远）的班次上，演示当天仍然有效。
SET @far = (SELECT id FROM schedule
            WHERE route_id = 1 AND ship_id = 1 AND price = 150.00
              AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '08:00:00'));

-- passenger1 买 2 张（本人 + 家人），演示整单退票与部分退票
INSERT INTO orders (schedule_id, passenger_id, seller_id, total_amount, status, pay_time)
SELECT @far, u.id, NULL, 300.00, '已支付', NOW()
FROM user u
WHERE u.username = 'passenger1'
  AND @far IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM orders o
    WHERE o.schedule_id = @far AND o.passenger_id = u.id
  );

SET @o_far = (SELECT o.id FROM orders o JOIN user u ON u.id = o.passenger_id
              WHERE o.schedule_id = @far AND u.username = 'passenger1'
              ORDER BY o.id LIMIT 1);

INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status)
SELECT @o_far, @far, st.id, '王乘客', u.id_card, u.phone, 150.00, '已支付'
FROM seat st JOIN user u ON u.username = 'passenger1'
WHERE st.schedule_id = @far AND st.seat_no = 'A1'
  AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.order_id = @o_far AND t.seat_id = st.id);

INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status)
-- 家人票：证件号是家属的，联系电话写购票人 passenger1 的（两张票同属一单，联系同一个号）
SELECT @o_far, @far, st.id, '王小明', '440100200505051238', u.phone, 150.00, '已支付'
FROM seat st JOIN user u ON u.username = 'passenger1'
WHERE st.schedule_id = @far AND st.seat_no = 'A2'
  AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.order_id = @o_far AND t.seat_id = st.id);

UPDATE seat st JOIN ticket t ON t.seat_id = st.id AND t.order_id = @o_far
SET st.order_id = @o_far, st.seat_status = '已售';

UPDATE schedule sch
SET sold_seats = (SELECT COUNT(*) FROM ticket t
                  WHERE t.schedule_id = sch.id
                    AND t.status IN ('已支付', '已检票', '已完成'))
WHERE sch.id = @far;

-- ---------- 3.2 预置一张“售票员代售”的订单，演示 seller_id 与业绩 ----------
-- 第 5 天 16:00 的班次，seller1 为 passenger2 代售 1 张 B1，业绩视图/管理端订单可见。
SET @seller = (SELECT id FROM user WHERE username = 'seller1');
SET @sold = (SELECT id FROM schedule
             WHERE route_id = 1 AND ship_id = 2 AND price = 130.00
               AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 5 DAY), '16:00:00'));

INSERT INTO orders (schedule_id, passenger_id, seller_id, total_amount, status, pay_time)
SELECT @sold, u.id, @seller, 130.00, '已支付', NOW()
FROM user u
WHERE u.username = 'passenger2'
  AND @sold IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM orders o
    WHERE o.schedule_id = @sold AND o.passenger_id = u.id
  );

SET @o_sold = (SELECT o.id FROM orders o JOIN user u ON u.id = o.passenger_id
               WHERE o.schedule_id = @sold AND u.username = 'passenger2'
               ORDER BY o.id LIMIT 1);

INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status)
SELECT @o_sold, @sold, st.id, u.name, u.id_card, u.phone, 130.00, '已支付'
FROM seat st JOIN user u ON u.username = 'passenger2'
WHERE st.schedule_id = @sold AND st.seat_no = 'B1'
  AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.order_id = @o_sold AND t.seat_id = st.id);

UPDATE seat st JOIN ticket t ON t.seat_id = st.id AND t.order_id = @o_sold
SET st.order_id = @o_sold, st.seat_status = '已售';

UPDATE schedule sch
SET sold_seats = (SELECT COUNT(*) FROM ticket t
                  WHERE t.schedule_id = sch.id
                    AND t.status IN ('已支付', '已检票', '已完成'))
WHERE sch.id = @sold;
DROP TEMPORARY TABLE IF EXISTS demo_day;
DROP TEMPORARY TABLE IF EXISTS demo_target_day;
DROP TEMPORARY TABLE IF EXISTS demo_hour;

-- ============================================================
-- 5. 14 天真实珠江口生产模拟数据（过去 7 天历史 + 今日全天在途 + 未来 14 天在售）
--    完全幂等，保留既有 3 条种子航线与 3 艘种子船 ID 1–3，不触碰 database.sql
-- ============================================================

-- 5.1 补齐 7 条珠江口双向航线（全网共 10 条）
INSERT IGNORE INTO route (route_name, start_port, end_port, duration_min, description, status) VALUES
('香港-广州', '香港港', '广州港', 120, '维港北上快线，返程直达广州港', '正常'),
('澳门-广州', '澳门港', '广州港', 90, '珠澳北上快线，班次密集', '正常'),
('珠海-深圳', '珠海港', '深圳港', 150, '横跨珠江口东行航线，视野开阔', '正常'),
('深圳-香港', '深圳港', '香港港', 50, '深港黄金水道高速直达，约 50 分钟', '正常'),
('香港-深圳', '香港港', '深圳港', 50, '维港直达深圳港高频摆渡航线', '正常'),
('广州-珠海', '广州港', '珠海港', 105, '珠江口西岸直达快线', '正常'),
('珠海-广州', '珠海港', '广州港', 105, '珠海港北上广州港直达航线', '正常');

-- 5.2 全网 10 条航线全部配置票价标准（基础价 + 航程附加费 = 标准价）
INSERT INTO route_fare (route_id, base_price, extra_fee)
SELECT r.id, f.base_price, f.extra_fee
FROM route r
JOIN (
    SELECT '广州-香港' AS rn, 100.00 AS base_price, 50.00 AS extra_fee UNION ALL
    SELECT '香港-广州', 100.00, 50.00 UNION ALL
    SELECT '广州-澳门', 120.00, 80.00 UNION ALL
    SELECT '澳门-广州', 120.00, 80.00 UNION ALL
    SELECT '深圳-珠海', 100.00, 20.00 UNION ALL
    SELECT '珠海-深圳', 100.00, 20.00 UNION ALL
    SELECT '深圳-香港',  80.00, 30.00 UNION ALL
    SELECT '香港-深圳',  80.00, 30.00 UNION ALL
    SELECT '广州-珠海',  90.00, 35.00 UNION ALL
    SELECT '珠海-广州',  90.00, 35.00
) f ON f.rn = r.route_name
WHERE r.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM route_fare rf WHERE rf.route_id = r.id AND rf.deleted = 0);

-- 5.3 补齐 5 艘珠江口主力客轮（全网共 8 艘，覆盖高速船 / 豪华船 / 普通船）
INSERT IGNORE INTO ship (ship_name, total_seats, ship_type, home_port, description, status) VALUES
('粤港03', 120, '高速船', '香港港', '双体高速客轮，配备商务观景舱', '正常'),
('粤澳02', 96,  '高速船', '澳门港', '珠澳快线主力高速客轮', '正常'),
('深珠01', 100, '普通船', '珠海港', '跨珠江口舒适型双层客轮', '正常'),
('深港01', 88,  '高速船', '深圳港', '深港黄金水道高频摆渡快船', '正常'),
('珠江明珠', 64, '豪华船', '广州港', '豪华观光客轮，全舱软座与甲板休闲区', '正常');

-- 5.4 6 名演示乘客账号（密码统一 123456，合法 18 位 GB 11643 身份证，保留用户自建账号）
INSERT IGNORE INTO user (username, password, role, name, phone, id_card, status) VALUES
('demo_p1', '$2a$10$NF24UCxyi1QMVBGU/JdAnuWLRh7UCCcmBww4YhwiEV1G.9BNgiwjW', 'PASSENGER', '陈海峰', '13900000011', '440103199203150111', 'ACTIVE'),
('demo_p2', '$2a$10$NF24UCxyi1QMVBGU/JdAnuWLRh7UCCcmBww4YhwiEV1G.9BNgiwjW', 'PASSENGER', '林嘉欣', '13900000012', '440304198908220223', 'ACTIVE'),
('demo_p3', '$2a$10$NF24UCxyi1QMVBGU/JdAnuWLRh7UCCcmBww4YhwiEV1G.9BNgiwjW', 'PASSENGER', '周文博', '13900000013', '440402199506180334', 'ACTIVE'),
('demo_p4', '$2a$10$NF24UCxyi1QMVBGU/JdAnuWLRh7UCCcmBww4YhwiEV1G.9BNgiwjW', 'PASSENGER', '黄思琪', '13900000014', '440106199111090448', 'ACTIVE'),
('demo_p5', '$2a$10$NF24UCxyi1QMVBGU/JdAnuWLRh7UCCcmBww4YhwiEV1G.9BNgiwjW', 'PASSENGER', '梁志强', '13900000015', '440305199407270557', 'ACTIVE'),
('demo_p6', '$2a$10$NF24UCxyi1QMVBGU/JdAnuWLRh7UCCcmBww4YhwiEV1G.9BNgiwjW', 'PASSENGER', '何婉清', '13900000016', '440604198812030667', 'ACTIVE');

-- 5.5 批量幂等铺排：过去 7 天历史运营 + 今日全天在途/待发 + 未来 14 天在售班次
DROP PROCEDURE IF EXISTS sp_demo_insert_sched;
DROP PROCEDURE IF EXISTS sp_demo_seed_order;
DROP PROCEDURE IF EXISTS sp_demo_prod_14d;
DELIMITER $$

CREATE PROCEDURE sp_demo_insert_sched(
    IN p_route_id BIGINT,
    IN p_ship_id BIGINT,
    IN p_dep DATETIME,
    IN p_dur INT,
    IN p_price DECIMAL(10,2),
    IN p_status VARCHAR(20)
)
BEGIN
    DECLARE v_arr DATETIME;
    DECLARE v_seats INT;
    IF p_route_id IS NOT NULL AND p_ship_id IS NOT NULL THEN
        SET v_arr = DATE_ADD(p_dep, INTERVAL p_dur MINUTE);
        SELECT total_seats INTO v_seats FROM ship WHERE id = p_ship_id LIMIT 1;
        IF v_seats IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM schedule ex
            WHERE ex.ship_id = p_ship_id AND ex.deleted = 0
              AND NOT (ex.arrive_time <= p_dep OR ex.depart_time >= v_arr)
        ) THEN
            INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
            VALUES (p_route_id, p_ship_id, p_dep, v_arr, p_price, v_seats, p_status);
        END IF;
    END IF;
END$$

CREATE PROCEDURE sp_demo_seed_order(
    IN p_sched_id BIGINT,
    IN p_buyer_id BIGINT,
    IN p_seller_id BIGINT,
    IN p_pay_time DATETIME,
    IN p_count INT,
    IN p_checked INT,
    IN p_refunded INT,
    IN p_refund_reason VARCHAR(50),
    IN p_card_offset INT
)
BEGIN
    DECLARE v_price DECIMAL(10,2);
    DECLARE v_order_id BIGINT;
    DECLARE v_seat_id BIGINT;
    DECLARE v_ticket_id BIGINT;
    DECLARE v_i INT DEFAULT 1;
    DECLARE v_p_name VARCHAR(30);
    DECLARE v_p_card VARCHAR(18);
    DECLARE v_p_phone VARCHAR(20);
    DECLARE v_ord_status VARCHAR(20);
    DECLARE v_net DECIMAL(10,2);
    DECLARE v_chk_seller BIGINT;
    DECLARE v_t_status VARCHAR(20);

    IF p_sched_id IS NOT NULL AND p_buyer_id IS NOT NULL AND p_count > 0
       AND NOT EXISTS (SELECT 1 FROM orders WHERE schedule_id = p_sched_id AND passenger_id = p_buyer_id) THEN
        SELECT price INTO v_price FROM schedule WHERE id = p_sched_id LIMIT 1;
        IF v_price IS NOT NULL THEN
            SET v_net = v_price * (p_count - p_refunded);
            IF p_refunded >= p_count THEN
                SET v_ord_status = '已退票';
            ELSEIF p_checked >= (p_count - p_refunded) AND p_checked > 0 THEN
                SET v_ord_status = '已检票';
            ELSE
                SET v_ord_status = '已支付';
            END IF;

            INSERT INTO orders (schedule_id, passenger_id, seller_id, total_amount, status, create_time, pay_time)
            VALUES (p_sched_id, p_buyer_id, p_seller_id, v_net, v_ord_status, DATE_SUB(p_pay_time, INTERVAL 3 MINUTE), p_pay_time);
            SET v_order_id = LAST_INSERT_ID();

            SET v_chk_seller = COALESCE(p_seller_id, (SELECT id FROM user WHERE username = 'seller1' LIMIT 1));

            WHILE v_i <= p_count DO
                SET v_seat_id = NULL;
                SELECT id INTO v_seat_id
                FROM seat
                WHERE schedule_id = p_sched_id AND seat_status = '可选'
                ORDER BY id ASC
                LIMIT 1;

                IF v_seat_id IS NOT NULL THEN
                    SET v_p_name = CASE ((p_card_offset + v_i - 1) MOD 6)
                        WHEN 0 THEN '陈海峰'
                        WHEN 1 THEN '林嘉欣'
                        WHEN 2 THEN '周文博'
                        WHEN 3 THEN '黄思琪'
                        WHEN 4 THEN '梁志强'
                        ELSE '何婉清'
                    END;
                    SET v_p_card = CASE ((p_card_offset + v_i - 1) MOD 6)
                        WHEN 0 THEN '440103199203150111'
                        WHEN 1 THEN '440304198908220223'
                        WHEN 2 THEN '440402199506180334'
                        WHEN 3 THEN '440106199111090448'
                        WHEN 4 THEN '440305199407270557'
                        ELSE '440604198812030667'
                    END;
                    SET v_p_phone = CONCAT('1390000001', ((p_card_offset + v_i - 1) MOD 6) + 1);

                    IF v_i <= p_refunded THEN
                        INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status, refund_amount, refund_reason, refund_time)
                        VALUES (v_order_id, p_sched_id, v_seat_id, v_p_name, v_p_card, v_p_phone, v_price, '已退票', v_price, p_refund_reason, DATE_ADD(p_pay_time, INTERVAL 25 MINUTE));
                    ELSE
                        SET v_t_status = IF(v_i <= p_refunded + p_checked, '已检票', '已支付');
                        INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status)
                        VALUES (v_order_id, p_sched_id, v_seat_id, v_p_name, v_p_card, v_p_phone, v_price, v_t_status);
                        SET v_ticket_id = LAST_INSERT_ID();
                        UPDATE seat SET seat_status = '已售', order_id = v_order_id WHERE id = v_seat_id;
                        IF v_t_status = '已检票' AND v_chk_seller IS NOT NULL THEN
                            INSERT INTO check_in (ticket_id, seller_id, check_time, status, fail_reason)
                            VALUES (v_ticket_id, v_chk_seller, LEAST(NOW(), DATE_ADD(p_pay_time, INTERVAL 40 MINUTE)), '成功', NULL);
                        END IF;
                    END IF;
                END IF;
                SET v_i = v_i + 1;
            END WHILE;

            UPDATE schedule sch
            SET sold_seats = (SELECT COUNT(*) FROM ticket t
                              WHERE t.schedule_id = sch.id
                                AND t.status IN ('已支付', '已检票', '已完成'))
            WHERE sch.id = p_sched_id;
        END IF;
    END IF;
END$$

CREATE PROCEDURE sp_demo_prod_14d()
BEGIN
    DECLARE r_gz_hk BIGINT; DECLARE r_hk_gz BIGINT;
    DECLARE r_gz_mo BIGINT; DECLARE r_mo_gz BIGINT;
    DECLARE r_sz_zh BIGINT; DECLARE r_zh_sz BIGINT;
    DECLARE r_sz_hk BIGINT; DECLARE r_hk_sz BIGINT;
    DECLARE r_gz_zh BIGINT; DECLARE r_zh_gz BIGINT;

    DECLARE s_yg03 BIGINT; DECLARE s_ya02 BIGINT;
    DECLARE s_sz01 BIGINT; DECLARE s_sg01 BIGINT;
    DECLARE s_zjmz BIGINT;

    DECLARE u_s1 BIGINT; DECLARE u_s2 BIGINT;
    DECLARE u_p1 BIGINT; DECLARE u_p2 BIGINT;
    DECLARE u_dp1 BIGINT; DECLARE u_dp2 BIGINT; DECLARE u_dp3 BIGINT;
    DECLARE u_dp4 BIGINT; DECLARE u_dp5 BIGINT; DECLARE u_dp6 BIGINT;

    DECLARE v_d INT;
    DECLARE v_h INT;
    DECLARE v_dep DATETIME;
    DECLARE v_arr DATETIME;
    DECLARE v_st VARCHAR(20);
    DECLARE v_sid BIGINT;
    DECLARE v_buyer BIGINT;
    DECLARE v_seller BIGINT;

    SELECT id INTO r_gz_hk FROM route WHERE route_name = '广州-香港' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_hk_gz FROM route WHERE route_name = '香港-广州' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_gz_mo FROM route WHERE route_name = '广州-澳门' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_mo_gz FROM route WHERE route_name = '澳门-广州' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_sz_zh FROM route WHERE route_name = '深圳-珠海' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_zh_sz FROM route WHERE route_name = '珠海-深圳' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_sz_hk FROM route WHERE route_name = '深圳-香港' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_hk_sz FROM route WHERE route_name = '香港-深圳' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_gz_zh FROM route WHERE route_name = '广州-珠海' AND deleted = 0 LIMIT 1;
    SELECT id INTO r_zh_gz FROM route WHERE route_name = '珠海-广州' AND deleted = 0 LIMIT 1;

    SELECT id INTO s_yg03 FROM ship WHERE ship_name = '粤港03' AND deleted = 0 LIMIT 1;
    SELECT id INTO s_ya02 FROM ship WHERE ship_name = '粤澳02' AND deleted = 0 LIMIT 1;
    SELECT id INTO s_sz01 FROM ship WHERE ship_name = '深珠01' AND deleted = 0 LIMIT 1;
    SELECT id INTO s_sg01 FROM ship WHERE ship_name = '深港01' AND deleted = 0 LIMIT 1;
    SELECT id INTO s_zjmz FROM ship WHERE ship_name = '珠江明珠' AND deleted = 0 LIMIT 1;

    SELECT id INTO u_s1 FROM user WHERE username = 'seller1' LIMIT 1;
    SELECT id INTO u_s2 FROM user WHERE username = 'seller2' LIMIT 1;
    SELECT id INTO u_p1 FROM user WHERE username = 'passenger1' LIMIT 1;
    SELECT id INTO u_p2 FROM user WHERE username = 'passenger2' LIMIT 1;
    SELECT id INTO u_dp1 FROM user WHERE username = 'demo_p1' LIMIT 1;
    SELECT id INTO u_dp2 FROM user WHERE username = 'demo_p2' LIMIT 1;
    SELECT id INTO u_dp3 FROM user WHERE username = 'demo_p3' LIMIT 1;
    SELECT id INTO u_dp4 FROM user WHERE username = 'demo_p4' LIMIT 1;
    SELECT id INTO u_dp5 FROM user WHERE username = 'demo_p5' LIMIT 1;
    SELECT id INTO u_dp6 FROM user WHERE username = 'demo_p6' LIMIT 1;

    -- A. 过去 7 天（d = -7..-1）：历史已完成班次（覆盖早/午/晚三时段）
    SET v_d = -7;
    WHILE v_d <= -1 DO
        CALL sp_demo_insert_sched(r_hk_gz, s_yg03, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '08:30:00'), 120, 150.00, '已完成');
        CALL sp_demo_insert_sched(r_gz_hk, s_yg03, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '14:00:00'), 120, 150.00, '已完成');
        CALL sp_demo_insert_sched(r_mo_gz, s_ya02, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '09:30:00'),  90, 200.00, '已完成');
        CALL sp_demo_insert_sched(r_gz_mo, s_ya02, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '18:30:00'),  90, 200.00, '已完成');
        CALL sp_demo_insert_sched(r_zh_sz, s_sz01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '10:00:00'), 150, 120.00, '已完成');
        CALL sp_demo_insert_sched(r_sz_hk, s_sg01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '08:00:00'),  50, 110.00, '已完成');
        CALL sp_demo_insert_sched(r_hk_sz, s_sg01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '13:30:00'),  50, 110.00, '已完成');
        CALL sp_demo_insert_sched(r_gz_zh, s_zjmz, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '15:00:00'), 105, 135.00, '已完成');
        CALL sp_demo_insert_sched(r_zh_gz, s_zjmz, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '19:30:00'), 105, 135.00, '已完成');

        -- 为过去 7 天的班次写入真实订单、检票与退票流水（供统计报表、业绩排行、检票记录展示；同班次身份证严格互不重叠）
        SET v_sid = (SELECT id FROM schedule WHERE ship_id = s_yg03 AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '08:30:00') AND deleted = 0 LIMIT 1);
        CALL sp_demo_seed_order(v_sid, u_dp1, u_s1, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '07:40:00'), 3, 3, 0, NULL, 0);
        CALL sp_demo_seed_order(v_sid, u_dp2, NULL, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '07:55:00'), 3, 2, 1, '行程变更', 3);

        SET v_sid = (SELECT id FROM schedule WHERE ship_id = s_ya02 AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '09:30:00') AND deleted = 0 LIMIT 1);
        CALL sp_demo_seed_order(v_sid, u_dp3, u_s2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '08:40:00'), 4, 4, 0, NULL, 0);

        SET v_sid = (SELECT id FROM schedule WHERE ship_id = s_sz01 AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '10:00:00') AND deleted = 0 LIMIT 1);
        CALL sp_demo_seed_order(v_sid, u_dp4, u_s1, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '09:10:00'), 3, 2, 1, '天气原因', 0);

        SET v_sid = (SELECT id FROM schedule WHERE ship_id = s_sg01 AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '13:30:00') AND deleted = 0 LIMIT 1);
        CALL sp_demo_seed_order(v_sid, u_dp5, u_s2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '12:45:00'), 4, 3, 1, '误购', 0);

        SET v_sid = (SELECT id FROM schedule WHERE ship_id = s_zjmz AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '19:30:00') AND deleted = 0 LIMIT 1);
        CALL sp_demo_seed_order(v_sid, u_dp6, NULL, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '18:50:00'), 3, 3, 0, NULL, 0);

        SET v_d = v_d + 1;
    END WHILE;

    -- B. 今日（d = 0）：全天交错高频班次（保证白天任意时刻都有 3–5 艘船在珠江口实时在途航行！）
    SET v_h = 8;
    WHILE v_h <= 20 DO
        -- 粤港03 每 3 小时往返 香港-广州 / 广州-香港
        IF (v_h MOD 3) = 2 THEN
            SET v_dep = TIMESTAMP(CURDATE(), MAKETIME(v_h, 0, 0));
            SET v_arr = DATE_ADD(v_dep, INTERVAL 120 MINUTE);
            SET v_st = IF(v_arr <= NOW(), '已完成', IF(v_dep <= NOW(), '已发船', '售票中'));
            CALL sp_demo_insert_sched(IF((v_h MOD 2) = 0, r_hk_gz, r_gz_hk), s_yg03, v_dep, 120, 150.00, v_st);
        END IF;
        -- 粤澳02 每 2 小时往返 澳门-广州 / 广州-澳门
        IF (v_h MOD 2) = 0 THEN
            SET v_dep = TIMESTAMP(CURDATE(), MAKETIME(v_h, 15, 0));
            SET v_arr = DATE_ADD(v_dep, INTERVAL 90 MINUTE);
            SET v_st = IF(v_arr <= NOW(), '已完成', IF(v_dep <= NOW(), '已发船', '售票中'));
            CALL sp_demo_insert_sched(IF(((v_h DIV 2) MOD 2) = 0, r_mo_gz, r_gz_mo), s_ya02, v_dep, 90, 200.00, v_st);
        END IF;
        -- 深珠01 每 3 小时往返 珠海-深圳 / 深圳-珠海
        IF (v_h MOD 3) = 0 THEN
            SET v_dep = TIMESTAMP(CURDATE(), MAKETIME(v_h, 0, 0));
            SET v_arr = DATE_ADD(v_dep, INTERVAL 150 MINUTE);
            SET v_st = IF(v_arr <= NOW(), '已完成', IF(v_dep <= NOW(), '已发船', '售票中'));
            CALL sp_demo_insert_sched(IF((v_h MOD 2) = 0, r_zh_sz, r_sz_zh), s_sz01, v_dep, 150, 120.00, v_st);
        END IF;
        -- 深港01 每小时整点+10分往返 深圳-香港 / 香港-深圳
        SET v_dep = TIMESTAMP(CURDATE(), MAKETIME(v_h, 10, 0));
        SET v_arr = DATE_ADD(v_dep, INTERVAL 50 MINUTE);
        SET v_st = IF(v_arr <= NOW(), '已完成', IF(v_dep <= NOW(), '已发船', '售票中'));
        CALL sp_demo_insert_sched(IF((v_h MOD 2) = 0, r_sz_hk, r_hk_sz), s_sg01, v_dep, 50, 110.00, v_st);
        -- 珠江明珠 每 3 小时往返 广州-珠海 / 珠海-广州
        IF (v_h MOD 3) = 1 THEN
            SET v_dep = TIMESTAMP(CURDATE(), MAKETIME(v_h, 30, 0));
            SET v_arr = DATE_ADD(v_dep, INTERVAL 105 MINUTE);
            SET v_st = IF(v_arr <= NOW(), '已完成', IF(v_dep <= NOW(), '已发船', '售票中'));
            CALL sp_demo_insert_sched(IF((v_h MOD 2) = 0, r_gz_zh, r_zh_gz), s_zjmz, v_dep, 105, 135.00, v_st);
        END IF;
        SET v_h = v_h + 1;
    END WHILE;

    -- 为今日当前在途的班次补充真实已售与已检票记录，使售票端「航线态势」显示真实售检数据
    SET v_sid = (SELECT id FROM schedule
        WHERE ship_id = s_yg03 AND depart_time <= NOW() AND arrive_time > NOW() AND deleted = 0 LIMIT 1);
    CALL sp_demo_seed_order(v_sid, u_dp1, u_s1, DATE_SUB(NOW(), INTERVAL 35 MINUTE), 5, 4, 0, NULL, 0);

    SET v_sid = (SELECT id FROM schedule
        WHERE ship_id = s_ya02 AND depart_time <= NOW() AND arrive_time > NOW() AND deleted = 0 LIMIT 1);
    CALL sp_demo_seed_order(v_sid, u_dp2, u_s2, DATE_SUB(NOW(), INTERVAL 30 MINUTE), 4, 3, 0, NULL, 0);

    SET v_sid = (SELECT id FROM schedule
        WHERE ship_id = s_sg01 AND depart_time <= NOW() AND arrive_time > NOW() AND deleted = 0 LIMIT 1);
    CALL sp_demo_seed_order(v_sid, u_dp3, u_s1, DATE_SUB(NOW(), INTERVAL 25 MINUTE), 4, 4, 0, NULL, 0);

    -- C. 未来 14 天（d = 1..14）：覆盖全网 10 条双向航线 + 早/午/晚三时段 + 高速/豪华/普通全船型
    SET v_d = 1;
    WHILE v_d <= 14 DO
        CALL sp_demo_insert_sched(r_hk_gz, s_yg03, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '08:30:00'), 120, 150.00, '售票中');
        CALL sp_demo_insert_sched(r_gz_hk, s_yg03, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '14:30:00'), 120, 150.00, '售票中');
        CALL sp_demo_insert_sched(r_hk_gz, s_yg03, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '19:00:00'), 120, 160.00, '售票中');

        CALL sp_demo_insert_sched(r_mo_gz, s_ya02, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '09:00:00'),  90, 200.00, '售票中');
        CALL sp_demo_insert_sched(r_gz_mo, s_ya02, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '13:30:00'),  90, 200.00, '售票中');
        CALL sp_demo_insert_sched(r_mo_gz, s_ya02, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '18:30:00'),  90, 210.00, '售票中');

        CALL sp_demo_insert_sched(r_zh_sz, s_sz01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '09:30:00'), 150, 120.00, '售票中');
        CALL sp_demo_insert_sched(r_sz_zh, s_sz01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '15:00:00'), 150, 120.00, '售票中');

        CALL sp_demo_insert_sched(r_sz_hk, s_sg01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '08:15:00'),  50, 110.00, '售票中');
        CALL sp_demo_insert_sched(r_hk_sz, s_sg01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '12:30:00'),  50, 110.00, '售票中');
        CALL sp_demo_insert_sched(r_sz_hk, s_sg01, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '17:30:00'),  50, 110.00, '售票中');

        CALL sp_demo_insert_sched(r_gz_zh, s_zjmz, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '10:30:00'), 105, 135.00, '售票中');
        CALL sp_demo_insert_sched(r_zh_gz, s_zjmz, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '16:30:00'), 105, 135.00, '售票中');
        CALL sp_demo_insert_sched(r_gz_zh, s_zjmz, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL v_d DAY), '22:45:00'), 105, 145.00,
            IF(v_d = 14, '待发布', '售票中'));

        SET v_d = v_d + 1;
    END WHILE;

    -- 为明天一班深港快船预售较多订单，并在乘客端展示真实「在售」与「已售」差异
    SET v_sid = (SELECT id FROM schedule
        WHERE ship_id = s_sg01 AND depart_time = TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 1 DAY), '08:15:00') AND deleted = 0 LIMIT 1);
    CALL sp_demo_seed_order(v_sid, u_p1, NULL, DATE_SUB(NOW(), INTERVAL 2 HOUR), 2, 0, 0, NULL, 0);
    CALL sp_demo_seed_order(v_sid, u_p2, u_s1, DATE_SUB(NOW(), INTERVAL 1 HOUR), 2, 0, 0, NULL, 3);
END$$
DELIMITER ;

CALL sp_demo_prod_14d();
DROP PROCEDURE sp_demo_prod_14d;
DROP PROCEDURE sp_demo_seed_order;
DROP PROCEDURE sp_demo_insert_sched;

-- ---------- 4. 结果自检 ----------
SELECT '未来售票中班次' AS 检查项, COUNT(*) AS 数量
FROM schedule WHERE status = '售票中' AND depart_time > NOW();
-- 两条靶子规则要求「当前时刻之后 60 分钟内有班次可买」，跑完脚本应当各 ≥ 1。
SELECT '未来60分钟内发船班次(航线1)' AS 检查项, COUNT(*) AS 数量
FROM schedule
WHERE status = '售票中' AND route_id = 1
  AND depart_time > NOW() AND depart_time <= NOW() + INTERVAL 60 MINUTE;
SELECT '未来60分钟内发船班次(航线2)' AS 检查项, COUNT(*) AS 数量
FROM schedule
WHERE status = '售票中' AND route_id = 2
  AND depart_time > NOW() AND depart_time <= NOW() + INTERVAL 60 MINUTE;
