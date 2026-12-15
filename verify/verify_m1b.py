"""模块一 B 端到端验收：用户管理、个人中心、改密和会话失效。"""

import atexit
import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

try:
    sys.stdout.reconfigure(encoding="utf-8")
except Exception:
    pass

BASE = os.environ.get("FERRY_BASE", "http://127.0.0.1:8089").rstrip("/")
STAMP = str(int(time.time() * 1000))[-9:]
PASSWORD = "Pass123456"
NEW_PASSWORD = "NewPass123456"
ADMIN_PASSWORD = "admin123"
SELLER_PASSWORD = "seller123"
PASSENGER_PASSWORD = "123456"

failures = []
checks = 0


def check(label, actual, expected):
    global checks
    checks += 1
    ok = actual == expected
    print(("  PASS " if ok else "  FAIL ") + label + f"  (got {actual!r}, want {expected!r})")
    if not ok:
        failures.append(label)
    return ok


def check_true(label, value, detail=""):
    global checks
    checks += 1
    ok = bool(value)
    print(("  PASS " if ok else "  FAIL ") + label + (f"  ({detail})" if detail and not ok else ""))
    if not ok:
        failures.append(label)
    return ok


def contains_key(value, key):
    if isinstance(value, dict):
        return key in value or any(contains_key(v, key) for v in value.values())
    if isinstance(value, list):
        return any(contains_key(v, key) for v in value)
    return False


class Client:
    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def cookie(self, name):
        for cookie in self.jar:
            if cookie.name == name:
                return cookie
        return None

    def copy_cookie_from(self, other, name):
        cookie = other.cookie(name)
        if cookie is not None:
            self.jar.set_cookie(cookie)
        return cookie is not None

    def seed_csrf(self):
        return self.get("/api/auth/csrf")

    def request(self, method, path, payload=None, with_csrf=True):
        data = None
        if payload is not None:
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        request = urllib.request.Request(BASE + path, data=data, method=method)
        if payload is not None:
            request.add_header("Content-Type", "application/json;charset=UTF-8")
        if method != "GET" and with_csrf:
            token = self.cookie("XSRF-TOKEN")
            if token is not None:
                request.add_header("X-XSRF-TOKEN", token.value)
        try:
            response = self.opener.open(request)
            raw = response.read().decode("utf-8", "replace")
            body = json.loads(raw) if raw else None
            return response.status, body
        except urllib.error.HTTPError as error:
            raw = error.read().decode("utf-8", "replace")
            try:
                body = json.loads(raw) if raw else None
            except json.JSONDecodeError:
                body = raw
            return error.code, body

    def get(self, path):
        return self.request("GET", path)

    def post(self, path, payload=None, with_csrf=True):
        return self.request("POST", path, payload if payload is not None else {}, with_csrf)

    def put(self, path, payload):
        return self.request("PUT", path, payload)

    def patch(self, path, payload):
        return self.request("PATCH", path, payload)


def login(username, password, remember="missing"):
    client = Client()
    client.seed_csrf()
    payload = {"username": username, "password": password}
    if remember != "missing":
        payload["rememberMe"] = remember
    status, body = client.post("/api/auth/login", payload)
    return client, status, body


def make_id_card(body17):
    weights = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
    codes = "10X98765432"
    if len(body17) != 17 or not body17.isdigit():
        raise ValueError("body17 must contain 17 digits")
    total = sum(int(body17[i]) * weights[i] for i in range(17))
    return body17 + codes[total % 11]


def register(username, password=PASSWORD, name="验收乘客", phone=None, id_card=None):
    client = Client()
    client.seed_csrf()
    status, body = client.post("/api/auth/register", {
        "username": username,
        "password": password,
        "name": name,
        "phone": phone or ("138" + STAMP[-8:]),
        "idCard": id_card or make_id_card("44030119900101" + STAMP[-3:].rjust(3, "0")),
    })
    return client, status, body


def create_user(admin, username, role, name, password=PASSWORD):
    return admin.post("/api/admin/users", {
        "username": username,
        "password": password,
        "name": name,
        "phone": "138" + STAMP[-8:],
        "idCard": make_id_card("44030119900101" + STAMP[-3:].rjust(3, "0")),
        "role": role,
    })


