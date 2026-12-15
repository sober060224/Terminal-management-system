"""M2 端到端验收（航线与班次管理）：全部用 check 断言，可重复运行。

接口口径唯一来源是 docs/api.md 第 8 节（8.1–8.6），本脚本只验证、不改后端/前端源码。
断言覆盖：
  - 鉴权：未登录 401 / 乘客·售票员 403 / 管理员放行（走 CSRF）
  - 航线：新增 → 名称搜索 → 详情 → 改名 → 删除（无班次时成功）；重名 409
  - 删除守卫：航线有未完成班次 → 409；班次取消后 → 409「历史班次，请改为停用」
  - 船舶：新增 → 船名搜索 → 改描述 → 建班次后删除 409 → 已有班次改 totalSeats 409
  - 班次：新增（到达时间/座位数/待发布）→ 座位生成数 → 同船重叠 409 → 发布 →
    重复发布 409 → 乘客端可见 → 改票价
  - 批量生成：3 天 created==3；预占 1 天进 skipped；超过 62 天 400
  - 取消班次自动退票：乘客下单+支付 → 管理员取消 → 退款字段/票/座位/订单总额
  - 班次详情严格按 {schedule, seats} 嵌套断言（不兼容扁平结构，防契约漂移）
  - 收尾：取消本轮全部班次、航线改停运、船舶改停用，保证可重复运行；
    收尾清理失败计入 cleanup_failures，最终退出码非 0 且结果段写明「清理失败 N 项」

名字带时间戳后缀，每次运行互不冲突；失败时打印实际响应体便于定位。
"""

import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, time as dtime, timedelta

try:
    sys.stdout.reconfigure(encoding="utf-8")
except Exception:
    pass

BASE = os.environ.get("FERRY_BASE", "http://localhost:8089").rstrip("/")
STAMP = str(int(time.time() * 1000))[-9:]

# 种子账号（见 docs/api.md 附录）。管理员/售票员密码与 verify_m0.py 保持一致。
ADMIN_USER, ADMIN_PW = "admin", "admin123"
SELLER_USER, SELLER_PW = "seller1", "seller123"
PASSENGER_USER, PASSENGER_PW = "passenger1", "123456"

# 本轮创建的资源，收尾统一按名字/ID 定位后取消或停运。
STATE = {
    "route_crud": None,
    "route_work": None,
    "ship_work": None,
    "route_work_name": None,
    "route_work_ports": None,
    "ship_work_name": None,
    "ship_work_type": None,
    "ship_work_desc": None,
    "ship_seats": 20,
    "route_duration": 90,
    "all_route_ids": set(),
    "all_ship_ids": set(),
    "all_order_ids": set(),
}

failures = []
# 收尾清理单独记一份：清理失败也要让最终退出码非 0（审阅 P3）。
cleanup_failures = []


def _short(body, limit=1800):
    try:
        text = json.dumps(body, ensure_ascii=False)
    except Exception:
        text = repr(body)
    return text if len(text) <= limit else text[:limit] + " ...(截断)"


def check(label, actual, expected, body=None):
    ok = actual == expected
    print(("  PASS " if ok else "  FAIL ") + label + f"  (got {actual!r}, want {expected!r})")
    if not ok:
        failures.append(label)
        if body is not None:
            print("        实际响应体: " + _short(body))
    return ok


def close(label, actual, expected, eps=0.001, body=None):
    ok = actual is not None and abs(float(actual) - float(expected)) < eps
    print(("  PASS " if ok else "  FAIL ") + label + f"  (got {actual!r}, want {expected!r})")
    if not ok:
        failures.append(label)
        if body is not None:
            print("        实际响应体: " + _short(body))
    return ok


def check_status(label, status, body, expected):
    return check(label, status, expected, body)


def check_msg(label, body, needle):
    msg = body.get("message", "") if isinstance(body, dict) else ""
    return check(label, needle in str(msg), True, body)


def is_number(value):
    """JSON 数字（排掉 bool：Python 里 True 也是 int）。"""
    return isinstance(value, (int, float)) and not isinstance(value, bool)


