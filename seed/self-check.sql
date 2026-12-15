-- Self-check after a reset: structure counts and demo-data counts.
-- Run with --default-character-set=utf8mb4 so the Chinese literals below match.
USE ferry_system;

SELECT 'base tables' AS 检查项, COUNT(*) AS 实际值, 10 AS 期望值
FROM information_schema.tables
WHERE table_schema = 'ferry_system' AND table_type = 'BASE TABLE'
UNION ALL SELECT 'views', COUNT(*), 3 FROM information_schema.views WHERE table_schema = 'ferry_system'
UNION ALL SELECT 'triggers', COUNT(*), 2 FROM information_schema.triggers WHERE trigger_schema = 'ferry_system'
UNION ALL SELECT 'procedures', COUNT(*), 1 FROM information_schema.routines WHERE routine_schema = 'ferry_system' AND routine_type = 'PROCEDURE'
UNION ALL SELECT 'seats = sum(total_seats)', (SELECT COUNT(*) FROM seat), (SELECT SUM(total_seats) FROM schedule)
UNION ALL SELECT 'users', (SELECT COUNT(*) FROM user), 5
UNION ALL SELECT 'routes', (SELECT COUNT(*) FROM route), 3
UNION ALL SELECT 'route fares', (SELECT COUNT(*) FROM route_fare), 3
UNION ALL SELECT 'ships', (SELECT COUNT(*) FROM ship), 3
UNION ALL SELECT 'future schedules', (SELECT COUNT(*) FROM schedule WHERE status = '售票中' AND depart_time > NOW()), NULL
UNION ALL SELECT 'orders', (SELECT COUNT(*) FROM orders), NULL
UNION ALL SELECT 'tickets', (SELECT COUNT(*) FROM ticket), NULL
UNION ALL SELECT 'check_in', (SELECT COUNT(*) FROM check_in), NULL;
