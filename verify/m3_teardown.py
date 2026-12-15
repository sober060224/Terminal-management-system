"""验收数据清理：删掉本轮脚本自己创建的订单。

验收脚本每轮都会下单，留着库只会越跑越脏（P2-7）。这里按「座位 → 票 → 订单」
的顺序删，座位只释放仍属于这些订单的那些，避免影响别人已经买走的座位。
需要 mysql 客户端：verify-m3.cmd 会把路径放进 FERRY_MYSQL_BIN。
"""

import os
import shutil
import subprocess
import tempfile


# 常见安装位置：环境变量优先，其次 PATH 与固定路径找。
_CANDIDATE_BINS = [
    "C:\\Program Files\\MySQL\\MySQL Server 8.4\\bin\\mysql.exe",
    "C:\\Program Files\\MySQL\\MySQL Server 8.0\\bin\\mysql.exe",
    "C:\\xampp\\mysql\\bin\\mysql.exe",
]


def db_port():
    """MySQL 端口：DB_PORT > start.cmd 写下的 temporary/ferry-db.port > 3307。

    start.cmd 在 setlocal 里挑 3306/3307，外面的进程看不到 DB_PORT，所以它把结果
    写进 temporary/ferry-db.port（P1-08）。不读这个文件，清理脚本就会连到另一个库。
    """
    port = os.environ.get("DB_PORT")
    if port:
        return port
    port_file = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "temporary", "ferry-db.port")
    try:
        with open(port_file, encoding="utf-8") as handle:
            return handle.read().strip() or "3307"
    except OSError:
        return "3307"


def db_user():
    """与后端配置一致：DB_USERNAME > DB_USER > root（application.yml 的 DB_USERNAME 默认 root）。"""
    return os.environ.get("DB_USERNAME") or os.environ.get("DB_USER") or "root"


def mysql_env():
    """密码走 MYSQL_PWD 而不是 -p：密码为空时裸 -p 会变成交互提示，
    而 stdin 正被我们拿来喂 .sql 文件，mysql 会把 SQL 当成密码读走。

    取值顺序与全仓一致：DB_PASSWORD 无条件驱动 MYSQL_PWD（README.md、demo-seed.cmd、
    verify-db.cmd、verify-m3.cmd、verify-m3-browser.cmd 都这么做），这样直接执行
    `python verify/verify_m3.py` 连接带密码的库时不会认证失败。
    这里不做「调用方已显式设置 MYSQL_PWD 就尊重它」的判断：终端残留的旧 MYSQL_PWD
    遇到空密码实例（--initialize-insecure）会认证失败；显式传空串 MYSQL_PWD="" 时，
    按 key 判断与按值判断的语义又互相矛盾。统一为 DB_PASSWORD 覆盖。
    """
    env = dict(os.environ)
    env["MYSQL_PWD"] = os.environ.get("DB_PASSWORD", "")
    return env


def _mysql_bin():
    path = os.environ.get("FERRY_MYSQL_BIN") or os.environ.get("MYSQL_BIN")
    if path:
        return path
    found = shutil.which("mysql")
    if found:
        return found
    for candidate in _CANDIDATE_BINS:
        if os.path.exists(candidate):
            return candidate
    # 清理是收尾工作，找不到客户端只警告，不该让整个脚本以 SystemExit 收场
    return None


def _run_sql(statements):
    mysql = _mysql_bin()
    if not mysql:
        print("  [WARN] 找不到 mysql 客户端，跳过数据库级清理")
        return 1
    handle, path = tempfile.mkstemp(suffix=".sql")
    with os.fdopen(handle, "w", encoding="utf-8") as f:
        f.write("\n".join(statements) + "\n")
    cmd = [
        mysql, "--protocol=TCP", "-h", "127.0.0.1",
        "-P", db_port(),
        "-u", db_user(),
        "--default-character-set=utf8mb4",
    ]
    try:
        with open(path, "rb") as stdin:
            done = subprocess.run(cmd, stdin=stdin, capture_output=True, env=mysql_env())
    finally:
        try:
            os.unlink(path)
        except OSError:
            pass
    if done.returncode != 0:
        print("  清理失败：" + done.stderr.decode("utf-8", "replace").strip())
        return done.returncode
    return 0


def teardown_users(usernames=()):
    """删除本轮验收脚本创建的临时账号（无订单引用的测试用户）。"""
    names = sorted({u for u in usernames if u})
    if not names:
        return 0
    db = os.environ.get("FERRY_DB", "ferry_system")
    name_list = ",".join("'" + n.replace("'", "''") + "'" for n in names)
    rc = _run_sql([
        f"USE {db};",
        f"DELETE FROM user WHERE username IN ({name_list});",
    ])
    if rc == 0:
        print(f"  已清理本轮创建的 {len(names)} 个临时账号")
    return rc


