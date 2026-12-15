-- Assertion companion to self-check.sql.
-- self-check.sql only prints actual-vs-expected rows, so the client exit code stays 0
-- even when a count is wrong. This file returns a single number: how many checks
-- disagree with their expected value. 0 means everything matched.
-- Run with -N (no column names) so the first output line is the number.
USE ferry_system;

SELECT COUNT(*) AS mismatched FROM (
    SELECT 'base tables' AS check_item HAVING (
        SELECT COUNT(*) FROM information_schema.tables
        WHERE table_schema = 'ferry_system' AND table_type = 'BASE TABLE') <> 10
    UNION ALL
    SELECT 'views' HAVING (
        SELECT COUNT(*) FROM information_schema.views
        WHERE table_schema = 'ferry_system') <> 3
    UNION ALL
    SELECT 'triggers' HAVING (
        SELECT COUNT(*) FROM information_schema.triggers
        WHERE trigger_schema = 'ferry_system') <> 2
    UNION ALL
    SELECT 'procedures' HAVING (
        SELECT COUNT(*) FROM information_schema.routines
        WHERE routine_schema = 'ferry_system' AND routine_type = 'PROCEDURE') <> 1
    UNION ALL
    SELECT 'seats = sum(total_seats)' HAVING
        (SELECT COUNT(*) FROM seat) <> COALESCE((SELECT SUM(total_seats) FROM schedule), 0)
    UNION ALL
    SELECT 'users' HAVING (SELECT COUNT(*) FROM `user`) <> 5
    UNION ALL
    SELECT 'routes' HAVING (SELECT COUNT(*) FROM route) <> 3
    UNION ALL
    SELECT 'route fares' HAVING (SELECT COUNT(*) FROM route_fare) <> 3
    UNION ALL
    SELECT 'ships' HAVING (SELECT COUNT(*) FROM ship) <> 3
) AS checks;
