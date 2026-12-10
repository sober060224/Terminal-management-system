-- ============================================================
-- 模块三（班次/选座/购票/退票/改签）演示数据
--
-- 用法：先跑 start.cmd 把 MySQL 和后端(8089) 起来，再跑 demo-seed.cmd
--       （demo-seed.cmd 会读 start.cmd 写下的 temporary\ferry-db.port，端口不用手填）。
-- 参数：demo-seed.cmd [演示日期 YYYY-MM-DD [演示时刻 HH:MM]]
--       不传 = 今天此刻（与旧版行为一致）；传了就把整套演示数据锚到那天那个时刻，
--       现在种一次、到那天都还能用。
-- 设计：所有时间都相对「演示日期」生成；常规班次靠 uk_ship_depart 去重（INSERT IGNORE）；
--       临近班次靠价格标记 155/225 先删后插，删不掉（已被订单引用）就不插；
--       两个靶子价格各再配一条远日期同价班次，改签验收才找得到同航线同价目标；
--       预置订单靠「同班次同购票人」去重。因此可重复执行，数据量不翻倍。
-- 答辩当天再跑一次 demo-seed.cmd：两个“临近发船”的靶子班次只有在没被订单引用时才会被
--       刷新到「演示日期+演示时刻」之后；已经在上面留了订单的话保持原样，不会再各多一条。
--       两条临近靶子各算各的（@has155 / @has225）：155 被订单引用时只保留 155 那条，
--       225 照样刷新；两条远日期同价班次永远重插，不受靶子是否被引用影响。
-- 限制：两条“临近发船”靶子锚的是「演示日期+演示时刻」之后 90/45 分钟，
--       只有在那个时刻前后演示才是“临近”；换一天或换时刻演示，先重跑一次 demo-seed.cmd。
-- 注意：锚到今天时，第 1 天 08:00 的班次 database.sql 里已有（船 1 同发船时刻），
--       INSERT IGNORE 会跳过，所以那天只有 3 条常规班次，其余每天 4 条。
-- 限制：演示时刻避开 06:30 和 09:15 —— 靶子会撞上当天 08:00（船 1）/ 10:00（船 3）的
--       常规班次，撞 uk_ship_depart 时脚本会直接报错，换个时刻重跑即可。
-- ============================================================
USE ferry_system;

-- 演示日期 / 演示时刻：demo-seed.cmd 通过 --init-command 传进来；不传（或传空）就是今天此刻。
SET @demo_day  = DATE(IFNULL(@demo_day, CURDATE()));
SET @demo_time = TIME(IFNULL(@demo_time, CURTIME()));
-- 临近靶子的基准时刻：演示日期+时刻若已经过去（当天重跑），退回 NOW()，保证靶子仍在未来。
SET @near_base = GREATEST(TIMESTAMP(@demo_day, @demo_time), NOW());
SET @near155   = @near_base + INTERVAL 90 MINUTE;
SET @near225   = @near_base + INTERVAL 45 MINUTE;

-- ---------- 1. 演示当天起 10 天常规班次（触发器自动生成座位） ----------
DROP TEMPORARY TABLE IF EXISTS demo_day;
CREATE TEMPORARY TABLE demo_day (d INT PRIMARY KEY);
INSERT INTO demo_day VALUES (0),(1),(2),(3),(4),(5),(6),(7),(8),(9);

-- 广州-香港（120 分钟）：ship 1 (120 seats) 08:00 150 yuan / ship 2 (100 seats) 16:00 130 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1, TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '08:00:00'),
       TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '10:00:00'), 150.00, 120, '售票中'
FROM demo_day;
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 2, TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '16:00:00'),
       TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '18:00:00'), 130.00, 100, '售票中'
FROM demo_day;

-- 广州-澳门（90 分钟）：ship 3 (80 seats) 10:00 220 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '10:00:00'),
       TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '11:30:00'), 220.00, 80, '售票中'
FROM demo_day;

-- 深圳-珠海（150 分钟）：ship 2 (100 seats) 13:00 120 yuan
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 3, 2, TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '13:00:00'),
       TIMESTAMP(DATE_ADD(@demo_day, INTERVAL d DAY), '15:30:00'), 120.00, 100, '售票中'
