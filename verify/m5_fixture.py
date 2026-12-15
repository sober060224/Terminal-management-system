"""Create or clean the isolated M5 report-acceptance fixture.

Normal mode prints one UTF-8 JSON line describing every created row. Command-line
cleanup mode removes the fixture in FK-safe order and verifies baseline counts.
"""

import http.cookiejar
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone

try:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
except Exception:
    pass

BASE = os.environ.get("FERRY_BASE", "http://localhost:8089").rstrip("/")
DB_PORT = os.environ.get("DB_PORT", "3307")
DB_USERNAME = os.environ.get("DB_USERNAME", "root")
DB_PASSWORD = os.environ.get("DB_PASSWORD", "")
DB_NAME = os.environ.get("FERRY_DB", "ferry_system")
MYSQL_BIN = os.environ.get("FERRY_MYSQL_BIN") or os.environ.get("MYSQL_BIN") or "mysql"

STAMP = str(int(time.time() * 1000))[-6:]
PASSWORD = "123456"
ID_WEIGHTS = (7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
ID_CHECK = "10X98765432"
_ID_SEQ = int(time.time() * 1000) % 90000
_PHONE_SEQ = int(time.time() * 1000) % 100000000
TODAY = datetime.now(timezone(timedelta(hours=8))).date()
DATE_FROM = TODAY - timedelta(days=10)
DATE_TO = TODAY - timedelta(days=1)

STATE = {
    "userIds": set(),
    "usernames": set(),
    "routeIds": set(),
    "shipIds": set(),
    "scheduleIds": set(),
    "orderIds": set(),
    "ticketIds": set(),
    "sensitivePhones": [],
    "sensitiveIdCards": [],
    "sensitiveHashes": [],
    "baselineCounts": None,
}


def fail(message):
    print(f"[m5_fixture] {message}", file=sys.stderr)
    raise RuntimeError(message)


def data_of(body):
    return body.get("data") if isinstance(body, dict) else None


def next_id_card():
    global _ID_SEQ
    _ID_SEQ = (_ID_SEQ + 1) % 100000
    # 号池容量：每前缀日位 01 至 28 × 序号 000 至 999 = 28,000 个唯一号，序号每间隔 28,000 会回绕复用。
    body = "440106199001%02d%03d" % (_ID_SEQ // 1000 % 28 + 1, _ID_SEQ % 1000)
    return body + ID_CHECK[sum(int(d) * w for d, w in zip(body, ID_WEIGHTS)) % 11]


def next_phone():
    global _PHONE_SEQ
    _PHONE_SEQ = (_PHONE_SEQ + 1) % 100000000
    return "139%08d" % _PHONE_SEQ


def sql_quote(value):
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


def sql_dt(value):
    return value.strftime("%Y-%m-%d %H:%M:%S")


class Client:
    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def cookie(self, name):
        for cookie in self.jar:
            if cookie.name == name:
                return cookie.value
        return None

    def request(self, method, path, payload=None):
        body = None
        headers = {}
        if method == "POST":
            body = json.dumps(payload or {}, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json;charset=UTF-8"
            token = self.cookie("XSRF-TOKEN")
            if token:
                headers["X-XSRF-TOKEN"] = token
        request = urllib.request.Request(BASE + path, data=body, headers=headers, method=method)
        try:
            response = self.opener.open(request)
            raw = response.read().decode("utf-8", "replace")
            status = response.status
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", "replace")
            status = exc.code
        try:
            return status, json.loads(raw)
        except Exception:
            return status, raw

    def get(self, path):
        return self.request("GET", path)

    def post(self, path, payload=None):
        return self.request("POST", path, payload)


def mysql_command():
    return [
        MYSQL_BIN,
        "--protocol=TCP",
        "-h",
        "127.0.0.1",
        "-P",
        str(DB_PORT),
        "-u",
        DB_USERNAME,
        "--default-character-set=utf8mb4",
        "-N",
        "-B",
    ]


def run_sql(sql):
    env = dict(os.environ)
    env["MYSQL_PWD"] = DB_PASSWORD
    completed = subprocess.run(
        mysql_command(),
        input=f"USE {DB_NAME};\n{sql}\n",
        text=True,
        encoding="utf-8",
        errors="replace",
        capture_output=True,
        env=env,
    )
    return completed.returncode, completed.stdout.strip(), completed.stderr.strip()


SQL_END_SENTINEL = "__M5_SQL_END__"
SQL_MAX_ATTEMPTS = 5


def exec_sql(sql):
    code, out, err = run_sql(sql)
    if code != 0:
        fail(f"mysql write failed ({code}): {err or out}")


def sql_rows(sql):
    body = sql.rstrip()
    if not body.endswith(";"):
        body = body + ";"
    guarded_sql = f"{body}\nSELECT '{SQL_END_SENTINEL}';"
    last_err = ""
    for attempt in range(1, SQL_MAX_ATTEMPTS + 1):
        code, out, err = run_sql(guarded_sql)
        if code != 0:
            fail(f"mysql query failed ({code}): {err or out}")
        lines = [line for line in out.splitlines() if line.strip()]
        if lines and lines[-1] == SQL_END_SENTINEL:
            return [tuple(line.split("\t")) for line in lines[:-1]]
        last_err = err
        if attempt < SQL_MAX_ATTEMPTS:
            time.sleep(0.05 * attempt)
    fail(f"mysql query stdout missing end sentinel after {SQL_MAX_ATTEMPTS} attempts (err={last_err!r}): {sql}")


def sql_scalar(sql):
    for attempt in range(1, SQL_MAX_ATTEMPTS + 1):
        rows = sql_rows(sql)
        if rows and rows[0]:
            return rows[0][0]
        if attempt < SQL_MAX_ATTEMPTS:
            time.sleep(0.05 * attempt)
    fail(f"query returned no scalar after {SQL_MAX_ATTEMPTS} attempts: {sql}")


def table_counts():
    names = ("user", "route", "ship", "schedule", "orders", "ticket", "check_in")
    counts = {}
    for name in names:
        counts[name] = int(sql_scalar(f"SELECT COUNT(*) FROM {name};"))
    return counts


def login(username, password):
    client = Client()
    status, body = client.get("/api/auth/csrf")
    if status != 200:
        fail(f"CSRF seed failed for {username}: {status} {body}")
    status, body = client.post("/api/auth/login", {"username": username, "password": password})
    if status != 200:
        fail(f"login failed for {username}: {status} {body}")
    return client


def register_passenger(username):
    phone = next_phone()
    id_card = next_id_card()
    STATE["sensitivePhones"].append(phone)
    STATE["sensitiveIdCards"].append(id_card)
    STATE["usernames"].add(username)
    client = Client()
    status, body = client.get("/api/auth/csrf")
    if status != 200:
        fail(f"CSRF seed failed for registration: {status} {body}")
    status, body = client.post(
        "/api/auth/register",
        {
            "username": username,
            "password": PASSWORD,
            "name": "M5乘客" + STAMP,
            "phone": phone,
            "idCard": id_card,
        },
    )
    if status != 200:
        fail(f"passenger register failed: {status} {body}")
    rows = sql_rows(f"SELECT id, password FROM user WHERE username={sql_quote(username)};")
    if len(rows) != 1:
        fail(f"registered passenger not found exactly once: {username}")
    user_id = int(rows[0][0])
    password_hash = rows[0][1]
    if not password_hash.startswith("$2"):
        fail("registered passenger password is not a BCrypt hash")
    STATE["userIds"].add(user_id)
    STATE["sensitiveHashes"].append(password_hash)
    return user_id, password_hash, phone, id_card


def insert_user(username, password_hash, role, status, name):
    phone = next_phone()
    id_card = next_id_card()
    STATE["sensitivePhones"].append(phone)
    STATE["sensitiveIdCards"].append(id_card)
    STATE["usernames"].add(username)
    exec_sql(
        f"INSERT INTO user (username, password, role, name, phone, id_card, status, auth_version) "
        f"VALUES ({sql_quote(username)}, {sql_quote(password_hash)}, {sql_quote(role)}, "
        f"{sql_quote(name)}, {sql_quote(phone)}, {sql_quote(id_card)}, {sql_quote(status)}, 0);"
    )
    user_id = int(sql_scalar(f"SELECT id FROM user WHERE username={sql_quote(username)};"))
    STATE["userIds"].add(user_id)
    return user_id, phone, id_card


def insert_route(name, start_port, end_port, duration):
    exec_sql(
        f"INSERT INTO route (route_name, start_port, end_port, duration_min, description, status, deleted) "
        f"VALUES ({sql_quote(name)}, {sql_quote(start_port)}, {sql_quote(end_port)}, {duration}, NULL, '正常', 0);"
    )
    route_id = int(sql_scalar(f"SELECT id FROM route WHERE route_name={sql_quote(name)} AND deleted=0;"))
    STATE["routeIds"].add(route_id)
    return route_id


def insert_ship(name, total_seats, ship_type):
    exec_sql(
        f"INSERT INTO ship (ship_name, home_port, total_seats, ship_type, description, status, deleted) "
        f"VALUES ({sql_quote(name)}, '广州港', {total_seats}, {sql_quote(ship_type)}, NULL, '正常', 0);"
    )
    ship_id = int(sql_scalar(f"SELECT id FROM ship WHERE ship_name={sql_quote(name)} AND deleted=0;"))
    STATE["shipIds"].add(ship_id)
    return ship_id


def insert_schedule(route_id, ship_id, depart, arrive, price, status):
    exec_sql(
        f"INSERT INTO schedule (route_id, ship_id, depart_time, arrive_time, price, total_seats, sold_seats, status, deleted) "
        f"VALUES ({route_id}, {ship_id}, {sql_quote(sql_dt(depart))}, {sql_quote(sql_dt(arrive))}, "
        f"{price:.2f}, 4, 0, {sql_quote(status)}, 0);"
    )
    schedule_id = int(
        sql_scalar(
            f"SELECT id FROM schedule WHERE ship_id={ship_id} AND depart_time={sql_quote(sql_dt(depart))} AND deleted=0;"
        )
    )
    STATE["scheduleIds"].add(schedule_id)
    return schedule_id


def insert_order(schedule_id, passenger_id, seller_id, amount, status, create_time, pay_time, expire_at):
    seller = "NULL" if seller_id is None else str(seller_id)
    pay = "NULL" if pay_time is None else sql_quote(sql_dt(pay_time))
    expire = "NULL" if expire_at is None else sql_quote(sql_dt(expire_at))
    exec_sql(
        f"INSERT INTO orders (schedule_id, passenger_id, seller_id, total_amount, status, create_time, pay_time, expire_at) "
        f"VALUES ({schedule_id}, {passenger_id}, {seller}, {amount:.2f}, {sql_quote(status)}, "
        f"{sql_quote(sql_dt(create_time))}, {pay}, {expire});"
    )
    raw_order_id = sql_scalar(
        f"SELECT MAX(id) FROM orders WHERE schedule_id={schedule_id} AND passenger_id={passenger_id} "
        f"AND status={sql_quote(status)} AND create_time={sql_quote(sql_dt(create_time))};"
    )
    if raw_order_id == "\\N":
        fail(f"inserted order not found for schedule={schedule_id} passenger={passenger_id}")
    order_id = int(raw_order_id)
    STATE["orderIds"].add(order_id)
    return order_id


def new_ticket_identity(index):
    id_card = next_id_card()
    phone = next_phone()
    STATE["sensitiveIdCards"].append(id_card)
    STATE["sensitivePhones"].append(phone)
    return f"M5乘客{STAMP}-{index:02d}", id_card, phone


def set_seat_state(seat_id, order_id, ticket_status):
    if ticket_status in ("已支付", "已检票", "已完成"):
        exec_sql(
            f"UPDATE seat SET seat_status='已售', order_id={order_id}, lock_until=NULL WHERE id={seat_id};"
        )
    elif ticket_status == "待支付":
        exec_sql(
            f"UPDATE seat SET seat_status='锁定', order_id={order_id}, lock_until=(SELECT expire_at FROM orders WHERE id={order_id}) WHERE id={seat_id};"
        )
    else:
        exec_sql(
            f"UPDATE seat SET seat_status='可选', order_id=NULL, lock_until=NULL WHERE id={seat_id};"
        )


def insert_ticket(
    order_id,
    schedule_id,
    seat_id,
    identity,
    price,
    status,
    refund_amount=None,
    refund_reason=None,
    refund_time=None,
    changed_from_ticket_id=None,
    changed_at=None,
):
    passenger_name, id_card, phone = identity
    refund_amount_sql = "NULL" if refund_amount is None else f"{refund_amount:.2f}"
    reason_sql = "NULL" if refund_reason is None else sql_quote(refund_reason)
    refund_time_sql = "NULL" if refund_time is None else sql_quote(sql_dt(refund_time))
    changed_from_sql = "NULL" if changed_from_ticket_id is None else str(changed_from_ticket_id)
    changed_at_sql = "NULL" if changed_at is None else sql_quote(sql_dt(changed_at))
    exec_sql(
        f"INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status, "
        f"refund_amount, refund_reason, refund_time, changed_from_ticket_id, changed_at) "
        f"VALUES ({order_id}, {schedule_id}, {seat_id}, {sql_quote(passenger_name)}, {sql_quote(id_card)}, "
        f"{sql_quote(phone)}, {price:.2f}, {sql_quote(status)}, {refund_amount_sql}, {reason_sql}, "
        f"{refund_time_sql}, {changed_from_sql}, {changed_at_sql});"
    )
    raw_ticket_id = sql_scalar(
        f"SELECT MAX(id) FROM ticket WHERE order_id={order_id} AND schedule_id={schedule_id} "
        f"AND seat_id={seat_id} AND id_card={sql_quote(id_card)};"
    )
    if raw_ticket_id == "\\N":
        fail(f"inserted ticket not found for order={order_id} seat={seat_id}")
    ticket_id = int(raw_ticket_id)
    STATE["ticketIds"].add(ticket_id)
    set_seat_state(seat_id, order_id, status)
    return ticket_id


def seat_map(schedule_ids):
    id_list = ",".join(str(value) for value in sorted(schedule_ids))
    rows = sql_rows(f"SELECT schedule_id, seat_no, id FROM seat WHERE schedule_id IN ({id_list});")
    mapping = {}
    for schedule_id, seat_no, seat_id in rows:
        mapping[(int(schedule_id), seat_no)] = int(seat_id)
    for schedule_id in schedule_ids:
        seats = {seat_no for (sid, seat_no) in mapping if sid == schedule_id}
        if seats != {"A1", "A2", "A3", "A4"}:
            fail(f"schedule {schedule_id} did not generate A1-A4: {sorted(seats)}")
    return mapping


def build_fixture():
    STATE["baselineCounts"] = table_counts()
    try:
        passenger_username = f"m5p1_{STAMP}"
        seller_username = f"m5s1_{STAMP}"
        zero_seller_username = f"m5s2_{STAMP}"
        disabled_seller_username = f"m5s3_{STAMP}"
        converted_seller_username = f"m5s4_{STAMP}"
        admin_username = f"m5adm_{STAMP}"

        passenger_id, password_hash, passenger_phone, passenger_card = register_passenger(passenger_username)
        seller_id, seller_phone, seller_card = insert_user(
            seller_username, password_hash, "SELLER", "ACTIVE", f"报表甲{STAMP}"
        )
        zero_seller_id, zero_phone, zero_card = insert_user(
            zero_seller_username, password_hash, "SELLER", "ACTIVE", f"报表乙零{STAMP}"
        )
        disabled_seller_id, disabled_phone, disabled_card = insert_user(
            disabled_seller_username, password_hash, "SELLER", "DISABLED", f"报表丙停{STAMP}"
        )
        converted_seller_id, converted_phone, converted_card = insert_user(
            converted_seller_username, password_hash, "PASSENGER", "ACTIVE", f"报表丁转{STAMP}"
        )
        admin_id, admin_phone, admin_card = insert_user(
            admin_username, password_hash, "ADMIN", "ACTIVE", f"报表管理{STAMP}"
        )

        low_route_name = f"M5高速线-{STAMP}"
        high_route_name = f"M5豪华线-{STAMP}"
        fast_ship_name = f"M5快船-{STAMP}"
        luxury_ship_name = f"M5豪船-{STAMP}"
        fast_ship_type = "高速船"
        luxury_ship_type = "豪华船"
        low_route_id = insert_route(low_route_name, "广州港", "香港港", 120)
        high_route_id = insert_route(high_route_name, "深圳港", "澳门港", 90)
        fast_ship_id = insert_ship(fast_ship_name, 4, fast_ship_type)
        luxury_ship_id = insert_ship(luxury_ship_name, 4, luxury_ship_type)

        def at(days_ago, hour, minute):
            day = TODAY - timedelta(days=days_ago)
            return datetime(day.year, day.month, day.day, hour, minute, 0)

        def schedule(route_id, ship_id, depart, minutes, price, status):
            return insert_schedule(route_id, ship_id, depart, depart + timedelta(minutes=minutes), price, status)

        morning = schedule(low_route_id, fast_ship_id, at(8, 8, 30), 120, 100.00, "已完成")
        afternoon = schedule(low_route_id, fast_ship_id, at(5, 14, 15), 120, 120.00, "已发船")
        evening = schedule(high_route_id, luxury_ship_id, at(3, 19, 45), 90, 200.00, "售票中")
        cancelled = schedule(high_route_id, luxury_ship_id, at(4, 9, 0), 90, 150.00, "已取消")
        draft = schedule(high_route_id, luxury_ship_id, at(2, 15, 0), 90, 150.00, "待发布")
        deleted = schedule(low_route_id, fast_ship_id, at(7, 20, 0), 120, 150.00, "售票中")
        exec_sql(f"UPDATE schedule SET deleted=id WHERE id={deleted};")

        seats = seat_map({morning, afternoon, evening, cancelled, draft, deleted})

        o1 = insert_order(
            morning,
            passenger_id,
            seller_id,
            180.00,
            "已检票",
            at(12, 10, 0),
            at(8, 7, 30),
            None,
        )
        t1 = insert_ticket(o1, morning, seats[(morning, "A1")], new_ticket_identity(1), 100.00, "已检票")
        insert_ticket(
            o1,
            morning,
            seats[(morning, "A2")],
            new_ticket_identity(2),
            100.00,
            "已退票",
            100.00,
            "行程变更",
            at(7, 9, 0),
        )
        insert_ticket(
            o1,
            morning,
            seats[(morning, "A3")],
            new_ticket_identity(3),
            100.00,
            "已退票",
            80.00,
            None,
            at(6, 11, 0),
        )
        insert_ticket(
            o1,
            morning,
            seats[(morning, "A4")],
            new_ticket_identity(4),
            100.00,
            "已退票",
            40.00,
            " =公式注入测试",
            at(6, 12, 0),
        )

        o2 = insert_order(
            afternoon,
            passenger_id,
            seller_id,
            320.00,
            "已支付",
            at(5, 9, 0),
            at(5, 9, 5),
            None,
        )
        insert_ticket(o2, afternoon, seats[(afternoon, "A1")], new_ticket_identity(5), 120.00, "已支付")
        old_rebook = insert_ticket(
            o2,
            afternoon,
            seats[(afternoon, "A2")],
            new_ticket_identity(6),
            120.00,
            "已退票",
            0.00,
            "改签",
            at(5, 10, 0),
        )
        insert_ticket(
            o2,
            evening,
            seats[(evening, "A1")],
            new_ticket_identity(7),
            200.00,
            "已支付",
            changed_from_ticket_id=old_rebook,
            changed_at=at(5, 10, 0),
        )

        o3 = insert_order(
            afternoon,
            passenger_id,
            disabled_seller_id,
            120.00,
            "已完成",
            at(5, 11, 0),
            at(5, 11, 5),
            None,
        )
        insert_ticket(o3, afternoon, seats[(afternoon, "A3")], new_ticket_identity(8), 120.00, "已完成")

        o4 = insert_order(
            evening,
            passenger_id,
            converted_seller_id,
            200.00,
            "已支付",
            at(3, 14, 0),
            at(3, 14, 10),
            None,
        )
        insert_ticket(o4, evening, seats[(evening, "A2")], new_ticket_identity(9), 200.00, "已支付")

        o5 = insert_order(
            evening,
            passenger_id,
            admin_id,
            200.00,
            "已支付",
            at(2, 16, 0),
            at(2, 16, 5),
            None,
        )
        insert_ticket(o5, evening, seats[(evening, "A3")], new_ticket_identity(10), 200.00, "已支付")

        o6 = insert_order(
            afternoon,
            passenger_id,
            seller_id,
            120.00,
            "待支付",
            at(4, 10, 0),
            None,
            at(4, 10, 15),
        )
        insert_ticket(o6, afternoon, seats[(afternoon, "A4")], new_ticket_identity(11), 120.00, "待支付")

        o7 = insert_order(
            cancelled,
            passenger_id,
            seller_id,
            150.00,
            "已取消",
            at(4, 8, 0),
            None,
            None,
        )
        insert_ticket(o7, cancelled, seats[(cancelled, "A1")], new_ticket_identity(12), 150.00, "已取消")

        o8 = insert_order(
            evening,
            passenger_id,
            None,
            200.00,
            "已支付",
            at(2, 17, 0),
            at(2, 17, 5),
            None,
        )
        insert_ticket(o8, evening, seats[(evening, "A4")], new_ticket_identity(13), 200.00, "已支付")

        fixture = {
            "fixtureVersion": "m5c-1",
            "stamp": STAMP,
            "dateFrom": DATE_FROM.isoformat(),
            "dateTo": DATE_TO.isoformat(),
            "password": PASSWORD,
            "passengerUsername": passenger_username,
            "passengerUserId": passenger_id,
            "passengerName": f"M5乘客{STAMP}",
            "passengerPhone": passenger_phone,
            "passengerIdCard": passenger_card,
            "sellerUsername": seller_username,
            "sellerUserId": seller_id,
            "sellerName": f"报表甲{STAMP}",
            "zeroSellerUsername": zero_seller_username,
            "zeroSellerUserId": zero_seller_id,
            "zeroSellerName": f"报表乙零{STAMP}",
            "disabledSellerUsername": disabled_seller_username,
            "disabledSellerUserId": disabled_seller_id,
            "disabledSellerName": f"报表丙停{STAMP}",
            "convertedSellerUsername": converted_seller_username,
            "convertedSellerUserId": converted_seller_id,
            "convertedSellerName": f"报表丁转{STAMP}",
            "adminUsername": admin_username,
            "adminUserId": admin_id,
            "adminName": f"报表管理{STAMP}",
            "adminPassword": PASSWORD,
            "sellerPassword": PASSWORD,
            "passengerPassword": PASSWORD,
            "lowRouteName": low_route_name,
            "highRouteName": high_route_name,
            "fastShipName": fast_ship_name,
            "luxuryShipName": luxury_ship_name,
            "fastShipType": fast_ship_type,
            "luxuryShipType": luxury_ship_type,
            "scheduleIdByKey": {
                "morning": morning,
                "afternoon": afternoon,
                "evening": evening,
                "cancelled": cancelled,
                "draft": draft,
                "deleted": deleted,
            },
            "orderIdByKey": {
                "O1": o1,
                "O2": o2,
                "O3": o3,
                "O4": o4,
                "O5": o5,
                "O6": o6,
                "O7": o7,
                "O8": o8,
            },
            "orderIds": sorted(STATE["orderIds"]),
            "ticketIds": sorted(STATE["ticketIds"]),
            "scheduleIds": sorted(STATE["scheduleIds"]),
            "userIds": sorted(STATE["userIds"]),
            "usernames": sorted(STATE["usernames"]),
            "routeIds": sorted(STATE["routeIds"]),
            "shipIds": sorted(STATE["shipIds"]),
            "sensitivePhones": sorted(set(STATE["sensitivePhones"])),
            "sensitiveIdCards": sorted(set(STATE["sensitiveIdCards"])),
            "sensitiveHashes": list(STATE["sensitiveHashes"]),
            "baselineCounts": STATE["baselineCounts"],
        }
        return fixture
    except BaseException:
        try:
            cleanup_state()
        except Exception as cleanup_error:
            print(f"[m5_fixture] emergency cleanup failed: {cleanup_error}", file=sys.stderr)
        raise


def _id_list(values):
    return ",".join(str(value) for value in sorted(values)) or "0"


def _string_list(values):
    return ",".join(sql_quote(value) for value in sorted(values)) or "''"


def cleanup_state():
    order_list = _id_list(STATE["orderIds"])
    schedule_list = _id_list(STATE["scheduleIds"])
    user_list = _id_list(STATE["userIds"])
    username_list = _string_list(STATE["usernames"])
    ticket_ids = set(STATE["ticketIds"])
    if STATE["orderIds"] or STATE["scheduleIds"]:
        rows = sql_rows(
            f"SELECT DISTINCT id FROM ticket WHERE order_id IN ({order_list}) OR schedule_id IN ({schedule_list});"
        )
        ticket_ids.update(int(row[0]) for row in rows)
    ticket_list = _id_list(ticket_ids)

    statements = [
        f"DELETE FROM check_in WHERE ticket_id IN ({ticket_list});",
        f"UPDATE seat SET seat_status='可选', order_id=NULL, lock_until=NULL WHERE schedule_id IN ({schedule_list});",
        f"UPDATE ticket SET changed_from_ticket_id=NULL "
        f"WHERE id IN ({ticket_list}) OR order_id IN ({order_list}) OR schedule_id IN ({schedule_list});",
        f"DELETE FROM ticket WHERE id IN ({ticket_list}) OR order_id IN ({order_list}) OR schedule_id IN ({schedule_list});",
        f"DELETE FROM orders WHERE id IN ({order_list});",
        f"DELETE FROM seat WHERE schedule_id IN ({schedule_list});",
        f"DELETE FROM schedule WHERE id IN ({schedule_list});",
        f"DELETE FROM ship WHERE id IN ({_id_list(STATE['shipIds'])});",
        f"DELETE FROM route WHERE id IN ({_id_list(STATE['routeIds'])});",
        f"DELETE FROM user WHERE id IN ({user_list}) OR username IN ({username_list});",
    ]
    code, out, err = run_sql("\n".join(statements))
    if code != 0:
        fail(f"cleanup SQL failed ({code}): {err or out}")

    residuals = {
        "check_in": int(sql_scalar(f"SELECT COUNT(*) FROM check_in WHERE ticket_id IN ({ticket_list});")),
        "seat": int(sql_scalar(f"SELECT COUNT(*) FROM seat WHERE schedule_id IN ({schedule_list});")),
        "ticket": int(
            sql_scalar(
                f"SELECT COUNT(*) FROM ticket WHERE id IN ({ticket_list}) OR order_id IN ({order_list}) OR schedule_id IN ({schedule_list});"
            )
        ),
        "orders": int(sql_scalar(f"SELECT COUNT(*) FROM orders WHERE id IN ({order_list});")),
        "schedule": int(sql_scalar(f"SELECT COUNT(*) FROM schedule WHERE id IN ({schedule_list});")),
        "ship": int(sql_scalar(f"SELECT COUNT(*) FROM ship WHERE id IN ({_id_list(STATE['shipIds'])});")),
        "route": int(sql_scalar(f"SELECT COUNT(*) FROM route WHERE id IN ({_id_list(STATE['routeIds'])});")),
        "user-id": int(sql_scalar(f"SELECT COUNT(*) FROM user WHERE id IN ({user_list});")),
        "user-name": int(sql_scalar(f"SELECT COUNT(*) FROM user WHERE username IN ({username_list});")),
    }
    if any(residuals.values()):
        fail(f"cleanup residual: {residuals}")

    if STATE["baselineCounts"] is not None:
        after = table_counts()
        if after != STATE["baselineCounts"]:
            fail(f"cleanup baseline mismatch: before={STATE['baselineCounts']} after={after}")
    print("[m5_fixture] cleanup residual counts are all zero", file=sys.stderr)


def cleanup_fixture(fixture):
    for key in ("orderIds", "ticketIds", "scheduleIds", "userIds", "routeIds", "shipIds"):
        STATE[key].update(int(value) for value in fixture.get(key, []))
    STATE["usernames"].update(fixture.get("usernames", []))
    for value in (fixture.get("scheduleIdByKey") or {}).values():
        STATE["scheduleIds"].add(int(value))
    for value in (fixture.get("orderIdByKey") or {}).values():
        STATE["orderIds"].add(int(value))
    if fixture.get("baselineCounts") is not None:
        STATE["baselineCounts"] = fixture["baselineCounts"]
    cleanup_state()


def cleanup_from_file(path):
    with open(path, encoding="utf-8") as handle:
        fixture = json.load(handle)
    cleanup_fixture(fixture)


def main():
    try:
        if len(sys.argv) >= 3 and sys.argv[1] == "--cleanup":
            cleanup_from_file(sys.argv[2])
            return
        fixture = build_fixture()
        print(json.dumps(fixture, ensure_ascii=False, separators=(",", ":")))
    except BaseException as exc:
        print(f"[m5_fixture] failed: {exc}", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
