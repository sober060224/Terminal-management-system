-- M3 验收种子：相对 NOW() 造 6 个测试班次（航线 1，船 1），座位由
-- trg_schedule_generate_seats 自动生成。每次运行追加一批，脚本按
-- 「route 1 + price 100/120 + 最大 id」挑最新一批，旧批次不影响断言。
--   FULL   : +3 天，票价 100 —— 预计全额退 100
--   WITHIN : +90 分钟，票价 100 —— 预计扣 20% 退 80
--   PAST   : -1 小时，票价 99.99 —— 发船班次不出现在列表、下单被拒；id 由自增生成，
--            由 verify-m3.cmd 按 price = 99.99 查出来传给 Python（不再写死 999901）
--   REBOOK : +3 天 1 小时，票价 120 —— 改签目标（同航线，补差价 +20）
--   NEARBY : +30 分钟，票价 130 —— 距发船不足 1 小时，改签窗口边界的靶子
--   MARKER : +3 天，票价 88.88 —— 只用来证明「刚种下的班次能被后端 /api/schedules 看到」，
--            verify_m3.py 开头的同实例校验断言它出现在列表里
--            发船时刻与其它种子错开：uk_ship_depart 是 (ship_id, depart_time) 唯一键，
--            同船同刻只能有一个班次（database.sql:62）。
-- total_seats 刻意写成 32（船 1「粤港01」真实是 120 座，见 database.sql:333）：这是验收
-- 种子的测试偏差，只为让座位生成/断言跑得快，不是真实船的座位数。与后端「建班次时
-- total_seats 取自 ship」的口径不同，属有意为之（P2-01 另议；此处不改真实座位数，避免
-- 每轮生成 6×120=720 个座位拖慢验收并撑大清理量）。
USE ferry_system;

INSERT INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, sold_seats, status)
VALUES
    (1, 1, NOW() + INTERVAL 3 DAY,
            NOW() + INTERVAL 3 DAY + INTERVAL 2 HOUR, 100.00, 32, 0, '售票中'),
    (1, 1, NOW() + INTERVAL 90 MINUTE,
            NOW() + INTERVAL 90 MINUTE + INTERVAL 2 HOUR, 100.00, 32, 0, '售票中'),
    (1, 1, NOW() + INTERVAL 3 DAY + INTERVAL 1 HOUR,
            NOW() + INTERVAL 3 DAY + INTERVAL 3 HOUR, 120.00, 32, 0, '售票中'),
    (1, 1, NOW() + INTERVAL 30 MINUTE,
            NOW() + INTERVAL 2 HOUR + INTERVAL 30 MINUTE, 130.00, 32, 0, '售票中'),
    (1, 1, NOW() + INTERVAL 3 DAY + INTERVAL 2 HOUR,
            NOW() + INTERVAL 3 DAY + INTERVAL 4 HOUR, 88.88, 32, 0, '售票中');

-- 已发船班次：/api/schedules 会过滤掉它，脚本拿不到 id，所以用 price = 99.99 当标记，
-- id 走自增，不再占用固定主键（避免和真实数据撞号、避免把 AUTO_INCREMENT 顶高）。
INSERT INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, sold_seats, status)
VALUES (1, 1, NOW() - INTERVAL 1 HOUR, NOW() + INTERVAL 1 HOUR, 99.99, 32, 0, '售票中');
