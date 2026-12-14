"""M4 backend acceptance: check-in API, trigger, concurrency and privacy.

Requires the backend from PR #38 and MySQL 8. The script creates its own route
schedule/ticket/user data and always removes it in ``finally``. It never prints
passwords or database credentials.
"""

import concurrent.futures
import http.cookiejar
import json
import os
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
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
TEMP_PASSWORD = "123456"
ID_WEIGHTS = (7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
ID_CHECK = "10X98765432"
_ID_SEQ = int(time.time() * 1000) % 100000
_PHONE_SEQ = int(time.time()) % 10000

CREATED_ORDERS = set()
CREATED_TICKETS = set()
CREATED_SCHEDULES = set()
CREATED_USER_IDS = set()
CREATED_USERNAMES = set()
CHECKIN_RESPONSES = []
RESPONSE_LOCK = threading.Lock()
failures = []


def check(label, actual, expected):
    ok = actual == expected
    print(("  PASS " if ok else "  FAIL ") + label + f"  (got {actual!r}, want {expected!r})")
    if not ok:
        failures.append(label)
    return ok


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


def data_of(body):
    return body.get("data") if isinstance(body, dict) else None


def items_of(body):
    data = data_of(body)
    if isinstance(data, dict) and isinstance(data.get("items"), list):
        return data["items"]
    if isinstance(data, dict) and isinstance(data.get("records"), list):
        return data["records"]
    return []


def first_item(body):
    items = items_of(body)
    return items[0] if items else {}


def submit_field(body, name):
    data = data_of(body) or {}
    if name in data:
        return data.get(name)
    items = data.get("items") if isinstance(data, dict) else None
    if not isinstance(items, list):
        items = data.get("records") if isinstance(data, dict) else None
    item = items[0] if isinstance(items, list) and items else {}
    return item.get(name) if isinstance(item, dict) else None


def record_ticket_id(record):
    if not isinstance(record, dict):
        return None
    direct = record.get("ticketId")
    if direct is not None:
        return int(direct)
    nested = record.get("ticket")
    if isinstance(nested, dict) and nested.get("id") is not None:
        return int(nested["id"])
    return None


def url_with_query(path, **params):
    query = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    return path + ("?" + query if query else "")


class Client:
    """Cookie-aware browser substitute with an optional CSRF header."""

    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def cookie(self, name):
        for cookie in self.jar:
            if cookie.name == name:
                return cookie.value
        return None

    def seed_csrf(self):
        return self.get_json("/api/auth/csrf")

    def _request(self, method, path, payload=None, send_csrf=True):
        data = None
        headers = {}
        if method in ("POST", "PATCH"):
            data = json.dumps(payload or {}, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json;charset=UTF-8"
            if send_csrf:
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
            body = json.loads(raw)
        except Exception:
            body = raw
        if path.startswith("/api/seller/check-ins"):
            with RESPONSE_LOCK:
                CHECKIN_RESPONSES.append({"path": path, "status": status, "body": body})
        return status, body

    def get_json(self, path):
        return self._request("GET", path)

    def post(self, path, payload=None, send_csrf=True):
        return self._request("POST", path, payload, send_csrf=send_csrf)

    def patch(self, path, payload=None, send_csrf=True):
        return self._request("PATCH", path, payload, send_csrf=send_csrf)


def login(username, password):
    client = Client()
    status, body = client.seed_csrf()
    if status != 200:
        raise RuntimeError(f"CSRF seed failed for {username}: {status} {body}")
    status, body = client.post("/api/auth/login", {"username": username, "password": password})
    if status != 200:
        raise RuntimeError(f"login failed for {username}: {status} {body}")
    return client


def mysql_command():
    return [
        MYSQL_BIN, "--protocol=TCP", "-h", "127.0.0.1", "-P", str(DB_PORT),
        "-u", DB_USERNAME, "--default-character-set=utf8mb4", "-N", "-B"
    ]


def run_sql(sql):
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
        raise RuntimeError(f"mysql query failed ({code}): {err or out}")
    return [line for line in out.splitlines() if line.strip()]


def sql_scalar(sql, default=0):
    rows = sql_query(sql)
    if not rows:
        return default
    return rows[0].split("\t")[0]


def sql_count(where):
    return int(sql_scalar("SELECT COUNT(*) FROM %s;" % where))


def resolve_user_id(username):
    rows = sql_query("SELECT id FROM user WHERE username=%s;" % sql_quote(username))
    return int(rows[0]) if rows else None


def sql_quote(value):
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


def remember_order(client, order_id):
    CREATED_ORDERS.add(int(order_id))
    status, body = client.get_json(f"/api/orders/{order_id}")
    if status != 200:
        raise RuntimeError(f"order detail failed for {order_id}: {status} {body}")
    detail = data_of(body) or {}
    for ticket in detail.get("tickets") or []:
        if ticket.get("id") is not None:
            CREATED_TICKETS.add(int(ticket["id"]))
    return detail


def free_seats(client, schedule_id, count):
    status, body = client.get_json(f"/api/schedules/{schedule_id}/seats")
    if status != 200:
        raise RuntimeError(f"seat query failed for {schedule_id}: {status} {body}")
    free = [seat for seat in ((data_of(body) or {}).get("seats") or []) if seat.get("state") == "可选"]
    if len(free) < count:
        raise RuntimeError(f"schedule {schedule_id} has only {len(free)} free seats, need {count}")
    return free[:count]


def create_order(client, schedule_id, count, label, pay=True):
    seats = free_seats(client, schedule_id, count)
    payload = {
        "scheduleId": schedule_id,
        "seats": [
            {
                "seatNo": seat["seatNo"],
                "passengerName": f"{label}{index + 1}",
                "idCard": next_id_card(),
                "phone": next_phone(),
            }
            for index, seat in enumerate(seats)
        ],
    }
    status, body = client.post("/api/orders", payload)
    if status != 200:
        raise RuntimeError(f"create order failed ({label}): {status} {body}")
    order_id = int((data_of(body) or {})["id"])
    CREATED_ORDERS.add(order_id)
    if pay:
        status, body = client.post(f"/api/orders/{order_id}/pay")
        if status != 200:
            raise RuntimeError(f"pay order failed ({label}): {status} {body}")
    detail = remember_order(client, order_id)
    return order_id, detail.get("tickets") or []


def submit_checkin(client, schedule_id, ticket_id=None, order_id=None):
    payload = {"scheduleId": schedule_id}
    if ticket_id is not None:
        payload["ticketId"] = ticket_id
    if order_id is not None:
        payload["orderId"] = order_id
    return client.post("/api/seller/check-ins", payload)


def failure_count(ticket_id, reason):
    return sql_count(
        "check_in WHERE ticket_id=%d AND status='失败' AND fail_reason=%s"
        % (int(ticket_id), sql_quote(reason))
    )


def expect_failure(label, schedule_id, ticket_id, reason):
    status, body = submit_checkin(seller, schedule_id, ticket_id=ticket_id)
    check(f"{label} 提交 HTTP 200", status, 200)
    check(f"{label} outcome=FAILED", submit_field(body, "outcome"), "FAILED")
    check(f"{label} failReason={reason}", submit_field(body, "failReason"), reason)
    check(f"{label} 失败流水落库", failure_count(ticket_id, reason), 1)
    return body


def find_record(body, ticket_id):
    for item in items_of(body):
        if record_ticket_id(item) == int(ticket_id):
            return item
    return None


def create_schedule(admin, route_id, ship_id, offset_days, index, publish=True):
    start = datetime.combine(date.today() + timedelta(days=180 + offset_days), dt_time(9, index * 5))
    status, body = admin.post("/api/admin/schedules", {
        "routeId": route_id,
        "shipId": ship_id,
        "departTime": start.isoformat(timespec="seconds"),
        "price": 100 + index,
    })
    if status != 200:
        raise RuntimeError(f"create schedule {index} failed: {status} {body}")
    schedule_id = int((data_of(body) or {})["id"])
    CREATED_SCHEDULES.add(schedule_id)
    if publish:
        status, body = admin.post(f"/api/admin/schedules/{schedule_id}/publish")
        if status != 200:
            raise RuntimeError(f"publish schedule {schedule_id} failed: {status} {body}")
    return schedule_id


def recursive_sensitive_keys(value, found=None):
    found = found if found is not None else []
    if isinstance(value, dict):
        for key, child in value.items():
            if str(key).lower() in {"phone", "idcard", "id_card", "password", "passwordhash"}:
                found.append(str(key))
            recursive_sensitive_keys(child, found)
    elif isinstance(value, list):
        for child in value:
            recursive_sensitive_keys(child, found)
    return found


def cleanup():
    print("\n[cleanup] removing this run's rows")
    try:
        order_list = ",".join(str(value) for value in sorted(CREATED_ORDERS)) or "0"
        schedule_list = ",".join(str(value) for value in sorted(CREATED_SCHEDULES)) or "0"
        user_list = ",".join(str(value) for value in sorted(CREATED_USER_IDS)) or "0"
        username_list = ",".join(sql_quote(value) for value in sorted(CREATED_USERNAMES)) or "''"

        ticket_rows = sql_query(
            f"SELECT DISTINCT id FROM ticket WHERE order_id IN ({order_list}) OR schedule_id IN ({schedule_list});"
        ) if CREATED_ORDERS or CREATED_SCHEDULES else []
        ticket_ids = {int(value) for value in ticket_rows}
        CREATED_TICKETS.update(ticket_ids)
        ticket_list = ",".join(str(value) for value in sorted(CREATED_TICKETS)) or "0"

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
            failures.append("CLEANUP_SQL")
            print(f"  FAIL cleanup SQL ({code}): {err or out}")
            return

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
            failures.append("CLEANUP_RESIDUAL")
            print(f"  FAIL cleanup residual: {residual}")
        else:
            print("  PASS cleanup residual counts are all zero")
    except Exception as exc:
        failures.append("CLEANUP_EXCEPTION")
        print(f"  FAIL cleanup exception: {exc}")


print(f"=== M4 backend acceptance base={BASE} db={DB_NAME}:{DB_PORT} ===")

try:
    admin = login(ADMIN_USER, ADMIN_PASS)

    route_status, route_body = admin.get_json("/api/admin/routes?page=1&size=50")
    ship_status, ship_body = admin.get_json("/api/admin/ships?page=1&size=50")
    route_items = [item for item in items_of(route_body) if item.get("status") == "正常"]
    ship_items = [
        item for item in items_of(ship_body)
        if item.get("status") == "正常" and int(item.get("totalSeats") or 0) >= 10
    ]
    if route_status != 200 or not route_items:
        raise SystemExit(f"no active route available: {route_status} {route_body}")
    if ship_status != 200 or not ship_items:
        raise SystemExit(f"no active ship with >= 10 seats available: {ship_status} {ship_body}")
    route_id = int(route_items[0]["id"])
    ship_id = int(ship_items[0]["id"])

    sched_a = create_schedule(admin, route_id, ship_id, 0, 0)
    sched_b = create_schedule(admin, route_id, ship_id, 1, 1)
    sched_past = create_schedule(admin, route_id, ship_id, 2, 2)
    sched_cancel = create_schedule(admin, route_id, ship_id, 3, 3)
    sched_unpub = create_schedule(admin, route_id, ship_id, 4, 4, publish=False)
    check("sched_unpub 保持待发布", sql_scalar("SELECT status FROM schedule WHERE id=%d;" % sched_unpub), "待发布")

    passenger_username = "m4p_" + STAMP
    passenger_phone = next_phone()
    passenger_card = next_id_card()
    register_client = Client()
    register_client.seed_csrf()
    status, body = register_client.post("/api/auth/register", {
        "username": passenger_username,
        "password": TEMP_PASSWORD,
        "name": "验收临时乘客",
        "phone": passenger_phone,
        "idCard": passenger_card,
    })
    if status != 200:
        raise SystemExit(f"passenger register failed: {status} {body}")
    CREATED_USERNAMES.add(passenger_username)
    passenger_id = (data_of(body) or {}).get("id") or resolve_user_id(passenger_username)
    if passenger_id:
        CREATED_USER_IDS.add(int(passenger_id))
    passenger = login(passenger_username, TEMP_PASSWORD)

    seller_username = "m4s_" + STAMP
    status, body = admin.post("/api/admin/users", {
        "username": seller_username,
        "password": TEMP_PASSWORD,
        "name": "验收临时售票员",
        "phone": next_phone(),
        "idCard": next_id_card(),
        "role": "SELLER",
    })
    if status != 200:
        raise SystemExit(f"temporary seller create failed: {status} {body}")
    seller_id = int((data_of(body) or {})["id"])
    CREATED_USERNAMES.add(seller_username)
    CREATED_USER_IDS.add(seller_id)
    status, body = admin.patch(f"/api/admin/users/{seller_id}/status", {"status": "ACTIVE"})
    if status != 200:
        raise SystemExit(f"temporary seller activate failed: {status} {body}")
    seller = login(seller_username, TEMP_PASSWORD)

    print(f"schedules: a={sched_a} b={sched_b} past={sched_past} cancel={sched_cancel} unpub={sched_unpub}")
    print(f"temporary users: passenger={passenger_id} seller={seller_id}")

    # All checks run inside one cleanup scope.
    _, validation_tickets = create_order(passenger, sched_a, 1, "校验票")
    validation_ticket = int(validation_tickets[0]["id"])

    print("\n[1] unauthenticated requests")
    anon = Client()
    status, _ = anon.get_json("/api/seller/check-ins/schedules")
    check("未登录 GET schedules 401", status, 401)
    csrf_status, _ = anon.seed_csrf()
    check("未登录获取 CSRF Cookie 200", csrf_status, 200)
    status, _ = anon.post(
        "/api/seller/check-ins",
        {"scheduleId": sched_a, "ticketId": validation_ticket},
        send_csrf=True,
    )
    check("未登录带 CSRF POST check-ins 401", status, 401)

    print("\n[2] passenger gets 403 on five endpoints")
    passenger_get_paths = [
        "/api/seller/check-ins/schedules",
        url_with_query("/api/seller/check-ins/preview", scheduleId=sched_a, ticketId=validation_ticket),
        url_with_query("/api/seller/check-ins", scheduleId=sched_a),
        url_with_query("/api/seller/check-ins/summary", scheduleId=sched_a),
    ]
    for path in passenger_get_paths:
        status, body = passenger.get_json(path)
        label = path.split("?")[0]
        check(f"乘客 GET {label} 403", status, 403)
        check(f"乘客 GET {label} code=FORBIDDEN", body.get("code") if isinstance(body, dict) else None, "FORBIDDEN")
    status, body = passenger.post(
        "/api/seller/check-ins",
        {"scheduleId": sched_a, "ticketId": validation_ticket},
    )
    check("乘客 POST /api/seller/check-ins 403", status, 403)
    check("乘客 POST /api/seller/check-ins code=FORBIDDEN", body.get("code") if isinstance(body, dict) else None, "FORBIDDEN")

    print("\n[3] CSRF")
    status, _ = seller.post(
        "/api/seller/check-ins",
        {"scheduleId": sched_a, "ticketId": validation_ticket},
        send_csrf=False,
    )
    check("售票员不带 X-XSRF-TOKEN 403", status, 403)

    print("\n[4] sellerId/userId/XOR/empty parameter validation")
    status, _ = seller.post("/api/seller/check-ins", {
        "scheduleId": sched_a, "ticketId": validation_ticket, "sellerId": seller_id
    })
    check("携带 sellerId 400", status, 400)
    status, _ = seller.post("/api/seller/check-ins", {
        "scheduleId": sched_a, "ticketId": validation_ticket, "userId": passenger_id
    })
    check("携带 userId 400", status, 400)
    status, _ = seller.post("/api/seller/check-ins", {
        "scheduleId": sched_a, "ticketId": validation_ticket, "orderId": 1
    })
    check("ticketId 与 orderId 同时传 400", status, 400)
    status, _ = seller.post("/api/seller/check-ins", {"scheduleId": sched_a})
    check("ticketId 与 orderId 都为空 400", status, 400)

    print("\n[5] preview is read-only, then single-ticket check-in")
    status, body = seller.get_json(url_with_query(
        "/api/seller/check-ins/preview", scheduleId=sched_a, ticketId=validation_ticket
    ))
    check("preview HTTP 200", status, 200)
    check("preview checkable=True", submit_field(body, "checkable"), True)
    check("preview 不落库", sql_count(
        f"check_in WHERE ticket_id={validation_ticket}"
    ), 0)
    status, body = submit_checkin(seller, sched_a, ticket_id=validation_ticket)
    check("单票检票 HTTP 200", status, 200)
    check("单票 successCount=1", submit_field(body, "successCount"), 1)
    check("单票 outcome=SUCCESS", submit_field(body, "outcome"), "SUCCESS")
    check("单票 ticketStatus=已检票", submit_field(body, "ticketStatus"), "已检票")
    check("单票 orderStatus=已检票", submit_field(body, "orderStatus"), "已检票")
    check("单票成功流水唯一", sql_count(
        f"check_in WHERE ticket_id={validation_ticket} AND status='成功'"
    ), 1)

    print("\n[6] whole order with two tickets")
    order_two, tickets_two = create_order(passenger, sched_a, 2, "整单票")
    status, body = submit_checkin(seller, sched_a, order_id=order_two)
    check("整单检票 HTTP 200", status, 200)
    check("整单 successCount=2", submit_field(body, "successCount"), 2)
    check("整单 failedCount=0", submit_field(body, "failedCount"), 0)
    check("整单 skippedCount=0", submit_field(body, "skippedCount"), 0)

    print("\n[7] cross-schedule rebook order")
    order_cross, cross_tickets = create_order(passenger, sched_a, 2, "跨班票")
    origin_rebooked = int(cross_tickets[1]["id"])
    target_seat = free_seats(passenger, sched_b, 1)[0]
    status, body = passenger.post(f"/api/tickets/{origin_rebooked}/rebook", {
        "targetScheduleId": sched_b,
        "targetSeatId": target_seat["seatId"],
    })
    check("改签目标票 HTTP 200", status, 200)
    moved_ticket = int((data_of(body) or {}).get("id") or 0)
    if not moved_ticket:
        moved_ticket = next(
            (int(ticket["id"]) for ticket in remember_order(passenger, order_cross)["tickets"]
             if int(ticket["scheduleId"]) == sched_b and ticket["status"] in ("已支付", "已检票")),
            0,
        )
    check("改签新票 ID 有效", moved_ticket > 0, True)
    if moved_ticket:
        CREATED_TICKETS.add(moved_ticket)
    remember_order(passenger, order_cross)

    status, body = submit_checkin(seller, sched_a, order_id=order_cross)
    check("跨班订单按原班提交 HTTP 200", status, 200)
    check("跨班订单 successCount=1", submit_field(body, "successCount"), 1)
    check("跨班订单 failedCount=0", submit_field(body, "failedCount"), 0)
    check("跨班订单 skippedCount=2（原改签源票+异班新票）", submit_field(body, "skippedCount"), 2)
    origin_item = find_record(body, origin_rebooked) or {}
    check("改签源票 outcome=SKIPPED", origin_item.get("outcome"), "SKIPPED")
    check("改签源票 failReason=已退票", origin_item.get("failReason"), "已退票")
    check("改签源票 checkInId=None", origin_item.get("checkInId"), None)
    check("改签源票 checkTime=None", origin_item.get("checkTime"), None)
    moved_item = find_record(body, moved_ticket) or {}
    check("异班新票 outcome=SKIPPED", moved_item.get("outcome"), "SKIPPED")
    check("异班新票 failReason=非本次班", moved_item.get("failReason"), "非本次班")
    check("异班新票 checkInId=None", moved_item.get("checkInId"), None)
    check("异班新票 checkTime=None", moved_item.get("checkTime"), None)
    check("跨班订单仍有有效票 -> 已支付", submit_field(body, "orderStatus"), "已支付")
    if moved_ticket > 0:
        status, body = submit_checkin(seller, sched_b, ticket_id=moved_ticket)
        check("改签票在目标班检票 HTTP 200", status, 200)
        check("改签票 successCount=1", submit_field(body, "successCount"), 1)
        check("跨班订单最终 orderStatus=已检票", submit_field(body, "orderStatus"), "已检票")

    print("\n[8] five failure reasons are persisted")
    expect_failure("已检票重复提交", sched_a, validation_ticket, "已检票")

    _, refund_tickets = create_order(passenger, sched_a, 1, "退票失败")
    refunded_ticket = int(refund_tickets[0]["id"])
    status, _ = passenger.post(f"/api/tickets/{refunded_ticket}/refund", {"reason": "误购"})
    check("退票准备 HTTP 200", status, 200)
    expect_failure("已退票", sched_a, refunded_ticket, "已退票")

    _, unpaid_tickets = create_order(passenger, sched_a, 1, "未支付", pay=False)
    unpaid_ticket = int(unpaid_tickets[0]["id"])
    expect_failure("未支付", sched_a, unpaid_ticket, "未支付")

    _, other_schedule_tickets = create_order(passenger, sched_b, 1, "异班票")
    other_schedule_ticket = int(other_schedule_tickets[0]["id"])
    expect_failure("非本次班", sched_a, other_schedule_ticket, "非本次班")
    status, body = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_b, status="失败", page=1, size=100
    ))
    check("非本次班归档在本票班次下 HTTP 200", status, 200)
    check("非本次班 record 可在 sched_b 失败页找到",
          find_record(body, other_schedule_ticket) is not None, True)

    _, expired_tickets = create_order(passenger, sched_past, 1, "过期票")
    expired_ticket = int(expired_tickets[0]["id"])
    code, out, err = run_sql(
        "USE %s;\nUPDATE schedule SET depart_time=DATE_SUB(NOW(), INTERVAL 1 HOUR), "
        "arrive_time=DATE_ADD(NOW(), INTERVAL 1 HOUR) WHERE id=%d;\n" % (DB_NAME, sched_past)
    )
    check("将 sched_past 改为已发船 SQL 成功", code, 0)
    expect_failure("已过期", sched_past, expired_ticket, "已过期")

    print("\n[9] schedule cancellation refunds all paid tickets")
    cancel_order, cancel_tickets = create_order(passenger, sched_cancel, 1, "取消票")
    cancel_ticket = int(cancel_tickets[0]["id"])
    status, body = admin.post(f"/api/admin/schedules/{sched_cancel}/cancel")
    check("取消班次 HTTP 200", status, 200)
    status, body = passenger.get_json(f"/api/orders/{cancel_order}")
    check("取消后订单详情 HTTP 200", status, 200)
    detail_tickets = (data_of(body) or {}).get("tickets") or []
    cancelled = next((ticket for ticket in detail_tickets if int(ticket["id"]) == cancel_ticket), {})
    check("取消班次票状态=已退票", cancelled.get("status"), "已退票")
    check("取消班次退款原因=班次取消", cancelled.get("refundReason"), "班次取消")

    print("\n[10] nonexistent ticket does not insert check_in")
    before_count = sql_count("check_in")
    status, _ = seller.get_json(url_with_query(
        "/api/seller/check-ins/preview", scheduleId=sched_a, ticketId=999999999
    ))
    check("不存在票 preview 404", status, 404)
    status, _ = submit_checkin(seller, sched_a, ticket_id=999999999)
    check("不存在票 submit 404", status, 404)
    check("不存在票前后 check_in 总数不变", sql_count("check_in"), before_count)

    print("\n[11] trg_checkin_unique blocks a duplicate success row")
    code, out, err = run_sql(
        "USE %s;\nINSERT INTO check_in (ticket_id, seller_id, status) VALUES (%d, %d, '成功');\n"
        % (DB_NAME, validation_ticket, seller_id)
    )
    trigger_text = (err + "\n" + out).upper()
    check("直接插入重复成功流水 mysql 非 0", code != 0, True)
    check("错误含 45000 或触发器提示", ("45000" in trigger_text) or ("已成功" in (err + out)), True)

    print("\n[12] eight concurrent sellers -> exactly one success")
    _, concurrent_tickets = create_order(passenger, sched_a, 1, "并发票")
    concurrent_ticket = int(concurrent_tickets[0]["id"])
    barrier = threading.Barrier(8)

    def concurrent_worker(_index):
        try:
            worker = login(seller_username, TEMP_PASSWORD)
            barrier.wait(timeout=20)
            return submit_checkin(worker, sched_a, ticket_id=concurrent_ticket)
        except Exception as exc:
            return 0, {"error": str(exc)}

    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as executor:
        results = list(executor.map(concurrent_worker, range(8)))
    successful = [body for status, body in results if status == 200 and submit_field(body, "successCount") == 1]
    others_ok = [
        status == 409 or (status == 200 and submit_field(body, "failedCount") == 1
                          and submit_field(body, "failReason") == "已检票")
        for status, body in results
        if not (status == 200 and submit_field(body, "successCount") == 1)
    ]
    check("并发恰有 1 个 successCount=1", len(successful), 1)
    check("其余 7 个为 409 或已检票失败", all(others_ok) and len(others_ok) == 7, True)
    check("并发成功后数据库仅 1 条成功流水", sql_count(
        f"check_in WHERE ticket_id={concurrent_ticket} AND status='成功'"
    ), 1)

    print("\n[13] pagination/status filter/size guard")
    status1, body1 = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, page=1, size=2
    ))
    status2, body2 = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, page=2, size=2
    ))
    check("分页 page1/page2 HTTP 200", (status1, status2), (200, 200))
    items1, items2 = items_of(body1), items_of(body2)
    check("分页 page1/page2 各返回 2 条", (len(items1), len(items2)), (2, 2))
    ids1 = {int(item["id"]) for item in items1 if item.get("id") is not None}
    ids2 = {int(item["id"]) for item in items2 if item.get("id") is not None}
    check("分页两页无重复记录", len(ids1) == 2 and len(ids2) == 2 and ids1.isdisjoint(ids2), True)
    check("分页 total 一致", (data_of(body1) or {}).get("total"), (data_of(body2) or {}).get("total"))
    status, success_body = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, status="成功", page=1, size=100
    ))
    success_items = items_of(success_body)
    check("status=成功 HTTP 200", status, 200)
    check("status=成功 非空且只返回成功", len(success_items) >= 5 and all(item.get("status") == "成功" for item in success_items), True)
    status, failed_body = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, status="失败", page=1, size=100
    ))
    failed_items = items_of(failed_body)
    check("status=失败 HTTP 200", status, 200)
    check("status=失败 非空且只返回失败", len(failed_items) >= 3 and all(item.get("status") == "失败" for item in failed_items), True)
    status, _ = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, page=1, size=101
    ))
    check("size=101 返回 400", status, 400)
    status, _ = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, page=0, size=10
    ))
    check("page=0 返回 400", status, 400)
    status, _ = seller.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, page=1, size=0
    ))
    check("size=0 返回 400", status, 400)

    print("\n[14] summary equals database facts")
    status, body = seller.get_json(url_with_query(
        "/api/seller/check-ins/summary", scheduleId=sched_a
    ))
    check("summary HTTP 200", status, 200)
    summary = data_of(body) or {}
    total_sold = int(sql_count(
        f"ticket WHERE schedule_id={sched_a} AND status IN ('已支付','已检票','已完成')"
    ))
    checked_in = int(sql_count(
        f"ticket WHERE schedule_id={sched_a} AND status IN ('已检票','已完成')"
    ))
    unchecked = total_sold - checked_in
    check("summary totalSold 精确", summary.get("totalSold"), total_sold)
    check("summary checkedInCount 精确", summary.get("checkedInCount"), checked_in)
    check("summary uncheckedCount 精确", summary.get("uncheckedCount"), unchecked)
    check("summary 已检+未检=有效票", checked_in + unchecked, total_sold)

    print("\n[15] disabled seller reference + recursive privacy")
    _, disabled_tickets = create_order(passenger, sched_a, 1, "禁用检票员")
    disabled_ticket = int(disabled_tickets[0]["id"])
    status, body = submit_checkin(seller, sched_a, ticket_id=disabled_ticket)
    check("临时售票员检票 HTTP 200", status, 200)
    check("临时售票员检票成功", submit_field(body, "successCount"), 1)
    status, body = admin.patch(f"/api/admin/users/{seller_id}/status", {"status": "DISABLED"})
    check("禁用临时售票员 HTTP 200", status, 200)
    status, body = admin.get_json(url_with_query(
        "/api/seller/check-ins", scheduleId=sched_a, status="成功", page=1, size=100
    ))
    check("管理员查成功流水 HTTP 200", status, 200)
    record = find_record(body, disabled_ticket)
    check("禁用后检票记录仍可按票找到", record is not None, True)
    seller_ref = (record or {}).get("seller") or {}
    check("记录 seller.name 保留", bool(seller_ref.get("name")), True)
    check("记录 seller.status=DISABLED", seller_ref.get("status"), "DISABLED")

    leaked = []
    for response in CHECKIN_RESPONSES:
        leaked.extend(recursive_sensitive_keys(response.get("body")))
    check("5 个检票接口响应递归零敏感键", leaked, [])

finally:
    cleanup()

print("\n=== result ===")
if failures:
    print("failed %d checks:" % len(failures))
    for label in failures:
        print("  -", label)
    raise SystemExit(1)
print("all M4 backend checks passed")
