"""Create or clean the M4 browser-acceptance fixture.

Normal mode logs in as admin/seller, creates a temporary passenger, two future
schedules, two paid tickets on the main schedule, one paid ticket on the
cancellation schedule, then cancels the latter. Standard output is one JSON line.
Cleanup mode removes every row created by the fixture in FK-safe order.
"""

import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import date, datetime, time as dt_time, timedelta

try:
    sys.stdout.reconfigure(encoding="utf-8")
except Exception:
    pass

BASE = os.environ.get("FERRY_BASE", "http://localhost:8089").rstrip("/")
DB_PORT = os.environ.get("DB_PORT", "3307")
DB_USERNAME = os.environ.get("DB_USERNAME", "root")
DB_PASSWORD = os.environ.get("DB_PASSWORD", "")
DB_NAME = os.environ.get("FERRY_DB", "ferry_system")
MYSQL_BIN = os.environ.get("FERRY_MYSQL_BIN") or os.environ.get("MYSQL_BIN") or "mysql"

ADMIN_USER = os.environ.get("FERRY_ADMIN_USER", "admin")
ADMIN_PASS = os.environ.get("FERRY_ADMIN_PASS", "admin123")
SELLER_USER = os.environ.get("FERRY_SELLER_USER", "seller1")
SELLER_PASS = os.environ.get("FERRY_SELLER_PASS", "seller123")

