-- ============================================================
-- 模块三（班次/选座/购票/退票/改签）演示数据
--
-- 用法：先跑 start.cmd 把 MySQL 和后端(8089) 起来，再跑 demo-seed.cmd
--       （demo-seed.cmd 会读 start.cmd 写下的 temporary\ferry-db.port，端口不用手填）。
-- 设计：所有时间都相对“今天”生成，靠 uk_ship_depart 去重（INSERT IGNORE），
--       预置订单靠「同班次同购票人」去重。因此可重复执行，数据量不翻倍。
-- 答辩窗口：脚本一次性铺够整个窗口的数据，答辩当天不需要再跑一遍——
--       常规班次铺今天起 17 天，临近发船靶子按固定钟点铺网格（见第 2 节）。
-- 注意：与 database.sql 里已有班次撞「船 + 发船时刻」时 INSERT IGNORE 跳过，
--       所以实际条数比 17×4 略少。
-- ============================================================
USE ferry_system;

-- ---------- 1. 今天起 17 天常规班次（触发器自动生成座位） ----------
DROP TEMPORARY TABLE IF EXISTS demo_day;
CREATE TEMPORARY TABLE demo_day (d INT PRIMARY KEY);
INSERT INTO demo_day VALUES (0),(1),(2),(3),(4),(5),(6),(7),(8),(9),(10),(11),(12),(13),(14),(15),(16);

-- 广州-香港（120 分钟）：ship 1 (120 seats) 08:00 150 yuan / ship 2 (100 seats) 16:00 130 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '08:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00'), 150.00, 120, '售票中'
FROM demo_day;
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '16:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '18:00:00'), 130.00, 100, '售票中'
FROM demo_day;

-- 广州-澳门（90 分钟）：ship 3 (80 seats) 10:00 220 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '10:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '11:30:00'), 220.00, 80, '售票中'
FROM demo_day;

-- 深圳-珠海（150 分钟）：ship 2 (100 seats) 13:00 120 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 3, 2, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '13:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), '15:30:00'), 120.00, 100, '售票中'
FROM demo_day;

-- ---------- 2. “临近发船”靶子班次：答辩窗口内每小时一条 ----------
-- 「距发船不足 1 小时不能改签」「不足 2 小时退票扣 20%」都要一张当前时刻之后 60/120 分钟内
-- 发船的票，而答辩可能落在窗口里任意一天、任意时刻。相对 NOW() 的两条靶子隔夜就失效，
-- 答辩当天必须重跑脚本；这里改成按固定钟点铺网格：今天起 8 天、每天 08:00–21:00 每小时一条，
-- 任意时刻都有一条 60 分钟内发船的班次可买，答辩当天不用再跑。
-- 价格 155（广州-香港）/225（广州-澳门）继续当标记，但不再删任何班次：
-- 全部 INSERT IGNORE，靠 uk_ship_depart 去重，演示中已经卖出去的票不会被脚本删掉。
-- 与常规班次撞「船 + 发船时刻」时跳过（船 1 的 08:00、船 3 的 10:00 等），那条常规班次本身就能当靶子。
DROP TEMPORARY TABLE IF EXISTS demo_target_day;
CREATE TEMPORARY TABLE demo_target_day (d INT PRIMARY KEY);
INSERT INTO demo_target_day VALUES (0),(1),(2),(3),(4),(5),(6),(7);
DROP TEMPORARY TABLE IF EXISTS demo_hour;
CREATE TEMPORARY TABLE demo_hour (h INT PRIMARY KEY);
INSERT INTO demo_hour VALUES (8),(9),(10),(11),(12),(13),(14),(15),(16),(17),(18),(19),(20),(21);

INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1,
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), MAKETIME(h, 0, 0)),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), MAKETIME(h, 0, 0)) + INTERVAL 120 MINUTE,
       155.00, 120, '售票中'
FROM demo_target_day CROSS JOIN demo_hour
WHERE TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), MAKETIME(h, 0, 0)) > NOW();

INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3,
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), MAKETIME(h, 0, 0)),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), MAKETIME(h, 0, 0)) + INTERVAL 90 MINUTE,
       225.00, 80, '售票中'
FROM demo_target_day CROSS JOIN demo_hour
WHERE TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL d DAY), MAKETIME(h, 0, 0)) > NOW();

-- 同价“改签靶子”：改签要求目标班次与原票同航线，验收脚本还要求同票价，
-- 所以每个靶子价格再补一条远日期（第 9 天 09:00）的同价班次，窗口内每天都还在未来。
-- 重复执行靠 uk_ship_depart（船+发船时刻）去重，不会堆数据。
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '09:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '11:00:00'), 155.00, 120, '售票中'
FROM DUAL;
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '09:00:00'),
       TIMESTAMP(DATE_ADD(CURDATE(), INTERVAL 9 DAY), '10:30:00'), 225.00, 80, '售票中'
FROM DUAL;

-- ---------- 3. 预置一个已支付订单，让座位图/我的订单有内容 ----------
-- 挂在第 9 天 08:00（最远）的班次上，答辩当天仍然有效。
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