def teardown_m2(route_ids=(), ship_ids=(), order_ids=()):
    """按外键安全顺序彻底清理 M2 验收创建的临时航线、船舶、班次、座位、订单与票价标准。"""
    rids = sorted({int(i) for i in route_ids if i})
    sids = sorted({int(i) for i in ship_ids if i})
    oids = sorted({int(i) for i in order_ids if i})
    if not rids and not sids and not oids:
        return 0
    db = os.environ.get("FERRY_DB", "ferry_system")
    r_list = ",".join(str(i) for i in rids) if rids else "0"
    s_list = ",".join(str(i) for i in sids) if sids else "0"
    o_list = ",".join(str(i) for i in oids) if oids else "0"
    statements = [
        f"USE {db};",
        "CREATE TEMPORARY TABLE _m2_sched (id BIGINT PRIMARY KEY);",
        f"INSERT IGNORE INTO _m2_sched (id) SELECT id FROM schedule WHERE route_id IN ({r_list}) OR ship_id IN ({s_list});",
        "CREATE TEMPORARY TABLE _m2_ord (id BIGINT PRIMARY KEY);",
        f"INSERT IGNORE INTO _m2_ord (id) SELECT id FROM orders WHERE id IN ({o_list}) OR schedule_id IN (SELECT id FROM _m2_sched);",
        "DELETE FROM check_in WHERE ticket_id IN (SELECT id FROM ticket WHERE order_id IN (SELECT id FROM _m2_ord) OR schedule_id IN (SELECT id FROM _m2_sched));",
        "UPDATE ticket SET changed_from_ticket_id = NULL WHERE order_id IN (SELECT id FROM _m2_ord) OR schedule_id IN (SELECT id FROM _m2_sched);",
        "DELETE FROM ticket WHERE order_id IN (SELECT id FROM _m2_ord) OR schedule_id IN (SELECT id FROM _m2_sched);",
        "UPDATE seat SET seat_status='可选', order_id=NULL, lock_until=NULL WHERE order_id IN (SELECT id FROM _m2_ord);",
        "DELETE FROM seat WHERE schedule_id IN (SELECT id FROM _m2_sched);",
        "DELETE FROM orders WHERE id IN (SELECT id FROM _m2_ord);",
        "DELETE FROM schedule WHERE id IN (SELECT id FROM _m2_sched);",
        f"DELETE FROM route_fare WHERE route_id IN ({r_list});",
        f"DELETE FROM route WHERE id IN ({r_list});",
        f"DELETE FROM ship WHERE id IN ({s_list});",
        "DROP TEMPORARY TABLE _m2_ord;",
        "DROP TEMPORARY TABLE _m2_sched;",
    ]
    rc = _run_sql(statements)
    if rc == 0:
        print(f"  已物理清理本轮 M2 验收数据（航线 {len(rids)} / 船舶 {len(sids)} / 订单 {len(oids)}）")
    return rc


def teardown(order_ids, usernames=()):
    """删除本轮脚本创建的订单与测试账号。

    usernames 是脚本自己注册出来的账号（m3_fixture.py 的「浏览器甲/乙」），
    留着会让 user 表每跑一次涨两个（P2-7）。
    """
    ids = sorted({int(i) for i in order_ids if i})
    names = sorted({u for u in usernames if u})
    if not ids and not names:
        return 0
    listed = ",".join(str(i) for i in ids) if ids else "0"
    db = os.environ.get("FERRY_DB", "ferry_system")
    statements = [
        f"USE {db};",
        f"UPDATE seat SET seat_status='可选', order_id=NULL, lock_until=NULL WHERE order_id IN ({listed});",
        # 改签票自引用原票，先解开引用再删
        f"UPDATE ticket SET changed_from_ticket_id=NULL WHERE order_id IN ({listed});",
        # P3-07d: schedule.sold_seats 是冗余计数，退掉本轮的票后按剩余有效票重算受影响的班次，
        # 否则计数器会随每次验收越跑越偏（demo-seed.sql 也是这么维护它的）。
        # 受影响班次必须在删票之前收集：改签会把票挪到别的班次，ticket.schedule_id 与
        # orders.schedule_id 不同，只按 orders 回算会漏掉改签目标班次，删票后就找不回来了。
        f"CREATE TEMPORARY TABLE teardown_sched (schedule_id BIGINT PRIMARY KEY);",
        f"INSERT IGNORE INTO teardown_sched (schedule_id)"
        f" SELECT schedule_id FROM orders WHERE id IN ({listed})"
        f" UNION SELECT schedule_id FROM ticket WHERE order_id IN ({listed});",
        f"DELETE FROM ticket WHERE order_id IN ({listed});",
        f"UPDATE schedule sch JOIN teardown_sched ts ON ts.schedule_id = sch.id"
        f" SET sch.sold_seats = (SELECT COUNT(*) FROM ticket t WHERE t.schedule_id = sch.id"
        f" AND t.status IN ('已支付', '已检票', '已完成'));",
        f"DROP TEMPORARY TABLE teardown_sched;",
        f"DELETE FROM orders WHERE id IN ({listed});",
    ]
    if names:
        name_list = ",".join("'" + n.replace("'", "''") + "'" for n in names)
        statements.append(f"DELETE FROM user WHERE username IN ({name_list});")
    handle, path = tempfile.mkstemp(suffix=".sql")
    with os.fdopen(handle, "w", encoding="utf-8") as f:
        f.write("\n".join(statements) + "\n")
    mysql = _mysql_bin()
    if not mysql:
        print("  [WARN] 找不到 mysql 客户端，跳过清理（本轮数据留在库里）")
        return 1
    cmd = [
        mysql, "--protocol=TCP", "-h", "127.0.0.1",
        "-P", db_port(),
        "-u", db_user(),
        "--default-character-set=utf8mb4",
    ]
    with open(path, "rb") as stdin:
        done = subprocess.run(cmd, stdin=stdin, capture_output=True, env=mysql_env())
    os.unlink(path)
    if done.returncode != 0:
        print("  清理失败：" + done.stderr.decode("utf-8", "replace").strip())
        return done.returncode
    print(f"  已清理本轮创建的 {len(ids)} 个订单、{len(names)} 个账号")
    return 0