FROM demo_day;

-- ---------- 2. 两个“临近发船”的靶子班次 ----------
-- 价格 155/225 是标记：先把上次种下的同价班次连座位一起删掉，再插新的，
-- 所以答辩前重跑能把它们刷新到“当前时刻之后”。
-- 删除不看 status：靶子班次发船后会被定时任务改成「已发船」，只看「售票中」的话
-- 这些旧靶子会一天留一对、越堆越多；只要没有订单引用，删掉就是安全的。
-- 已被订单或票引用时 FK 不让删（那两张票还要留着演示退票/改签），此时保留旧班次，
-- 并且**不再插新的**（该价格的 @hasXXX > 0 时跳过），否则每次重跑会各多一条。
DELETE st FROM seat st JOIN schedule s ON s.id = st.schedule_id
WHERE s.price IN (155.00, 225.00)
  AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.schedule_id = s.id)
  AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.schedule_id = s.id);
DELETE FROM schedule s
WHERE s.price IN (155.00, 225.00)
  AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.schedule_id = s.id)
  AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.schedule_id = s.id);

-- 每个价格单独判，而且只数「本次要种的那个发船时刻」上的那条：
-- 远日期同价班次如果因为被订单引用而留下来，不能拿它去挡住临近靶子的重插；
-- 换演示日期重跑时，上一次锚点上的旧靶子（哪怕被订单引用）也不能挡住新锚点的靶子。
-- 上面两个 DELETE 已把没被引用的 155/225 班次清掉，所以这里数到的只能是「删不掉的那条」。
SET @far_time = TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 9 DAY), '09:00:00');
SET @has155 = (SELECT COUNT(*) FROM schedule
               WHERE price = 155.00 AND depart_time = @near155);
SET @has225 = (SELECT COUNT(*) FROM schedule
               WHERE price = 225.00 AND depart_time = @near225);

-- 155 元 / +90 分钟：演示「距发船不足 2 小时，退票扣 20% 手续费」
INSERT INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1, @near155, @near155 + INTERVAL 120 MINUTE,
       155.00, 120, '售票中'
FROM DUAL WHERE @has155 = 0;
-- 225 元 / +45 分钟：演示「距发船不足 1 小时，不能改签」
INSERT INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, @near225, @near225 + INTERVAL 90 MINUTE,
       225.00, 80, '售票中'
FROM DUAL WHERE @has225 = 0;

-- 同价“改签靶子”：验收脚本改签要求目标班次与原票同航线、同票价，
-- 而 155/225 只有上面两条靶子班次，没有同价班次可选，改签目标就找不到。
-- 所以每个靶子价格再补一条远日期的同价班次，和靶子一起按价格标记、一起刷新。
-- 这两条不受 @has155 / @has225 限制：靶子被订单引用时它们仍要存在，否则改签找不到同价目标；
-- 重复执行靠 uk_ship_depart（船+发船时刻）去重，不会堆数据。
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 1, 1, TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 9 DAY), '09:00:00'),
       TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 9 DAY), '11:00:00'), 155.00, 120, '售票中'
FROM DUAL;
INSERT IGNORE INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, status)
SELECT 2, 3, TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 9 DAY), '09:00:00'),
       TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 9 DAY), '10:30:00'), 225.00, 80, '售票中'
FROM DUAL;

-- ---------- 3. 预置一个已支付订单，让座位图/我的订单有内容 ----------
-- 挂在第 9 天 08:00（最远）的班次上，答辩当天仍然有效。
SET @far = (SELECT id FROM schedule
            WHERE route_id = 1 AND ship_id = 1 AND price = 150.00
              AND depart_time = TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 9 DAY), '08:00:00'));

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
               AND depart_time = TIMESTAMP(DATE_ADD(@demo_day, INTERVAL 5 DAY), '16:00:00'));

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

-- ---------- 4. 结果自检 ----------
SELECT '未来售票中班次' AS 检查项, COUNT(*) AS 数量
FROM schedule WHERE status = '售票中' AND depart_time > NOW();