STAMP = str(int(time.time() * 1000))[-8:]
PASSWORD = "123456"
ID_WEIGHTS = (7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
ID_CHECK = "10X98765432"
_ID_SEQ = int(time.time() * 1000) % 100000
_PHONE_SEQ = int(time.time()) % 10000

STATE = {
    "orders": set(), "tickets": set(), "schedules": set(),
    "users": set(), "usernames": set(), "ticketPhones": [], "ticketIdCards": [],
}


def fail(message):
    print(f"[m4_fixture] {message}", file=sys.stderr)
    raise RuntimeError(message)


def data_of(body):
    return body.get("data") if isinstance(body, dict) else None


def items_of(body):
    data = data_of(body)
    return data.get("items") if isinstance(data, dict) and isinstance(data.get("items"), list) else []


def next_id_card():
    global _ID_SEQ
    _ID_SEQ = (_ID_SEQ + 1) % 100000
    # 号池容量：每前缀日位 01 至 28 × 序号 000 至 999 = 28,000 个唯一号，序号每间隔 28,000 会回绕复用。
    body = "440100199001%02d%03d" % (_ID_SEQ // 1000 % 28 + 1, _ID_SEQ % 1000)
    return body + ID_CHECK[sum(int(d) * w for d, w in zip(body, ID_WEIGHTS)) % 11]


def next_phone():
    global _PHONE_SEQ
    _PHONE_SEQ = (_PHONE_SEQ + 1) % 10000
    return "138%08d" % _PHONE_SEQ


def quote(value):
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


class Client:
    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def cookie(self, name):
        for cookie in self.jar:
            if cookie.name == name:
                return cookie.value
        return None

    def _request(self, method, path, payload=None):
        data = None
        headers = {}
        if method == "POST":
            data = json.dumps(payload or {}, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json;charset=UTF-8"
            token = self.cookie("XSRF-TOKEN")
            if token:
                headers["X-XSRF-TOKEN"] = token
        request = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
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
        return self._request("GET", path)

    def post(self, path, payload=None):
        return self._request("POST", path, payload)

    def seed_csrf(self):
        return self.get("/api/auth/csrf")


def mysql_command():
    return [
        MYSQL_BIN, "--protocol=TCP", "-h", "127.0.0.1", "-P", str(DB_PORT),
        "-u", DB_USERNAME, "--default-character-set=utf8mb4", "-N", "-B"
    ]


def run_sql(sql):
    import subprocess
    env = dict(os.environ)
    env["MYSQL_PWD"] = DB_PASSWORD
    completed = subprocess.run(
        mysql_command(), input=sql, text=True, encoding="utf-8", errors="replace",
        capture_output=True, env=env
    )
    return completed.returncode, completed.stdout.strip(), completed.stderr.strip()


def sql_query(sql):
    code, out, err = run_sql("USE %s;\n%s\n" % (DB_NAME, sql))
    if code != 0:
        fail(f"mysql query failed ({code}): {err or out}")
    return [line for line in out.splitlines() if line.strip()]


def sql_count(where):
    rows = sql_query("SELECT COUNT(*) FROM %s;" % where)
    return int(rows[0]) if rows else 0


def login(username, password):
    client = Client()
    status, body = client.seed_csrf()
    if status != 200:
        fail(f"CSRF seed failed for {username}: {status} {body}")
    status, body = client.post("/api/auth/login", {"username": username, "password": password})
    if status != 200:
        fail(f"login failed for {username}: {status} {body}")
    return client


def create_schedule(admin, route_id, ship_id, offset, index):
    depart = datetime.combine(date.today() + timedelta(days=offset), dt_time(10, index * 10))
    status, body = admin.post("/api/admin/schedules", {
        "routeId": route_id,
        "shipId": ship_id,
        "departTime": depart.isoformat(timespec="seconds"),
        "price": 118 + index,
    })
    if status != 200:
        fail(f"create schedule failed: {status} {body}")
    schedule_id = int((data_of(body) or {})["id"])
    STATE["schedules"].add(schedule_id)
    status, body = admin.post(f"/api/admin/schedules/{schedule_id}/publish")
    if status != 200:
        fail(f"publish schedule failed: {status} {body}")
    return schedule_id


def free_seats(client, schedule_id, count):
    status, body = client.get(f"/api/schedules/{schedule_id}/seats")
    if status != 200:
        fail(f"seat query failed: {status} {body}")
    seats = [seat for seat in ((data_of(body) or {}).get("seats") or []) if seat.get("state") == "可选"]
    if len(seats) < count:
        fail(f"schedule {schedule_id} has fewer than {count} free seats")
    return seats[:count]


def create_and_pay(client, schedule_id, count, label):
    seats = free_seats(client, schedule_id, count)
    seat_payloads = [
        {
            "seatNo": seat["seatNo"],
            "passengerName": f"{label}{index + 1}",
            "idCard": next_id_card(),
            "phone": next_phone(),
        }
        for index, seat in enumerate(seats)
    ]
    for item in seat_payloads:
        STATE["ticketIdCards"].append(item["idCard"])
        STATE["ticketPhones"].append(item["phone"])
    status, body = client.post("/api/orders", {
        "scheduleId": schedule_id,
        "seats": seat_payloads,
    })
    if status != 200:
        fail(f"create order failed: {status} {body}")
    order_id = int((data_of(body) or {})["id"])
    STATE["orders"].add(order_id)
    status, body = client.post(f"/api/orders/{order_id}/pay")
    if status != 200:
        fail(f"pay order failed: {status} {body}")
    status, body = client.get(f"/api/orders/{order_id}")
    if status != 200:
        fail(f"order detail failed: {status} {body}")
    tickets = (data_of(body) or {}).get("tickets") or []
    for ticket in tickets:
        STATE["tickets"].add(int(ticket["id"]))
    return order_id, tickets


def cleanup_state():
    try:
        order_list = ",".join(str(value) for value in sorted(STATE["orders"])) or "0"
        schedule_list = ",".join(str(value) for value in sorted(STATE["schedules"])) or "0"
        user_list = ",".join(str(value) for value in sorted(STATE["users"])) or "0"
        username_list = ",".join(quote(value) for value in sorted(STATE["usernames"])) or "''"

        if STATE["orders"] or STATE["schedules"]:
            rows = sql_query(
                f"SELECT DISTINCT id FROM ticket WHERE order_id IN ({order_list}) OR schedule_id IN ({schedule_list});"
            )
            STATE["tickets"].update(int(value) for value in rows)
        ticket_list = ",".join(str(value) for value in sorted(STATE["tickets"])) or "0"

        statements = [
            f"DELETE FROM check_in WHERE ticket_id IN ({ticket_list});",
            f"UPDATE seat SET seat_status='可选', order_id=NULL, lock_until=NULL WHERE schedule_id IN ({schedule_list});",
            f"UPDATE ticket SET changed_from_ticket_id=NULL WHERE order_id IN ({order_list}) OR schedule_id IN ({schedule_list});",
            f"DELETE FROM ticket WHERE order_id IN ({order_list}) OR schedule_id IN ({schedule_list});",
            f"DELETE FROM orders WHERE id IN ({order_list});",
            f"DELETE FROM seat WHERE schedule_id IN ({schedule_list});",
            f"DELETE FROM schedule WHERE id IN ({schedule_list});",
            f"DELETE FROM user WHERE id IN ({user_list});",
            f"DELETE FROM user WHERE username IN ({username_list});",
        ]
        code, out, err = run_sql("USE %s;\n%s\n" % (DB_NAME, "\n".join(statements)))
        if code != 0:
            fail(f"cleanup SQL failed ({code}): {err or out}")

        residual = {
            "check_in": sql_count(f"check_in WHERE ticket_id IN ({ticket_list})"),
            "ticket": sql_count(f"ticket WHERE id IN ({ticket_list})"),
            "orders": sql_count(f"orders WHERE id IN ({order_list})"),
            "seat": sql_count(f"seat WHERE schedule_id IN ({schedule_list})"),
            "schedule": sql_count(f"schedule WHERE id IN ({schedule_list})"),
            "user": sql_count(f"user WHERE id IN ({user_list})"),
            "username": sql_count(f"user WHERE username IN ({username_list})"),
        }
        if any(residual.values()):
            fail(f"cleanup residual: {residual}")
        print("[m4_fixture] cleanup residual counts are all zero", file=sys.stderr)
    except Exception as exc:
        print(f"[m4_fixture] cleanup failed: {exc}", file=sys.stderr)
        raise


def build_fixture():
    admin = login(ADMIN_USER, ADMIN_PASS)
    # The browser script needs the seller account; logging in here proves it is usable.
    seller = login(SELLER_USER, SELLER_PASS)
    route_status, route_body = admin.get("/api/admin/routes?page=1&size=50")
    ship_status, ship_body = admin.get("/api/admin/ships?page=1&size=50")
    routes = [item for item in items_of(route_body) if item.get("status") == "正常"]
    ships = [
        item for item in items_of(ship_body)
        if item.get("status") == "正常" and int(item.get("totalSeats") or 0) >= 2
    ]
    if route_status != 200 or not routes:
        fail(f"no active route available: {route_status} {route_body}")
    if ship_status != 200 or not ships:
        fail(f"no active ship with >= 2 seats available: {ship_status} {ship_body}")
    route_id = int(routes[0]["id"])
    ship_id = int(ships[0]["id"])

    schedule_main = create_schedule(admin, route_id, ship_id, 195, 0)
    schedule_cancel = create_schedule(admin, route_id, ship_id, 196, 1)

    username = "m4bp_" + STAMP
    passenger_phone = next_phone()
    passenger_card = next_id_card()
    passenger = Client()
    passenger.seed_csrf()
    status, body = passenger.post("/api/auth/register", {
        "username": username,
        "password": PASSWORD,
        "name": "浏览器验收乘客",
        "phone": passenger_phone,
        "idCard": passenger_card,
    })
    if status != 200:
        fail(f"passenger register failed: {status} {body}")
    STATE["usernames"].add(username)
    user_id = (data_of(body) or {}).get("id")
    if not user_id:
        rows = sql_query("SELECT id FROM user WHERE username=%s;" % quote(username))
        user_id = int(rows[0]) if rows else None
    if not user_id:
        fail("registered passenger id not found")
    STATE["users"].add(int(user_id))
    passenger = login(username, PASSWORD)

    main_order, main_tickets = create_and_pay(passenger, schedule_main, 2, "主班票")
    cancel_order, cancel_tickets = create_and_pay(passenger, schedule_cancel, 1, "取消班票")
    status, body = admin.post(f"/api/admin/schedules/{schedule_cancel}/cancel")
    if status != 200:
        fail(f"cancel schedule failed: {status} {body}")

    status, body = passenger.get(f"/api/orders/{cancel_order}")
    if status != 200:
        fail(f"cancelled order detail failed: {status} {body}")
    cancelled = next(
        (ticket for ticket in ((data_of(body) or {}).get("tickets") or [])
         if ticket.get("refundReason") == "班次取消"),
        None,
    )
    if cancelled is None:
        fail("cancelled schedule ticket did not become refunded with reason 班次取消")

    fixture = {
        "username": username,
        "password": PASSWORD,
        "passengerName": "浏览器验收乘客",
        "userId": int(user_id),
        "passengerPhone": passenger_phone,
        "passengerIdCard": passenger_card,
        "ticketPhones": list(STATE["ticketPhones"]),
        "ticketIdCards": list(STATE["ticketIdCards"]),
        "sellerUsername": SELLER_USER,
        "sellerPassword": SELLER_PASS,
        "routeId": route_id,
        "shipId": ship_id,
        "scheduleId": schedule_main,
        "orderId": main_order,
        "ticketIdA": int(main_tickets[0]["id"]),
        "ticketIdB": int(main_tickets[1]["id"]),
        "cancelledScheduleId": schedule_cancel,
        "cancelledOrderId": cancel_order,
        "cancelledTicketId": int(cancelled["id"]),
        "orderIds": sorted(STATE["orders"]),
        "scheduleIds": sorted(STATE["schedules"]),
        "ticketIds": sorted(STATE["tickets"]),
        "userIds": sorted(STATE["users"]),
    }
    print(json.dumps(fixture, ensure_ascii=False, separators=(",", ":")))


def cleanup_from_file(path):
    with open(path, encoding="utf-8") as handle:
        fixture = json.load(handle)
    STATE["orders"].update(int(value) for value in fixture.get("orderIds", []))
    if fixture.get("orderId"):
        STATE["orders"].add(int(fixture["orderId"]))
    if fixture.get("cancelledOrderId"):
        STATE["orders"].add(int(fixture["cancelledOrderId"]))
    STATE["schedules"].update(int(value) for value in fixture.get("scheduleIds", []))
    for key in ("scheduleId", "cancelledScheduleId"):
        if fixture.get(key):
            STATE["schedules"].add(int(fixture[key]))
    STATE["tickets"].update(int(value) for value in fixture.get("ticketIds", []))
    for key in ("ticketIdA", "ticketIdB", "cancelledTicketId"):
        if fixture.get(key):
            STATE["tickets"].add(int(fixture[key]))
    STATE["users"].update(int(value) for value in fixture.get("userIds", []))
    if fixture.get("userId"):
        STATE["users"].add(int(fixture["userId"]))
    if fixture.get("username"):
        STATE["usernames"].add(fixture["username"])
    cleanup_state()


def main():
    try:
        build_fixture()
    except BaseException:
        try:
            cleanup_state()
        except Exception:
            pass
        raise


if __name__ == "__main__":
    try:
        if len(sys.argv) >= 3 and sys.argv[1] == "--cleanup":
            cleanup_from_file(sys.argv[2])
        else:
            main()
    except BaseException:
        raise SystemExit(1)
