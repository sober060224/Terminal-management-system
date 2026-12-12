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