def main():
    global checks
    failed_before = len(failures)
    admin, status, body = login("admin", ADMIN_PASSWORD)
    if status != 200:
        print(f"无法使用管理员种子账号登录，status={status}, body={body}")
        return 1

    created_users = [
        "m1bs" + STAMP,
        "m1ba" + STAMP,
        "m1ba2" + STAMP,
        "m1bs2" + STAMP,
        "m1bs3" + STAMP,
        "m1bp" + STAMP,
    ]

    def _cleanup_m1b_users():
        try:
            from m3_teardown import teardown_users
            teardown_users(created_users)
        except Exception as _exc:
            print("  [WARN] 清理 M1B 临时账号异常:", _exc)

    atexit.register(_cleanup_m1b_users)

    print("\n[0] CSRF 与权限矩阵")
    no_csrf = Client()
    no_csrf.seed_csrf()
    status, body = no_csrf.post("/api/auth/login",
                                {"username": "admin", "password": ADMIN_PASSWORD},
                                with_csrf=False)
    check("缺少 CSRF 的登录返回 403", status, 403)
    check("缺少 CSRF 的错误码", (body or {}).get("code"), "FORBIDDEN")

    anonymous = Client()
    passenger, status, _ = login("passenger1", PASSENGER_PASSWORD)
    check("乘客种子账号登录", status, 200)
    seller, status, _ = login("seller1", SELLER_PASSWORD)
    check("售票员种子账号登录", status, 200)

    status, body = anonymous.get("/api/admin/users")
    check("未登录访问管理员用户接口 401", status, 401)
    check("未登录错误码", (body or {}).get("code"), "NOT_LOGGED_IN")
    status, body = passenger.get("/api/admin/users")
    check("乘客访问管理员用户接口 403", status, 403)
    check("乘客错误码", (body or {}).get("code"), "FORBIDDEN")
    status, body = seller.get("/api/admin/users")
    check("售票员访问管理员用户接口 403", status, 403)
    status, body = admin.get("/api/admin/users?page=1&size=10")
    check("管理员访问用户列表 200", status, 200)

    print("\n[1] 分页、搜索、筛选与输入边界")
    status, body = admin.get("/api/admin/users?page=1&size=1")
    page = (body or {}).get("data") or {}
    check("PageView 字段集合", set(page.keys()), {"total", "page", "size", "items"})
    check("PageView.page", page.get("page"), 1)
    check("PageView.size", page.get("size"), 1)
    check("数据库分页每页 1 条", len(page.get("items") or []), 1)
    check_true("PageView.total 覆盖种子用户", (page.get("total") or 0) >= 3)
    status, body = admin.get("/api/admin/users?page=0&size=10")
    check("page=0 返回 400", status, 400)
    check("page=0 错误码", (body or {}).get("code"), "VALIDATION_ERROR")
    status, body = admin.get("/api/admin/users?page=1&size=101")
    check("size=101 返回 400", status, 400)
    check("size=101 错误码", (body or {}).get("code"), "VALIDATION_ERROR")

    seller_name = "M1B员工" + STAMP
    seller_username = "m1bs" + STAMP
    admin_username = "m1ba" + STAMP
    admin2_username = "m1ba2" + STAMP
    seller2_username = "m1bs2" + STAMP
    seller3_username = "m1bs3" + STAMP
    passenger_username = "m1bp" + STAMP
    short_username = "m1b4" + STAMP

    status, body = create_user(admin, seller_username, "SELLER", seller_name)
    check("创建 SELLER 200", status, 200)
    seller_id = ((body or {}).get("data") or {}).get("id")
    check_true("创建用户返回 id", isinstance(seller_id, int))
    check("创建后角色", ((body or {}).get("data") or {}).get("role"), "SELLER")
    check("创建后状态", ((body or {}).get("data") or {}).get("status"), "ACTIVE")
    check_true("创建响应不返回 password", not contains_key(body, "password"))
    check_true("创建响应不返回密码哈希字段", not contains_key(body, "passwordHash"))

    status, body = create_user(admin, seller_username, "SELLER", "重复用户")
    check("重复用户名返回 409", status, 409)
    check("重复用户名错误码", (body or {}).get("code"), "USERNAME_EXISTS")
    status, body = create_user(admin, "m1bpass" + STAMP, "PASSENGER", "乘客员工")
    check("创建 PASSENGER 返回 400", status, 400)
    check("非法员工角色错误码", (body or {}).get("code"), "VALIDATION_ERROR")
    status, body = create_user(admin, "m1bbytes" + STAMP, "SELLER", "多字节密码", "中" * 25)
    check("25 个中文字符密码返回 400", status, 400)
    check("多字节密码错误码", (body or {}).get("code"), "VALIDATION_ERROR")
    status, body = admin.post("/api/admin/users", {
        "username": "m1btrim" + STAMP,
        "password": PASSWORD,
        "name": "身份证边界",
        "phone": "138" + STAMP[-8:],
        "idCard": "44030119900101001 ",
        "role": "SELLER",
    })
    check("身份证号尾随空格返回 400", status, 400)
    check("身份证号错误码", (body or {}).get("code"), "VALIDATION_ERROR")

    query = urllib.parse.urlencode({"username": seller_username, "page": 1, "size": 10})
    status, body = admin.get("/api/admin/users?" + query)
    data = (body or {}).get("data") or {}
    check("用户名子串搜索命中 1 条", len(data.get("items") or []), 1)
    check("搜索命中目标用户", ((data.get("items") or [{}])[0]).get("username"), seller_username)
    query = urllib.parse.urlencode({"name": seller_name, "page": 1, "size": 10})
    status, body = admin.get("/api/admin/users?" + query)
    data = (body or {}).get("data") or {}
    check("姓名子串搜索命中 1 条", len(data.get("items") or []), 1)
    check("姓名搜索命中目标用户", ((data.get("items") or [{}])[0]).get("name"), seller_name)
    status, body = admin.get("/api/admin/users?role=SELLER&page=1&size=100")
    data = (body or {}).get("data") or {}
    items = data.get("items") or []
    check_true("角色筛选非空", bool(items))
    check("角色筛选全部为 SELLER", all(item.get("role") == "SELLER" for item in items), True)
    check_true("用户列表包含 idCard", all("idCard" in item for item in items))
    check_true("用户列表不返回 password", not contains_key(body, "password"))

    print("\n[2] 管理员编辑、创建管理员、最后管理员保护")
    status, body = admin.patch(f"/api/admin/users/{seller_id}", {
        "name": "新" + seller_name,
        "phone": "139" + STAMP[-8:],
        "idCard": make_id_card("44030119900101" + STAMP[-3:].rjust(3, "0")),
        "role": "SELLER",
    })
    check("编辑允许字段 200", status, 200)
    updated = (body or {}).get("data") or {}
    check("编辑后的姓名", updated.get("name"), "新" + seller_name)
    check("编辑后的角色", updated.get("role"), "SELLER")
    check_true("编辑不返回 password", not contains_key(body, "password"))

    for field, value, label in (
        ("username", "another-name", "username"),
        ("password", "123456", "password"),
        ("status", "DISABLED", "status"),
    ):
        status, body = admin.patch(f"/api/admin/users/{seller_id}", {field: value})
        check(f"编辑接口拒绝 {label} 字段 400", status, 400)
        check(f"编辑接口 {label} 错误码", (body or {}).get("code"), "VALIDATION_ERROR")

    status, body = create_user(admin, admin_username, "ADMIN", "临时管理员一")
    check("创建 ADMIN 200", status, 200)
    admin1_id = ((body or {}).get("data") or {}).get("id")
    status, body = create_user(admin, admin2_username, "ADMIN", "临时管理员二")
    check("创建第二个 ADMIN 200", status, 200)
    admin2_id = ((body or {}).get("data") or {}).get("id")

    status, body = admin.patch(f"/api/admin/users/{admin1_id}", {"role": "SELLER"})
    check("非最后管理员可降级 200", status, 200)
    admin2, status, _ = login(admin2_username, PASSWORD)
    check("第二个管理员可登录", status, 200)
    status, body = admin2.patch(f"/api/admin/users/{admin2_id}", {"role": "SELLER"})
    check("管理员可修改自己的角色 200", status, 200)
    status, body = admin2.get("/api/auth/current")
    check("管理员自降级后旧 Session 401", status, 401)
    check("自降级 Session 错误码", (body or {}).get("code"), "NOT_LOGGED_IN")

    status, body = admin.get("/api/admin/users?role=ADMIN&page=1&size=100")
    active_admins = [
        item for item in (((body or {}).get("data") or {}).get("items") or [])
        if item.get("status") == "ACTIVE"
    ]
    check("最后管理员前置条件：仅 1 名启用管理员", len(active_admins), 1)
    seed_admin_id = active_admins[0].get("id") if active_admins else None
    if seed_admin_id is not None:
        status, body = admin.patch(f"/api/admin/users/{seed_admin_id}/status", {"status": "DISABLED"})
        check("禁用最后管理员返回 409", status, 409)
        check("禁用最后管理员错误码", (body or {}).get("code"), "LAST_ADMIN")
        status, body = admin.patch(f"/api/admin/users/{seed_admin_id}", {"role": "SELLER"})
        check("降级最后管理员返回 409", status, 409)
        check("降级最后管理员错误码", (body or {}).get("code"), "LAST_ADMIN")

    print("\n[3] 密码重置、禁用/启用与旧会话失效")
    status, body = create_user(admin, seller2_username, "SELLER", "会话测试员工")
    seller2_id = ((body or {}).get("data") or {}).get("id")
    seller2, status, _ = login(seller2_username, PASSWORD, True)
    old_remember = seller2.cookie("FERRY_REMEMBER_ME")
    check_true("登录 rememberMe=true 设置 Remember Me Cookie", old_remember is not None)
    status, _ = seller2.get("/api/auth/current")
    check("重置前旧会话可用", status, 200)
    status, body = admin.put(f"/api/admin/users/{seller2_id}/password", {"newPassword": NEW_PASSWORD})
    check("管理员重置密码 200", status, 200)
    status, body = seller2.get("/api/auth/current")
    check("重置密码后旧 Session 401", status, 401)

    remember_only = Client()
    if old_remember is not None:
        remember_only.jar.set_cookie(old_remember)
    check_true("旧 Remember Me Cookie 已从保存快照恢复", remember_only.cookie("FERRY_REMEMBER_ME") is not None)
    status, body = remember_only.get("/api/auth/current")
    check("重置密码后旧 Remember Me 401", status, 401)

    _, status, _ = login(seller2_username, PASSWORD)
    check("重置后旧密码登录失败", status, 401)
    seller2_new, status, _ = login(seller2_username, NEW_PASSWORD)
    check("重置后新密码登录成功", status, 200)
    status, _ = seller2_new.get("/api/auth/current")
    check("新密码会话可用", status, 200)

    status, body = admin.patch(f"/api/admin/users/{seller2_id}/status", {"status": "DISABLED"})
    check("禁用用户 200", status, 200)
    status, body = seller2_new.get("/api/auth/current")
    check("禁用后旧 Session 401", status, 401)
    _, status, _ = login(seller2_username, NEW_PASSWORD)
    check("禁用用户不能登录 403", status, 403)
    status, body = admin.patch(f"/api/admin/users/{seller2_id}/status", {"status": "ACTIVE"})
    check("启用用户 200", status, 200)
    seller2_again, status, _ = login(seller2_username, NEW_PASSWORD)
    check("启用后可以登录", status, 200)
    status, body = admin.patch(f"/api/admin/users/{seller2_id}", {"role": "PASSENGER"})
    check("角色变更 200", status, 200)
    status, body = seller2_again.get("/api/auth/current")
    check("角色变更后旧 Session 401", status, 401)

    status, body = create_user(admin, seller3_username, "SELLER", "Remember 角色员工")
    seller3_id = ((body or {}).get("data") or {}).get("id")
    seller3, status, _ = login(seller3_username, PASSWORD, True)
    old_role_cookie = seller3.cookie("FERRY_REMEMBER_ME")
    check("角色变更 remembers 前置 Cookie", old_role_cookie is not None, True)
    status, _ = admin.patch(f"/api/admin/users/{seller3_id}", {"role": "ADMIN"})
    check("角色变更 remembers 设置 200", status, 200)
    role_remember_only = Client()
    if old_role_cookie is not None:
        role_remember_only.jar.set_cookie(old_role_cookie)
    status, body = role_remember_only.get("/api/auth/current")
    check("角色变更后旧 Remember Me 401", status, 401)
    admin.patch(f"/api/admin/users/{seller3_id}", {"role": "SELLER"})

    status, _ = admin.patch(f"/api/admin/users/{seller2_id}/status", {"status": "DISABLED"})
    status, _ = admin.patch(f"/api/admin/users/{seller2_id}/status", {"status": "ACTIVE"})
    status, body = seller2_again.get("/api/auth/current")
    check("禁用后重新启用旧 Session 401", status, 401)

    print("\n[4] 注册边界、个人资料、本人改密与 Remember Me 行为")
    _, status, body = register("abc")
    check("3 字符用户名注册 400", status, 400)
    _, status, body = register("a" * 21)
    check("21 字符用户名注册 400", status, 400)
    passenger_client, status, body = register(passenger_username, name="个人中心乘客")
    check("4–20 字符用户名注册 200", status, 200)
    profile = (body or {}).get("data") or {}
    check_true("本人资料返回 idCard", bool(profile.get("idCard")))
    check_true("本人资料不返回 password", not contains_key(body, "password"))
    status, body = passenger_client.post("/api/auth/login", {
        "username": passenger_username,
        "password": PASSWORD,
    })
    check("个人中心乘客登录成功", status, 200)

    status, body = passenger_client.patch("/api/auth/me", {
        "name": "新乘客姓名",
        "phone": "137" + STAMP[-8:],
    })
    check("本人修改姓名/手机号 200", status, 200)
    own = (body or {}).get("data") or {}
    check("本人资料姓名已更新", own.get("name"), "新乘客姓名")
    check_true("本人资料仍返回 idCard", bool(own.get("idCard")))
    status, body = passenger_client.patch("/api/auth/me", {"role": "ADMIN"})
    check("本人资料接口拒绝 role 400", status, 400)
    check("本人资料非法字段错误码", (body or {}).get("code"), "VALIDATION_ERROR")

    status, body = passenger_client.put("/api/auth/password", {
        "oldPassword": "wrong-old",
        "newPassword": NEW_PASSWORD,
    })
    check("原密码错误 400", status, 400)
    check("原密码错误码", (body or {}).get("code"), "OLD_PASSWORD_INCORRECT")
    status, body = passenger_client.put("/api/auth/password", {
        "oldPassword": PASSWORD,
        "newPassword": NEW_PASSWORD,
    })
    check("本人改密 200", status, 200)
    status, _ = passenger_client.get("/api/auth/current")
    check("本人改密后当前 Session 保持有效", status, 200)
    _, status, _ = login(passenger_username, PASSWORD)
    check("本人改密后旧密码登录失败", status, 401)
    passenger_new, status, _ = login(passenger_username, NEW_PASSWORD)
    check("本人改密后新密码登录成功", status, 200)

    for label, payload in (
        ("缺失", {"username": "seller1", "password": SELLER_PASSWORD}),
        ("null", {"username": "seller1", "password": SELLER_PASSWORD, "rememberMe": None}),
        ("false", {"username": "seller1", "password": SELLER_PASSWORD, "rememberMe": False}),
    ):
        remember_client = Client()
        remember_client.seed_csrf()
        status, body = remember_client.post("/api/auth/login", payload)
        check(f"rememberMe {label} 登录成功", status, 200)
        check_true(f"rememberMe {label} 不设置 Remember Me", remember_client.cookie("FERRY_REMEMBER_ME") is None)

    remember_client, status, _ = login("seller1", SELLER_PASSWORD, True)
    cookie = remember_client.cookie("FERRY_REMEMBER_ME")
    check_true("rememberMe true 设置 Remember Me", cookie is not None)
    if cookie is not None:
        check_true("Remember Me 过期时间约为 7 天",
                   cookie.expires is not None and 6 * 24 * 3600 < cookie.expires - time.time() <= 7 * 24 * 3600 + 120)
        check_true("Remember Me 为 HttpOnly", cookie.has_nonstandard_attr("HttpOnly"))
        check("Remember Me SameSite", cookie.get_nonstandard_attr("SameSite"), "Lax")
    status, _ = remember_client.post("/api/auth/logout", {})
    check("登出 200", status, 200)
    check_true("登出清理 Remember Me Cookie", remember_client.cookie("FERRY_REMEMBER_ME") is None)
    check_true("登出清理 CSRF Cookie", remember_client.cookie("XSRF-TOKEN") is None)

    status, _ = passenger_new.get("/api/auth/current")
    check("新密码会话最终可用", status, 200)
    check("最终无失败项", len(failures), failed_before)

    print(f"\n=== 结果 ===\n检查 {checks} 项，失败 {len(failures)} 项")
    if failures:
        for name in failures:
            print("  -", name)
        return 1
    print("全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