# ------------------------- 身份证 / 手机号（同 verify_m3.py） -------------------------
_ID_SEQ = int(time.time() * 1000) % 100000
ID_WEIGHTS = (7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
ID_CHECK = "10X98765432"


def next_id_card():
    global _ID_SEQ
    _ID_SEQ = (_ID_SEQ + 1) % 100000
    # 号池容量：每前缀日位 01 至 28 × 序号 000 至 999 = 28,000 个唯一号，序号每间隔 28,000 会回绕复用。
    body = "440100199001%02d%03d" % (_ID_SEQ // 1000 % 28 + 1, _ID_SEQ % 1000)
    return body + ID_CHECK[sum(int(d) * w for d, w in zip(body, ID_WEIGHTS)) % 11]


_PHONE_SEQ = int(time.time()) % 10000


def next_phone():
    global _PHONE_SEQ
    _PHONE_SEQ = (_PHONE_SEQ + 1) % 10000
    return "138%08d" % _PHONE_SEQ


# ------------------------------- HTTP 客户端 -------------------------------
class Client:
    """带 Cookie 的浏览器替身：XSRF-TOKEN 从 Cookie 取，写操作回填 X-XSRF-TOKEN 头。"""

    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def cookie(self, name):
        for c in self.jar:
            if c.name == name:
                return c.value
        return None

    def seed_csrf(self):
        return self.get_json("/api/auth/csrf")

    def _request(self, req):
        try:
            r = self.opener.open(req)
            raw = r.read().decode("utf-8", "replace")
            status = r.status
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", "replace")
            status = e.code
        try:
            return status, json.loads(raw)
        except Exception:
            return status, raw

    def _mutate(self, method, path, payload=None):
        data = None
        if payload is not None:
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(BASE + path, data=data, method=method)
        if data is not None:
            req.add_header("Content-Type", "application/json;charset=UTF-8")
        token = self.cookie("XSRF-TOKEN")
        if token:
            req.add_header("X-XSRF-TOKEN", token)
        return self._request(req)

    def get_json(self, path):
        return self._request(urllib.request.Request(BASE + path, method="GET"))

    def post(self, path, payload=None):
        return self._mutate("POST", path, payload)

    def put(self, path, payload=None):
        return self._mutate("PUT", path, payload)

    def delete(self, path, payload=None):
        return self._mutate("DELETE", path, payload)


def login(username, password):
    client = Client()
    client.seed_csrf()
    status, body = client.post("/api/auth/login", {"username": username, "password": password})
    if status != 200:
        raise SystemExit(f"登录失败 {username}: {status} {_short(body)}")
    return client


def login_admin():
    return login(ADMIN_USER, ADMIN_PW)


def find_order(client, order_id):
    status, body = client.get_json("/api/orders/mine")
    if status != 200:
        raise SystemExit(f"我的订单失败: {status} {_short(body)}")
    # 分页接口默认按 OrderQueryService.myOrders（NEWEST_FIRST）排序，新下的单在第 1 页，只查第 1 页足够。
    for order in (body.get("data") or {}).get("items") or []:
        if order.get("id") == order_id:
            return order
    raise AssertionError(f"订单 {order_id} 不在 /api/orders/mine")


def free_seat(client, schedule_id):
    status, body = client.get_json(f"/api/schedules/{schedule_id}/seats")
    if status != 200:
        raise SystemExit(f"座位图失败 schedule={schedule_id}: {status} {_short(body)}")
    for seat in body["data"]["seats"]:
        if seat.get("state") == "可选":
            return seat
    raise AssertionError(f"班次 {schedule_id} 没有可选座位")


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%S")


def parse_iso(value):
    """解析 ISO 本地时间；若后端带了时区偏移，统一剥掉 tzinfo 再和本地 naive 时间比较。"""
    dt = datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    return dt.replace(tzinfo=None) if dt.tzinfo is not None else dt


def create_schedule(admin, route_id, ship_id, depart_dt, price):
    return admin.post("/api/admin/schedules", {
        "routeId": route_id,
        "shipId": ship_id,
        "departTime": iso(depart_dt),
        "price": price,
    })


def admin_schedule(admin, schedule_id):
    """GET /api/admin/schedules/{id}：严格按契约 {schedule, seats} 嵌套断言后，返回「行字段 + seats」。

    审阅 P1-2：docs/api.md §8.4.2 的 data 是 { schedule: AdminScheduleRowView, seats: [...] }。
    这里不再兼容「data 顶层就是行字段」的扁平结构——那会掩盖契约漂移；发现顶层有 id 直接判失败。
    断言通过后摊平成 {**schedule, "seats": seats}，供后续用例继续读状态 / 座位。
    """
    status, body = admin.get_json(f"/api/admin/schedules/{schedule_id}")
    if status != 200:
        raise SystemExit(f"班次详情失败 id={schedule_id}: {status} {_short(body)}")
    prefix = f"班次详情 id={schedule_id}"
    data = body.get("data") if isinstance(body, dict) else None
    # 契约漂移的典型形态：data 顶层直接是行字段（有 id），而不是 {schedule, seats} 嵌套。
    flat = isinstance(data, dict) and "id" in data
    check(f"{prefix} 契约应为 {{schedule, seats}} 嵌套（data 顶层出现扁平 id 即契约漂移）",
          not flat, True, body)
    row = data.get("schedule") if isinstance(data, dict) else None
    seats = data.get("seats") if isinstance(data, dict) else None
    check(f"{prefix} data.schedule 是对象", isinstance(row, dict), True, body)
    check(f"{prefix} data.seats 是数组", isinstance(seats, list), True, body)
    if not isinstance(row, dict) or not isinstance(seats, list):
        # 结构都不对时，后续字段断言没有意义，直接返回空行让调用方后续断言自然失败。
        return {}
    check(f"{prefix} schedule.id == 请求的 id", row.get("id"), schedule_id, body)
    check(f"{prefix} seats.length == schedule.totalSeats", len(seats), row.get("totalSeats"), body)
    check(f"{prefix} schedule.shipName 非空", bool(str(row.get("shipName") or "").strip()), True, body)
    check(f"{prefix} schedule.routeName 非空", bool(str(row.get("routeName") or "").strip()), True, body)
    check(f"{prefix} schedule.soldSeats 是数字", is_number(row.get("soldSeats")), True, body)
    check(f"{prefix} schedule.remainingSeats 是数字", is_number(row.get("remainingSeats")), True, body)
    flattened = dict(row)
    flattened["seats"] = seats
    return flattened


# ------------------------------- 收尾清理 -------------------------------
def cleanup_fail(label):
    """收尾失败不再只打警告：记进 cleanup_failures，最终退出码非 0。"""
    print(f"  [FAIL] 收尾清理: {label}")
    cleanup_failures.append(label)


def cleanup():
    """把本轮创建的班次全部取消，航线改停运、船舶改停用（可重复运行）。

    审阅 P3：清理失败必须计入失败集合，不能「清理失败」仍以 0 报告全部通过。
    """
    admin = STATE.get("admin")
    if not admin:
        return
    print("\n[收尾] 取消本轮班次 + 航线停运 / 船舶停用")
    try:
        route_id = STATE.get("route_work")
        if route_id:
            status, body = admin.get_json(
                f"/api/admin/schedules?routeId={route_id}&page=1&size=100")
            if status == 200:
                items = (body.get("data") or {}).get("items") or []
                for s in items:
                    if s.get("status") in ("待发布", "售票中"):
                        st, bd = admin.post(f"/api/admin/schedules/{s['id']}/cancel")
                        if st == 200:
                            print(f"  取消班次 {s['id']} -> {st}")
                        else:
                            cleanup_fail(f"取消班次 {s['id']} 失败: {st} {_short(bd)}")
            else:
                cleanup_fail(f"查询本轮班次失败: {status} {_short(body)}")

        # 有历史班次的航线不能删，改停运（保留 durationMin 原值，否则触发守卫）。
        if route_id and STATE.get("route_work_name"):
            ports = STATE.get("route_work_ports") or ("验收出发港", "验收到达港")
            st, bd = admin.put(f"/api/admin/routes/{route_id}", {
                "routeName": STATE["route_work_name"],
                "startPort": ports[0],
                "endPort": ports[1],
                "durationMin": STATE["route_duration"],
                "description": "M2 验收收尾：停运",
                "status": "停运",
            })
            if st == 200:
                print(f"  航线 {route_id} 改停运 -> {st}")
            else:
                cleanup_fail(f"航线 {route_id} 改停运失败: {st} {_short(bd)}")

        # 无班次的临时航线可以物理删除；404 说明本轮已删过，不算清理失败。
        crud_id = STATE.get("route_crud")
        if crud_id:
            st, bd = admin.delete(f"/api/admin/routes/{crud_id}")
            if st == 200:
                print(f"  临时航线 {crud_id} 已删除")
            elif st == 404:
                print(f"  临时航线 {crud_id} 已不存在（404）")
            else:
                cleanup_fail(f"删除临时航线 {crud_id} 失败: {st} {_short(bd)}")
            STATE["route_crud"] = None

        # 有历史班次的船舶不能删，改停用（保留 totalSeats 原值）。
        ship_id = STATE.get("ship_work")
        if ship_id and STATE.get("ship_work_name"):
            st, bd = admin.put(f"/api/admin/ships/{ship_id}", {
                "shipName": STATE["ship_work_name"],
                "homePort": "验收出发港",
                "totalSeats": STATE["ship_seats"],
                "shipType": STATE["ship_work_type"],
                "description": STATE["ship_work_desc"],
                "status": "停用",
            })
            if st == 200:
                print(f"  船舶 {ship_id} 改停用 -> {st}")
            else:
                cleanup_fail(f"船舶 {ship_id} 改停用失败: {st} {_short(bd)}")

        if route_id:
            st, _ = admin.delete(f"/api/admin/route-fares/{route_id}")
            if st not in (200, 404):
                cleanup_fail(f"清理航线 {route_id} 票价标准失败: {st}")

        # 物理清除本轮 M2 验收创建的临时记录，防止库内堆积停运/停用的「验收...」数据
        from m3_teardown import teardown_m2
        rids = set(STATE.get("all_route_ids") or ())
        if route_id:
            rids.add(route_id)
        if STATE.get("route_crud"):
            rids.add(STATE["route_crud"])
        sids = set(STATE.get("all_ship_ids") or ())
        if ship_id:
            sids.add(ship_id)
        oids = set(STATE.get("all_order_ids") or ())
        rc = teardown_m2(rids, sids, oids)
        if rc != 0:
            cleanup_fail(f"数据库级清理 M2 验收残留返回 {rc}")
    except Exception as e:  # 收尾异常同样计入失败集合，不再静默吞掉
        cleanup_fail(f"收尾异常: {e}")


# ------------------------------- 主流程 -------------------------------
def main():
    print("=== M2 端到端验收（航线与班次管理） base=%s ===" % BASE)
    print("本轮时间戳后缀: %s" % STAMP)

    admin = login_admin()
    STATE["admin"] = admin

    # ---------- 0. 鉴权 ----------
    print("\n[0] 鉴权：未登录 401 / 乘客·售票员 403 / 管理员放行")
    anon = Client()
    st, body = anon.get_json("/api/admin/routes")
    check_status("未登录访问 /api/admin/routes 401", st, body, 401)
    check("未登录错误码 NOT_LOGGED_IN", (body or {}).get("code") if isinstance(body, dict) else None,
          "NOT_LOGGED_IN", body)

    passenger = login(PASSENGER_USER, PASSENGER_PW)
    st, body = passenger.get_json("/api/admin/routes")
    check_status("乘客访问 /api/admin/routes 403", st, body, 403)
    check("乘客 403 错误码 FORBIDDEN", (body or {}).get("code") if isinstance(body, dict) else None,
          "FORBIDDEN", body)

    seller = login(SELLER_USER, SELLER_PW)
    st, body = seller.get_json("/api/admin/routes")
    check_status("售票员访问 /api/admin/routes 403", st, body, 403)

    st, body = admin.get_json("/api/admin/routes?page=1&size=10")
    check_status("管理员访问 /api/admin/routes 200", st, body, 200)
    items = ((body.get("data") or {}) if isinstance(body, dict) else {}).get("items")
    check("管理员列表返回分页结构", isinstance(items, list), True, body)

    # ---------- 1. 航线 CRUD（无班次可删） ----------
    print("\n[1] 航线：新增 → 名称搜索 → 详情 → 改名 → 删除")
    route_crud_name = "验收航线A" + STAMP
    route_crud_renamed = route_crud_name + "改"
    st, body = admin.post("/api/admin/routes", {
        "routeName": route_crud_name,
        "startPort": "验收出发港",
        "endPort": "验收到达港",
        "durationMin": 60,
        "description": "M2 验收临时航线",
        "status": "正常",
    })
    check_status("新增航线 200", st, body, 200)
    check_msg("新增航线提示", body, "新增航线成功")
    route_crud = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    STATE["route_crud"] = route_crud
    if isinstance(route_crud, int):
        STATE["all_route_ids"].add(route_crud)
    check("新增航线返回 id", isinstance(route_crud, int), True, body)
    if not isinstance(route_crud, int):
        raise SystemExit("[1] 新增航线没有返回 id，后续用例无法继续")

    st, body = admin.get_json(f"/api/admin/routes?name={urllib.parse.quote(route_crud_name)}&page=1&size=10")
    check_status("按名称搜索航线 200", st, body, 200)
    data = body.get("data") or {} if isinstance(body, dict) else {}
    names = [r.get("routeName") for r in (data.get("items") or [])]
    check("名称搜索命中新增航线", route_crud_name in names, True, body)
    check("分页 total >= 1", int(data.get("total") or 0) >= 1, True, body)

    st, body = admin.get_json(f"/api/admin/routes/{route_crud}")
    check_status("航线详情 200", st, body, 200)
    detail = body.get("data") or {} if isinstance(body, dict) else {}
    check("详情航线名称一致", detail.get("routeName"), route_crud_name, body)
    check("详情含班次列表（此时为空）", detail.get("schedules"), [], body)

    st, body = admin.put(f"/api/admin/routes/{route_crud}", {
        "routeName": route_crud_renamed,
        "startPort": "验收出发港",
        "endPort": "验收到达港",
        "durationMin": 60,
        "description": "M2 验收临时航线（已改名）",
        "status": "正常",
    })
    check_status("改名航线 200", st, body, 200)
    check_msg("改名提示", body, "修改航线成功")
    check("改名后 routeName 已更新", (body.get("data") or {}).get("routeName") if isinstance(body, dict) else None,
          route_crud_renamed, body)

    st, body = admin.post("/api/admin/routes", {
        "routeName": route_crud_renamed,
        "startPort": "验收出发港",
        "endPort": "验收到达港",
        "durationMin": 60,
        "status": "正常",
    })
    check_status("重名新增航线 409", st, body, 409)
    check_msg("重名提示", body, "航线名称已存在")

    st, body = admin.delete(f"/api/admin/routes/{route_crud}")
    check_status("删除无班次航线 200", st, body, 200)
    check_msg("删除航线提示", body, "删除航线成功")
    STATE["route_crud"] = None

    st, body = admin.get_json(f"/api/admin/routes/{route_crud}")
    check_status("删除后查详情 404", st, body, 404)
    check_msg("航线不存在提示", body, "航线不存在")

    # ---------- 2. 船舶 CRUD（先建工作船，供后续班次使用） ----------
    print("\n[2] 船舶：新增 → 船名搜索 → 改描述（建班次前）")
    ship_seats = STATE["ship_seats"]
    ship_name = "验收船" + STAMP
    STATE["ship_work_name"] = ship_name
    STATE["ship_work_type"] = "高速船"
    STATE["ship_work_desc"] = "M2 验收用船"
    st, body = admin.post("/api/admin/ships", {
        "shipName": ship_name,
        "homePort": "验收出发港",
        "totalSeats": ship_seats,
        "shipType": "高速船",
        "description": "M2 验收用船",
        "status": "正常",
    })
    check_status("新增船舶 200", st, body, 200)
    check_msg("新增船舶提示", body, "新增船舶成功")
    ship_id = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    STATE["ship_work"] = ship_id
    check("新增船舶返回 id", isinstance(ship_id, int), True, body)
    check("新增船舶 totalSeats 一致", (body.get("data") or {}).get("totalSeats") if isinstance(body, dict) else None,
          ship_seats, body)
    check("新增船舶 homePort 一致", (body.get("data") or {}).get("homePort") if isinstance(body, dict) else None,
          "验收出发港", body)

    # 新船还没有班次，应按定位港出现在空闲船只里（定位港回退口径）
    st, body = admin.get_json(
        "/api/admin/ports/idle-ships?port=" + urllib.parse.quote("验收出发港"))
    check_status("按定位港查空闲船只 200", st, body, 200)
    idle_groups = ((body.get("data") or {}).get("ports") or []) if isinstance(body, dict) else []
    idle_names = [s.get("shipName") for g in idle_groups for s in (g.get("idleShips") or [])]
    check("无班次新船按定位港出现在空闲船只", ship_name in idle_names, True, body)
    if not isinstance(ship_id, int):
        raise SystemExit("[2] 新增船舶没有返回 id，后续用例无法继续")

    st, body = admin.get_json(f"/api/admin/ships?name={urllib.parse.quote(ship_name)}&page=1&size=10")
    check_status("按船名搜索 200", st, body, 200)
    sdata = (body.get("data") or {}) if isinstance(body, dict) else {}
    ship_names = [s.get("shipName") for s in (sdata.get("items") or [])]
    check("船名搜索命中新增船舶", ship_name in ship_names, True, body)

    st, body = admin.put(f"/api/admin/ships/{ship_id}", {
        "shipName": ship_name,
        "homePort": "验收出发港",
        "totalSeats": ship_seats,
        "shipType": "高速船",
        "description": "M2 验收用船（描述已改）",
        "status": "正常",
    })
    check_status("改船舶描述 200", st, body, 200)
    check_msg("改船舶提示", body, "修改船舶成功")
    check("描述已更新", (body.get("data") or {}).get("description") if isinstance(body, dict) else None,
          "M2 验收用船（描述已改）", body)
    STATE["ship_work_desc"] = "M2 验收用船（描述已改）"

    st, body = admin.post("/api/admin/ships", {
        "shipName": ship_name,
        "homePort": "验收出发港",
        "totalSeats": 30,
        "shipType": "普通船",
        "status": "正常",
    })
    check_status("重名新增船舶 409", st, body, 409)
    check_msg("重名船舶提示", body, "船舶名称已存在")

    # ---------- 3. 航线 + 船舶 + 班次（工作资源） ----------
    print("\n[3] 建立工作航线与首班次，验证删除守卫")
    route_work_name = "验收航线B" + STAMP
    STATE["route_work_name"] = route_work_name
    STATE["route_work_ports"] = ("验收出发港", "验收到达港")
    st, body = admin.post("/api/admin/routes", {
        "routeName": route_work_name,
        "startPort": "验收出发港",
        "endPort": "验收到达港",
        "durationMin": STATE["route_duration"],
        "description": "M2 验收工作航线",
        "status": "正常",
    })
    check_status("新增工作航线 200", st, body, 200)
    route_work = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    STATE["route_work"] = route_work
    if not isinstance(route_work, int):
        raise SystemExit("[3] 新增工作航线没有返回 id，后续用例无法继续")

    today = date.today()
    s1_depart = datetime.combine(today + timedelta(days=5), dtime(9, 0))
    st, body = create_schedule(admin, route_work, ship_id, s1_depart, 150)
    check_status("新增首班次 200", st, body, 200)
    check_msg("新增班次提示", body, "新增班次成功")
    s1_id = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    check("新增首班次返回 id", isinstance(s1_id, int), True, body)
    if not isinstance(s1_id, int):
        raise SystemExit("[3] 新增首班次没有返回 id，后续用例无法继续")

    # 航线有未完成班次 → 不能删
    st, body = admin.delete(f"/api/admin/routes/{route_work}")
    check_status("航线有未完成班次时删除 409", st, body, 409)
    check_msg("未完成班次删除提示", body, "该航线还有未完成班次，不能删除")

    # 船舶有未完成班次 → 不能删
    st, body = admin.delete(f"/api/admin/ships/{ship_id}")
    check_status("船舶有未完成班次时删除 409", st, body, 409)
    check_msg("未完成班次删船提示", body, "该船舶还有未完成班次，不能删除")

    # 船舶已有班次 → 不能改总座位数
    st, body = admin.put(f"/api/admin/ships/{ship_id}", {
        "shipName": ship_name,
        "homePort": "验收出发港",
        "totalSeats": ship_seats + 4,
        "shipType": "高速船",
        "description": STATE["ship_work_desc"],
        "status": "正常",
    })
    check_status("已有班次改 totalSeats 409", st, body, 409)
    check_msg("改座位数提示", body, "该船舶已有班次，不能修改总座位数")

    # 取消首班次 → 变成历史班次
    st, body = admin.post(f"/api/admin/schedules/{s1_id}/cancel")
    check_status("取消首班次 200", st, body, 200)
    check("取消返回 refundedTickets=0", (body.get("data") or {}).get("refundedTickets") if isinstance(body, dict) else None,
          0, body)
    check("首班次状态变已取消", admin_schedule(admin, s1_id).get("status"), "已取消")

    # 只剩历史班次 → 航线改停运 / 船舶改停用，删除仍 409
    st, body = admin.delete(f"/api/admin/routes/{route_work}")
    check_status("航线只有历史班次时删除 409", st, body, 409)
    check_msg("历史班次删除提示", body, "该航线已有历史班次，请改为停运")

    st, body = admin.delete(f"/api/admin/ships/{ship_id}")
    check_status("船舶只有历史班次时删除 409", st, body, 409)
    check_msg("历史班次删船提示", body, "该船舶已有历史班次，请将状态改为停用")

    # ---------- 4. 班次核心：新增断言 / 座位 / 重叠 / 发布 / 可见 / 改价 ----------
    print("\n[4] 班次核心：新增断言 → 座位数 → 重叠 409 → 发布 → 重复发布 409 → 乘客可见 → 改票价")
    s2_depart = datetime.combine(today + timedelta(days=6), dtime(9, 0))
    expected_arrive = s2_depart + timedelta(minutes=STATE["route_duration"])
    st, body = create_schedule(admin, route_work, ship_id, s2_depart, 150)
    check_status("新增班次 S2 200", st, body, 200)
    s2 = body.get("data") or {} if isinstance(body, dict) else {}
    s2_id = s2.get("id")
    if not isinstance(s2_id, int):
        raise SystemExit(f"[4] 新增班次 S2 没有返回 id: {_short(body)}")
    check("S2 发船时间一致", parse_iso(s2.get("departTime")), s2_depart, body)
    check("S2 arriveTime = departTime + durationMin", parse_iso(s2.get("arriveTime")), expected_arrive, body)
    check("S2 totalSeats 等于船座位数", s2.get("totalSeats"), ship_seats, body)
    check("S2 状态 待发布", s2.get("status"), "待发布", body)

    detail = admin_schedule(admin, s2_id)
    seats = detail.get("seats") or []
    check("S2 座位数 seats.length == totalSeats", len(seats), int(detail.get("totalSeats") or 0), detail)
    check("S2 座位数 == 船座位数", len(seats), ship_seats, detail)

    # 同船重叠时段再建 → 409
    overlap_depart = s2_depart + timedelta(minutes=30)
    st, body = create_schedule(admin, route_work, ship_id, overlap_depart, 150)
    check_status("同船重叠时段新增 409", st, body, 409)
    check_msg("重叠提示", body, "该船舶在该时段已有班次")

    # 发布：待发布 → 售票中
    st, body = admin.post(f"/api/admin/schedules/{s2_id}/publish")
    check_status("发布班次 200", st, body, 200)
    check_msg("发布提示", body, "班次已发布")
    check("发布后状态 售票中", (body.get("data") or {}).get("status") if isinstance(body, dict) else None,
          "售票中", body)

    st, body = admin.post(f"/api/admin/schedules/{s2_id}/publish")
    check_status("重复发布 409", st, body, 409)
    check_msg("重复发布提示", body, "班次不在待发布状态，不能发布")

    # 乘客端 /api/schedules 能看到
    st, body = passenger.get_json("/api/schedules")
    check_status("乘客端班次列表 200", st, body, 200)
    plist = body.get("data") or [] if isinstance(body, dict) else []
    check("乘客端能看到已发布班次 S2", any(s.get("id") == s2_id for s in plist), True, body)

    # 改票价 200
    st, body = admin.put(f"/api/admin/schedules/{s2_id}", {
        "shipId": ship_id,
        "departTime": iso(s2_depart),
        "price": 200,
    })
    check_status("修改班次票价 200", st, body, 200)
    check_msg("修改班次提示", body, "修改班次成功")
    close("票价改为 200", (body.get("data") or {}).get("price") if isinstance(body, dict) else None, 200, body=body)

    # ---------- 5. 批量生成 ----------
    print("\n[5] 批量生成：3 天 created==3 / 预占跳过 / 超 62 天 400")
    base_a = today + timedelta(days=40)
    st, body = admin.post("/api/admin/schedules/batch", {
        "routeId": route_work,
        "shipId": ship_id,
        "dateFrom": base_a.isoformat(),
        "dateTo": (base_a + timedelta(days=2)).isoformat(),
        "departTime": "06:00:00",
        "price": 150,
    })
    check_status("批量生成 3 天 200", st, body, 200)
    check_msg("批量生成提示", body, "批量生成完成")
    bdata = body.get("data") or {} if isinstance(body, dict) else {}
    check("批量生成 created == 3", bdata.get("created"), 3, body)
    check("批量生成 skipped 为空", len(bdata.get("skipped") or []), 0, body)

    # 预占 1 天同船同时段，再批量生成 → 该天进入 skipped
    base_b = today + timedelta(days=50)
    occupied_day = base_b + timedelta(days=1)
    st, body = create_schedule(admin, route_work, ship_id,
                               datetime.combine(occupied_day, dtime(6, 0)), 150)
    check_status("预占一天班次 200", st, body, 200)

    st, body = admin.post("/api/admin/schedules/batch", {
        "routeId": route_work,
        "shipId": ship_id,
        "dateFrom": base_b.isoformat(),
        "dateTo": (base_b + timedelta(days=2)).isoformat(),
        "departTime": "06:00:00",
        "price": 150,
    })
    check_status("批量生成（含预占）200", st, body, 200)
    bdata = body.get("data") or {} if isinstance(body, dict) else {}
    skipped = bdata.get("skipped") or []
    check("含预占 created == 2", bdata.get("created"), 2, body)
    check("含预占 skipped 长度 1", len(skipped), 1, body)
    if skipped:
        check("skipped 日期命中预占日", skipped[0].get("date"), occupied_day.isoformat(), body)
        check("skipped reason 非空", bool(str(skipped[0].get("reason") or "").strip()), True, body)
    else:
        failures.append("含预占 skipped 长度 1")

    # 超过 62 天 → 400
    base_c = today + timedelta(days=60)
    st, body = admin.post("/api/admin/schedules/batch", {
        "routeId": route_work,
        "shipId": ship_id,
        "dateFrom": base_c.isoformat(),
        "dateTo": (base_c + timedelta(days=63)).isoformat(),
        "departTime": "06:00:00",
        "price": 150,
    })
    check_status("批量生成超过 62 天 400", st, body, 400)
    check_msg("超 62 天提示", body, "62")

    # ---------- 6. 取消班次自动退票 ----------
    print("\n[6] 取消班次自动全额退票")
    seat = free_seat(passenger, s2_id)
    st, body = passenger.post("/api/orders", {
        "scheduleId": s2_id,
        "seats": [{
            "seatNo": seat["seatNo"],
            "passengerName": "验收退票乘客",
            "idCard": next_id_card(),
            "phone": next_phone(),
        }],
    })
    check_status("乘客下单 200", st, body, 200)
    order_id = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if not isinstance(order_id, int):
        raise SystemExit(f"[6] 下单没有返回订单 id: {_short(body)}")
    st, body = passenger.post(f"/api/orders/{order_id}/pay")
    check_status("乘客支付 200", st, body, 200)

    order = find_order(passenger, order_id)
    ticket = (order.get("tickets") or [{}])[0]
    ticket_price = ticket.get("price")
    close("订单总额 = 票面价", order.get("totalAmount"), ticket_price, body=order)

    st, body = admin.post(f"/api/admin/schedules/{s2_id}/cancel")
    check_status("管理员取消班次 200", st, body, 200)
    check_msg("取消班次提示", body, "班次已取消并完成退款")
    cdata = body.get("data") or {} if isinstance(body, dict) else {}
    check("refundedTickets == 1", cdata.get("refundedTickets"), 1, body)
    close("refundedAmount == 票价", cdata.get("refundedAmount"), ticket_price, body=body)

    order = find_order(passenger, order_id)
    oticket = None
    for t in order.get("tickets") or []:
        if t.get("id") == ticket.get("id"):
            oticket = t
            break
    check("订单状态 已退票", order.get("status"), "已退票")
    close("订单 total_amount 递减为 0", order.get("totalAmount"), 0, body=body)
    if oticket:
        check("票状态 已退票", oticket.get("status"), "已退票")
        check("票 refundReason == 班次取消", oticket.get("refundReason"), "班次取消", oticket)
        close("票 refundAmount == price", oticket.get("refundAmount"), ticket_price, body=oticket)
    else:
        failures.append("订单里找不到刚退的那张票")

    detail = admin_schedule(admin, s2_id)
    released = [s for s in (detail.get("seats") or []) if s.get("seatNo") == seat["seatNo"]]
    check("取消后原座位回到可选", released[0].get("state") if released else None, "可选", detail)

    # ---------- 7. 本轮评审（PR #11）修复项的验收 ----------
    print("\n[7] 逻辑删除 / 票价下限 / 只改票价不换船")

    # 7.1 票价必须大于 0（P2-2）
    day_zero = today + timedelta(days=70)
    st, body = create_schedule(admin, route_work, ship_id,
                               datetime.combine(day_zero, dtime(7, 0)), 0)
    check_status("新增班次票价 0 → 400", st, body, 400)
    check_msg("票价 0 的提示含『票价』", body, "票价")

    # 7.2 航线删除是逻辑删除（P1-1）：列表不再出现，且同名可以重建
    route_del_name = "验收删除航线" + STAMP
    payload_route = {
        "routeName": route_del_name,
        "startPort": "验收出发港",
        "endPort": "验收到达港",
        "durationMin": 45,
        "description": "验证逻辑删除",
        "status": "正常",
    }
    st, body = admin.post("/api/admin/routes", payload_route)
    check_status("逻辑删除用航线创建 200", st, body, 200)
    route_del = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if isinstance(route_del, int):
        STATE["all_route_ids"].add(route_del)
    st, body = admin.delete(f"/api/admin/routes/{route_del}")
    check_status("删除无班次航线 200", st, body, 200)

    st, body = admin.get_json(
        f"/api/admin/routes?name={urllib.parse.quote(route_del_name)}&page=1&size=10")
    check_status("删除后按名称搜索 200", st, body, 200)
    names = [r.get("routeName") for r in ((body.get("data") or {}).get("items") or [])]
    check("逻辑删除后列表不再出现该航线", route_del_name in names, False, body)

    st, body = admin.post("/api/admin/routes", payload_route)
    check_status("逻辑删除后可重建同名航线 200", st, body, 200)
    route_reborn = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if isinstance(route_reborn, int):
        STATE["all_route_ids"].add(route_reborn)
        st, body = admin.delete(f"/api/admin/routes/{route_reborn}")
        check_status("清理重建的航线 200", st, body, 200)
    else:
        failures.append("重建同名航线没有返回 id")

    # 7.3 船舶删除同样是逻辑删除（P1-1）
    ship_del_name = "验收删除船" + STAMP
    st, body = admin.post("/api/admin/ships", {
        "shipName": ship_del_name, "homePort": "验收出发港", "totalSeats": 60, "shipType": "普通船",
        "description": "验证逻辑删除", "status": "正常",
    })
    check_status("逻辑删除用船舶创建 200", st, body, 200)
    ship_del = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if isinstance(ship_del, int):
        STATE["all_ship_ids"].add(ship_del)
    st, body = admin.delete(f"/api/admin/ships/{ship_del}")
    check_status("删除无班次船舶 200", st, body, 200)

    st, body = admin.get_json(f"/api/admin/ships/{ship_del}")
    check_status("逻辑删除后船舶详情 404", st, body, 404)

    st, body = admin.post("/api/admin/ships", {
        "shipName": ship_del_name, "homePort": "验收出发港", "totalSeats": 60, "shipType": "普通船",
        "description": "验证逻辑删除（重建）", "status": "正常",
    })
    check_status("逻辑删除后可重建同名船舶 200", st, body, 200)
    ship_reborn = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if isinstance(ship_reborn, int):
        STATE["all_ship_ids"].add(ship_reborn)
        st, body = admin.delete(f"/api/admin/ships/{ship_reborn}")
        check_status("清理重建的船舶 200", st, body, 200)
    else:
        failures.append("重建同名船舶没有返回 id")

    # 7.4 班次删除（P1-2）：售票中不给删；取消退票后可逻辑删除；删掉后同一时刻能重排
    day_del = today + timedelta(days=72)
    depart_del = datetime.combine(day_del, dtime(9, 0))
    st, body = create_schedule(admin, route_work, ship_id, depart_del, 120)
    check_status("删除用例班次创建 200", st, body, 200)
    s_del = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if not isinstance(s_del, int):
        raise SystemExit(f"[7] 删除用例班次没有返回 id: {_short(body)}")
    st, body = admin.post(f"/api/admin/schedules/{s_del}/publish")
    check_status("删除用例班次发布 200", st, body, 200)

    seat = free_seat(passenger, s_del)
    st, body = passenger.post("/api/orders", {
        "scheduleId": s_del,
        "seats": [{
            "seatNo": seat["seatNo"],
            "passengerName": "验收删班乘客",
            "idCard": next_id_card(),
            "phone": next_phone(),
        }],
    })
    check_status("删除用例乘客下单 200", st, body, 200)
    order_del = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if isinstance(order_del, int):
        st, body = passenger.post(f"/api/orders/{order_del}/pay")
        check_status("删除用例乘客支付 200", st, body, 200)

    st, body = admin.delete(f"/api/admin/schedules/{s_del}")
    check_status("售票中的班次不能删除 409", st, body, 409)
    check_msg("售票中删除提示", body, "售票中")

    st, body = admin.post(f"/api/admin/schedules/{s_del}/cancel")
    check_status("删除前取消班次（自动退票）200", st, body, 200)

    st, body = admin.delete(f"/api/admin/schedules/{s_del}")
    check_status("取消后逻辑删除班次 200", st, body, 200)
    check_msg("删除班次提示", body, "删除班次成功")

    st, body = admin.get_json(f"/api/admin/schedules/{s_del}")
    check_status("逻辑删除后班次详情 404", st, body, 404)

    st, body = admin.get_json(f"/api/admin/schedules?routeId={route_work}&page=1&size=100")
    ids = [s.get("id") for s in ((body.get("data") or {}).get("items") or [])]
    check("逻辑删除后班次列表不再出现该班次", s_del in ids, False, body)

    st, body = create_schedule(admin, route_work, ship_id, depart_del, 120)
    check_status("逻辑删除后同一时刻可重新排班 200", st, body, 200)
    s_reborn = (body.get("data") or {}).get("id") if isinstance(body, dict) else None

    # 7.5 只改票价（不传 shipId）不能碰船舶（P2-1）
    if isinstance(s_reborn, int):
        st, body = admin.put(f"/api/admin/schedules/{s_reborn}", {"price": 188})
        check_status("只改票价 200", st, body, 200)
        check("只改票价后 shipId 未变",
              (body.get("data") or {}).get("shipId") if isinstance(body, dict) else None,
              ship_id, body)
        close("只改票价后 price 已更新",
              (body.get("data") or {}).get("price") if isinstance(body, dict) else None, 188, body=body)
    else:
        failures.append("重新排班没有返回 id，跳过只改票价用例")

    # 7.6 港口空闲船只（§8.7）：只读调度视图，位置由班次推导，可选时段占用
    print("\n[8] 港口空闲船只：位置推导 / 时段占用 / 参数校验")
    st, body = admin.get_json("/api/admin/ports/idle-ships")
    check_status("空闲船只查询 200", st, body, 200)
    idle = (body.get("data") or {}) if isinstance(body, dict) else {}
    check("空闲船只返回 asOf", bool(idle.get("asOf")), True, body)
    check("空闲船只返回港口分组", isinstance(idle.get("ports"), list) and len(idle.get("ports")) > 0, True, body)
    idle_ports = [p.get("port") for p in idle.get("ports", [])]
    check("空闲船只端口含验收出发港", "验收出发港" in idle_ports, True, body)
    check("空闲船只端口含验收到达港", "验收到达港" in idle_ports, True, body)

    st, body = admin.get_json("/api/admin/ports/idle-ships?port=" + urllib.parse.quote("验收出发港"))
    check_status("按港口过滤 200", st, body, 200)
    groups = ((body.get("data") or {}).get("ports") or []) if isinstance(body, dict) else []
    check("按港口过滤只返回该港口", [g.get("port") for g in groups], ["验收出发港"], body)
    start_group = groups[0] if groups else {}
    check("空闲分组 idleCount 与列表长度一致",
          start_group.get("idleCount"), len(start_group.get("idleShips") or []), body)
    idle_ships = start_group.get("idleShips") or []
    check("空闲船都满足在港/空闲/港口字段",
          all(s.get("locationType") == "AT_PORT" and s.get("port") == "验收出发港"
              and s.get("idle") is True for s in idle_ships), True, body)

    # s_reborn 已在该时段占用 ship_id：同一时段再查时它必须从空闲移到 busyShips
    window_from = iso(depart_del)
    window_to = iso(depart_del + timedelta(minutes=30))
    st, body = admin.get_json(
        "/api/admin/ports/idle-ships?port=" + urllib.parse.quote("验收出发港")
        + "&departTime=" + window_from + "&arriveTime=" + window_to)
    check_status("按时段查询空闲船只 200", st, body, 200)
    groups = ((body.get("data") or {}).get("ports") or []) if isinstance(body, dict) else []
    busy_ids = [s.get("id") for s in ((groups[0] if groups else {}).get("busyShips") or [])]
    check("时段内已有班次的船不再空闲", ship_id in busy_ids, True, body)

    st, body = admin.get_json("/api/admin/ports/idle-ships?departTime=" + window_from)
    check_status("只传发船时间 400", st, body, 400)
    st, body = admin.get_json(
        "/api/admin/ports/idle-ships?departTime=" + window_from + "&arriveTime=" + window_from)
    check_status("到达时间不晚于发船时间 400", st, body, 400)
    # 7.7 航线票价标准（§8.8）：upsert / lookup / 校验 / 清除
    print("\n[9] 航线票价标准：基础价 + 航程附加费")
    st, body = admin.put(f"/api/admin/route-fares/{route_work}", {"basePrice": 100, "extraFee": 50})
    check_status("票价标准保存 200", st, body, 200)
    check("标准价 = 基础价 + 附加费",
          ((body.get("data") or {}).get("standardPrice") if isinstance(body, dict) else None), 150, body)
    st, body = admin.get_json(f"/api/admin/route-fares/{route_work}")
    check_status("票价标准查询 200", st, body, 200)
    check("查询标准价 150",
          ((body.get("data") or {}).get("standardPrice") if isinstance(body, dict) else None), 150, body)

    st, body = admin.put(f"/api/admin/route-fares/{route_work}", {"basePrice": 0, "extraFee": 0})
    check_status("基础价 0 返回 400", st, body, 400)
    st, body = admin.put(f"/api/admin/route-fares/{route_work}", {"basePrice": 100, "extraFee": -1})
    check_status("附加费负数返回 400", st, body, 400)
    st, body = admin.put(f"/api/admin/route-fares/{route_work}", {"basePrice": 60000000, "extraFee": 50000000})
    check_status("标准票价合计超八位整数上限返回 400", st, body, 400)
    st, body = admin.put("/api/admin/route-fares/999999", {"basePrice": 100, "extraFee": 0})
    check_status("不存在的航线保存返回 404", st, body, 404)

    st, body = admin.delete(f"/api/admin/route-fares/{route_work}")
    check_status("清除票价标准 200", st, body, 200)
    st, body = admin.get_json(f"/api/admin/route-fares/{route_work}")
    check_status("清除后查询 200", st, body, 200)
    check("清除后 data 为 null", (body.get("data") if isinstance(body, dict) else None), None, body)
    st, body = admin.delete(f"/api/admin/route-fares/{route_work}")
    check_status("重复清除返回 404", st, body, 404)

    # 7.8 三端实时航线图分权（§8.7.2 / §8.7.3）
    print("\n[10] 三端实时航线图分权：乘客 / 售票员 / 管理员权限与字段隔离")
    st, body = anon.get_json("/api/ports/map")
    check_status("未登录访问 /api/ports/map 401", st, body, 401)
    st, body = anon.get_json("/api/seller/ports/map")
    check_status("未登录访问 /api/seller/ports/map 401", st, body, 401)

    st, body = passenger.get_json("/api/ports/map")
    check_status("乘客访问 /api/ports/map 200", st, body, 200)
    p_map = (body.get("data") or {}) if isinstance(body, dict) else {}
    check("乘客地图 scope 为 PASSENGER", p_map.get("scope"), "PASSENGER", body)
    check("乘客地图不暴露 unlocated 字段", "unlocated" in p_map, False, body)
    check("乘客地图不含停运航线", all(r.get("status") == "正常" for r in (p_map.get("routes") or [])), True, body)

    st, body = passenger.get_json("/api/seller/ports/map")
    check_status("乘客访问 /api/seller/ports/map 被拒 403", st, body, 403)
    st, body = passenger.get_json("/api/admin/ports/idle-ships")
    check_status("乘客访问 /api/admin/ports/idle-ships 被拒 403", st, body, 403)

    st, body = seller.get_json("/api/seller/ports/map")
    check_status("售票员访问 /api/seller/ports/map 200", st, body, 200)
    s_map = (body.get("data") or {}) if isinstance(body, dict) else {}
    check("售票员地图 scope 为 SELLER", s_map.get("scope"), "SELLER", body)
    st, body = seller.get_json("/api/admin/ports/idle-ships")
    check_status("售票员访问 /api/admin/ports/idle-ships 被拒 403", st, body, 403)
    # 7.8 船级不可用座位（§8.3）：新建船舶带 blockedSeatNos，建班次继承，下单被拒
    print("\n[11] 船级不可用座位：建船带配置 → 班次座位继承 → 下单被拒")
    seat_ship_name = "验收座位船" + STAMP
    st, body = admin.post("/api/admin/ships", {
        "shipName": seat_ship_name,
        "homePort": "验收出发港",
        "totalSeats": 8,
        "shipType": "普通船",
        "description": "验证船级不可用座位",
        "status": "正常",
        "blockedSeatNos": ["B2", "A1"],
    })
    check_status("带不可用座位的新增船舶 200", st, body, 200)
    check("新增船舶 blockedSeatNos 按座号返回",
          ((body.get("data") or {}).get("blockedSeatNos") if isinstance(body, dict) else None),
          ["A1", "B2"], body)
    seat_ship_id = (body.get("data") or {}).get("id") if isinstance(body, dict) else None

    seat_depart = datetime.combine(today + timedelta(days=80), dtime(9, 0))
    st, body = create_schedule(admin, route_work, seat_ship_id, seat_depart, 88)
    check_status("带不可用座位的班次创建 200", st, body, 200)
    s_seat = (body.get("data") or {}).get("id") if isinstance(body, dict) else None
    if isinstance(s_seat, int):
        seat_row = admin_schedule(admin, s_seat)
        states = {s.get("seatNo"): s.get("state") for s in seat_row.get("seats", [])}
        check("班次座位数仍为 8", len(seat_row.get("seats", [])), 8, body)
        check("船级不可用座位 A1 继承为不可用", states.get("A1"), "不可用", seat_row)
        check("船级不可用座位 B2 继承为不可用", states.get("B2"), "不可用", seat_row)
        check("未配置座位 A2 仍可选", states.get("A2"), "可选", seat_row)
        check("班次余票扣除不可用座位", seat_row.get("remainingSeats"), 6, seat_row)

        st, body = admin.post(f"/api/admin/schedules/{s_seat}/publish")
        check_status("带不可用座位的班次发布 200", st, body, 200)
        st, body = passenger.post("/api/orders", {
            "scheduleId": s_seat,
            "seats": [{
                "seatNo": "A1",
                "passengerName": "验证不可用座乘客",
                "idCard": next_id_card(),
                "phone": next_phone(),
            }],
        })
        check_status("不可用座位下单 409", st, body, 409)
        check_msg("不可用座位下单提示", body, "座位不可用")

        st, body = admin.post(f"/api/admin/schedules/{s_seat}/cancel")
        check_status("清理带不可用座位的班次（取消）200", st, body, 200)
        st, body = admin.delete(f"/api/admin/schedules/{s_seat}")
        check_status("清理带不可用座位的班次（删除）200", st, body, 200)
    else:
        failures.append("带不可用座位的班次没有返回 id")
    if isinstance(seat_ship_id, int):
        st, body = admin.delete(f"/api/admin/ships/{seat_ship_id}")
        check_status("清理带不可用座位的船舶 200", st, body, 200)

    return 0 if not failures else 1


# ------------------------------- 结果汇总 -------------------------------
def report(main_code):
    """统一的结果段：断言失败 + 收尾清理失败都写清楚，任一非空则最终退出码 1。

    结果段放在 cleanup() 之后打印，这样「清理失败 N 项」能进最终输出与退出码。
    """
    print("\n=== 结果 ===")
    if failures:
        print("失败 %d 项:" % len(failures))
        for name in failures:
            print("  -", name)
    else:
        print("断言失败 0 项")
    if cleanup_failures:
        print("清理失败 %d 项:" % len(cleanup_failures))
        for name in cleanup_failures:
            print("  -", name)
    else:
        print("清理失败 0 项（收尾清理成功）")
    if failures or cleanup_failures:
        return 1
    if main_code != 0:
        print("主流程提前退出（退出码 %s），详见上面的中止信息" % main_code)
        return 1
    print("全部通过")
    return 0


if __name__ == "__main__":
    code = 1
    try:
        code = main()
    except SystemExit as e:
        # 主流程提前中止（如登录失败）：收尾仍要执行，结果段仍要打印。
        print("\n[中止] %s" % (e.code,))
        code = 1
    finally:
        cleanup()
    raise SystemExit(report(code))
