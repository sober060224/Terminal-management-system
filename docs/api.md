# 轮渡码头客运管理系统 API 文档

**版本**: v0.1.1（M0–M5 全量实现，含三端实时航线态势图与航线票价标准）<br>
**基础路径**: `/api`  
**认证方式**: Session Cookie (Spring Security)

---

## 1. 统一响应体

所有接口返回 JSON 格式，结构如下：

```json
{
  "success": true,
  "message": "操作成功",
  "data": { ... },
  "code": null
}
```

### 字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `success` | boolean | 操作是否成功 |
| `message` | string | 操作消息 |
| `data` | object/array/null | 返回数据（失败时为 null） |
| `code` | string/null | 错误码；成功时为 null，失败时取值见第 2 节 |

前端按 `code` 分支处理，不要解析 `message` 文案。

### HTTP 状态码约定

| 状态码 | 含义 | 响应体 `success` |
|--------|------|------------------|
| 200 | 成功 | true |
| 400 | 请求参数错误 | false |
| 401 | 未登录或认证失败 | false |
| 403 | 无权限访问；鉴权失败的 `message` 为「当前角色没有执行该操作的权限」 | false |
| 404 | 资源不存在 | false |
| 409 | 业务冲突（如用户名已存在） | false |
| 500 | 服务器内部错误 | false |

---

## 2. 错误码表（M0/M1B）

| 错误码 | HTTP 状态码 | message 示例 |
|--------|-------------|--------------|
| `AUTH_FAILED` | 401 | "用户名或密码错误" |
| `NOT_LOGGED_IN` | 401 | "请先登录" |
| `FORBIDDEN` | 403 | "当前角色没有执行该操作的权限" |
| `USERNAME_EXISTS` | 409 | "用户名已存在" |
| `LAST_ADMIN` | 409 | "不能禁用或降级最后一名启用管理员" |
| `OLD_PASSWORD_INCORRECT` | 400 | "原密码错误" |
| `VALIDATION_ERROR` | 400 | "手机号格式不正确" |
| `NOT_FOUND` | 404 | "资源不存在" |
| `CONFLICT` | 409 | "数据冲突，请检查输入" |
| `SERVER_ERROR` | 500 | "服务器内部错误，请稍后重试" |

后端常量定义在 `backend/src/main/java/com/gdou/ferry/common/ErrorCodes.java`。

失败响应示例：

```json
{
  "success": false,
  "message": "用户名已存在",
  "data": null,
  "code": "USERNAME_EXISTS"
}
```

---

## 3. 认证接口（M0/M1B）

M0/M1B 包含下面 7 个认证接口。业务接口（航线/班次/售票/检票/统计）从 M1 起按模块往上加，
它们的路径前缀与所需角色已经是确定的：

| 路径前缀 | 允许的角色 | 当前实现 |
|----------|------------|---------|
| `/api/auth/**` | 公开（登录/注册/取令牌）或已登录（current/logout/me/password） | 已实现 |
| `/api/admin/**` | 仅 `ADMIN` | 用户管理（第 9 节）与模块二航线/船舶/班次（第 8 节）已实现；其他未实现路径通过角色过滤后返回 404 |
| `/api/seller/**` | `SELLER` 与 `ADMIN` | 模块三已有实现 |
| 其他 `/api/**` | 任何已登录用户 | 模块一/三已有实现 |

判定规则（`backend/.../config/SecurityConfig.java`）：先认证再按角色过滤（不满足 → 403
`FORBIDDEN`），最后落到控制器（没有对应处理方法 → 404）。因此未登录是 401，角色不符是 403；
通过角色过滤但无路由才是 404。

### 3.0 获取 CSRF Token

**请求**

```http
GET /api/auth/csrf
```

**成功响应** (200)

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "token": "6aaf0b8d-1c2e-4f3a-9b7d-2e5c8a41f0d3",
    "ready": true
  },
  "code": null
}
```

**作用**：Spring Security 的 CSRF 令牌是延迟加载的。客户端不先取一次，Cookie 里就不会有
`XSRF-TOKEN`，随后任何 POST 都会被 CSRF 过滤器拦成 403（`FORBIDDEN`）。

前端首屏或首次写操作前调用一次即可；后续 axios 会自动带上
`X-XSRF-TOKEN` 请求头。

---

### 3.1 用户注册

**请求**

```http
POST /api/auth/register
Content-Type: application/json
```

```json
{
  "username": "passenger1",
  "password": "123456",
  "name": "王乘客",
  "phone": "13800138000",
  "idCard": "440100199001010015"
}
```

**请求参数**

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `username` | string | 是 | 登录账号，唯一，4-20字符 |
| `password` | string | 是 | 密码，6-50字符 |
| `name` | string | 是 | 真实姓名 |
| `phone` | string | 是 | 手机号，11位，1开头且第二位为3-9 |
| `idCard` | string | 是 | 身份证号，18位，校验GB 11643校验位与合法公历出生日期，末位自动转大写 |

**成功响应** (200)

```json
{
  "success": true,
  "message": "注册成功",
  "data": {
    "id": 6,
    "username": "passenger1",
    "role": "PASSENGER",
    "name": "王乘客",
    "phone": "13800138000",
    "idCard": "440100199001010015",
    "status": "ACTIVE",
    "createTime": "2026-11-20T21:18:25"
  },
  "code": null
}
```

**失败响应**

- 用户名已存在 (409):
```json
{
  "success": false,
  "message": "用户名已存在",
  "data": null,
  "code": "USERNAME_EXISTS"
}
```

- 参数校验失败 (400):
```json
{
  "success": false,
  "message": "手机号格式不正确",
  "data": null,
  "code": "VALIDATION_ERROR"
}
```

---

### 3.2 用户登录

**请求**

```http
POST /api/auth/login
Content-Type: application/json
```

```json
{
  "username": "admin",
  "password": "admin123",
  "rememberMe": true
}
```

**请求参数**

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `username` | string | 是 | 登录账号，4-20字符 |
| `password` | string | 是 | 密码 |
| `rememberMe` | boolean | 否 | 是否记住登录，默认 `false`；为 `true` 时签发 7 天 Remember Me Cookie |

**成功响应** (200)

```json
{
  "success": true,
  "message": "登录成功",
  "data": {
    "id": 1,
    "username": "admin",
    "role": "ADMIN",
    "name": "系统管理员",
    "phone": "13900139000",
    "idCard": "44010019900101100X",
    "status": "ACTIVE",
    "createTime": "2026-11-20T21:18:25"
  },
  "code": null
}
```

响应头会设置 `Set-Cookie: JSESSIONID=...; Path=/; HttpOnly; SameSite=Lax`。
当 `rememberMe=true` 时，还会设置 `FERRY_REMEMBER_ME` Cookie，有效期为 7 天；该 Cookie 使用 `FERRY_REMEMBER_ME_KEY` 签名，密码变化后旧 Cookie 及旧 Session 在下一次请求时失效。

**失败响应**

- 用户名或密码错误 (401):
```json
{
  "success": false,
  "message": "用户名或密码错误",
  "data": null,
  "code": "AUTH_FAILED"
}
```

- 账号不可登录 (403，仅在密码校验通过后返回，避免无密码枚举；`DISABLED` 返回 `账号已被禁用`，`PENDING` 返回 `账号待审核，暂不可登录`，`REJECTED` 返回 `账号审核未通过，无法登录`):
```json
{
  "success": false,
  "message": "账号已被禁用",
  "data": null,
  "code": "FORBIDDEN"
}
```

- 认证服务暂时不可用 (500):
```json
{
  "success": false,
  "message": "认证服务暂时不可用，请稍后重试",
  "data": null,
  "code": "SERVER_ERROR"
}
```

---

### 3.3 获取当前登录用户信息

**请求**

```http
GET /api/auth/current
Cookie: JSESSIONID=...
```

**成功响应** (200)

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "id": 1,
    "username": "admin",
    "role": "ADMIN",
    "name": "系统管理员",
    "phone": "13900139000",
    "idCard": "44010019900101100X",
    "status": "ACTIVE",
    "createTime": "2026-11-20T21:18:25"
  },
  "code": null
}
```

**失败响应**

- 未登录 (401):
```json
{
  "success": false,
  "message": "请先登录",
  "data": null,
  "code": "NOT_LOGGED_IN"
}
```

---

### 3.4 用户登出

**请求**

```http
POST /api/auth/logout
Cookie: JSESSIONID=...
```

**成功响应** (200)

```json
{
  "success": true,
  "message": "登出成功",
  "data": null,
  "code": null
}
```

响应会清除 Session、`JSESSIONID`、`XSRF-TOKEN` 和 `FERRY_REMEMBER_ME` Cookie。

---

### 3.5 修改本人资料

**请求**

```http
PATCH /api/auth/me
Content-Type: application/json
Cookie: JSESSIONID=...
```

```json
{
  "name": "新姓名",
  "phone": "13800000000"
}
```

本人只能修改 `name` 和 `phone`。请求中出现非 `null` 的 `username`、`role`、`idCard`、`status` 或 `password` 时返回 400 `VALIDATION_ERROR`；用户名、角色、身份证号和状态不因该接口改变。

**成功响应** (200)：返回更新后的本人资料，字段同 `GET /api/auth/current`。

---

### 3.6 修改本人密码

**请求**

```http
PUT /api/auth/password
Content-Type: application/json
Cookie: JSESSIONID=...
```

```json
{
  "oldPassword": "旧密码",
  "newPassword": "新密码"
}
```

**成功响应** (200)

```json
{
  "success": true,
  "message": "密码修改成功",
  "data": null,
  "code": null
}
```

原密码错误时返回 400 `OLD_PASSWORD_INCORRECT`。修改成功后旧密码立即失效；当前 Session 保持有效，响应同时清除当前浏览器的 `FERRY_REMEMBER_ME` Cookie（如需自动登录请重新勾选登录），其他旧 Session 和旧 Remember Me 凭据在下一次请求时失效。

---

## 4. 数据模型（M0/M1B 用户信息）

### UserDTO

用户信息返回对象；`password` 永不返回。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | number | 用户ID |
| `username` | string | 登录账号 |
| `role` | string | 角色：`ADMIN` / `SELLER` / `PASSENGER` |
| `name` | string | 真实姓名 |
| `idCard` | string | 身份证号；本人资料和管理员用户列表可见，其他场景不返回 |
| `phone` | string | 手机号 |
| `status` | string | 状态：`ACTIVE` / `DISABLED` / `PENDING` / `REJECTED` |
| `createTime` | string | 注册时间，`yyyy-MM-ddTHH:mm:ss`（本地时区 `Asia/Shanghai`，秒级，无小数位） |

**注意**: `password` 永远不出现在响应中；`idCard` 仅在本人资料（注册、登录、current、本人资料修改）和管理员用户列表/用户编辑响应中返回，不向普通用户或售票员公开他人身份证号。

---

## 5. CSRF 防护

- Spring Security 默认启用 CSRF 保护
- **先调 `GET /api/auth/csrf`**：该调用负责把 `XSRF-TOKEN` Cookie 种到浏览器上（Cookie 非 HttpOnly，前端 JS 可读）
- 前端从 Cookie `XSRF-TOKEN` 读取 token，在请求头 `X-XSRF-TOKEN` 中回传
- 所有 POST/PUT/DELETE 请求必须携带 CSRF token
- GET 请求不需要 CSRF token

**示例**（axios 自动处理）:

```javascript
axios.defaults.withCredentials = true;
axios.defaults.xsrfCookieName = 'XSRF-TOKEN';
axios.defaults.xsrfHeaderName = 'X-XSRF-TOKEN';
```

### 5.1 令牌生命周期（登出会让令牌失效）

`POST /api/auth/logout` 会清除 Session、`JSESSIONID`、`XSRF-TOKEN` 和 `FERRY_REMEMBER_ME` Cookie，响应里不再有新的令牌。
因此**登出后不能再复用之前取到的令牌**：同一个 SPA 里「退出登录 → 换账号登录」时，前端
必须先重新 `GET /api/auth/csrf`，否则登录请求没有 `X-XSRF-TOKEN` 头，后端会回 403
`FORBIDDEN`（而不是 401 —— 这属于 CSRF 校验失败，不是认证失败）。

不需要手动判断场景：网络层只要保证「写操作前 Cookie 里没有 `XSRF-TOKEN` 就先取一次」即可，
前端实现见 `frontend/src/api/request.js` 的请求拦截器（只在请求进行中复用，完成后即作废）。

---

## 6. 前端路由约定（M0）

登录成功后，根据角色跳转：

| 角色 | 跳转路径 | 说明 |
|------|----------|------|
| `ADMIN` | `/admin/users` | 用户管理（`/admin` 重定向到此） |
| `SELLER` | `/seller/sell` | 代售开票（`/seller` 重定向到此） |
| `PASSENGER` | `/` | 乘客端首页 |

未登录访问受保护路由时，重定向到 `/login?redirect=原路径`。

---

## 7. 模块三：班次、座位与订单（M3）

> 口径约定（与 `docs/reference/GLOSSARY.md`、`docs/adr/0004` 一致）：
> - `ticket.refund_amount` = **实际退回给乘客的现金**。退票按档位算；改签补差价记 0，退差额记差额。
> - `orders.total_amount` = **该订单当前的实收/应收金额**。下单时写入票面合计（支付不改金额），退票时递减实退额，改签时加减差价（改为新票票面合计）。
> - 部分退票、改签窗口与手续费基准班次这三处与需求文档字面有出入，登记在 `docs/deviations.md`。
> - 改签是**多退少补**：差价 = 新班次票价 − 原票票价，同一接口内一次完成。
> - M3 主链路维护 `待支付 / 已支付 / 已退票 / 已取消`；`已检票 / 已完成` 属于模块四，但「有效票」口径（判据、查重、余票）已把它们算进去。
> - 权限前缀：`/api/seller/**` 需要 SELLER 或 ADMIN；其余 `/api/**` 只需登录。

### 7.1 班次查询

#### 7.1.1 售票中班次列表

```http
GET /api/schedules
```

不带查询参数，只返回 `status='售票中'` 且 `depart_time` 晚于当前时间（未发船）的班次，按发船时间升序。

**成功响应** (200)

```json
{
  "success": true,
  "message": "操作成功",
  "data": [
    {
      "id": 10,
      "routeId": 1,
      "shipId": 1,
      "departTime": "2026-11-24T08:00:00",
      "arriveTime": "2026-11-24T10:00:00",
      "price": 100.00,
      "totalSeats": 32,
      "routeName": "广州-香港",
      "startPort": "广州",
      "endPort": "香港",
      "durationMin": 120,
      "shipName": "海洋一号",
      "shipType": "高速船",
      "remainingSeats": 30
    }
  ],
  "code": null
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 班次 ID |
| `routeId` | number | 航线 ID，改签按它判断是否同航线 |
| `shipId` | number | 船 ID |
| `departTime` / `arriveTime` | string | ISO 本地时间（`Asia/Shanghai`） |
| `price` | number | 票价 |
| `totalSeats` | number | 总座位数 |
| `routeName` / `startPort` / `endPort` / `durationMin` | string / number | 航线信息与航程时长（分钟） |
| `shipName` / `shipType` | string | 船名与船型（`普通船`/`高速船`/`豪华船`） |
| `remainingSeats` | number | 余票 = `totalSeats` −（座位表已售 + 尚未到期的锁定），与 GLOSSARY「余票」同一口径 |

#### 7.1.2 班次详情

```http
GET /api/schedules/{id}
```

`data` 与 7.1.1 数组中的单个元素结构相同。班次不存在返回 404 `NOT_FOUND`（`班次不存在`）。

### 7.2 座位图

```http
GET /api/schedules/{id}/seats
```

**成功响应** (200)

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "scheduleId": 10,
    "seats": [
      { "seatId": 301, "seatNo": "A1", "state": "可选" },
      { "seatId": 302, "seatNo": "A2", "state": "锁定" },
      { "seatId": 303, "seatNo": "A3", "state": "已售" }
    ]
  },
  "code": null
}
```

`state` 取值只有 `可选` / `锁定` / `已售` / `不可用`，按 ADR-0003 惰性判断：船级不可用优先，其次票级已售，再其次 `seat.lock_until` 未过期算锁定，否则可选。不可用座位不能被下单、改签或恢复。`

没有单独的锁座/解锁接口：座位在下单时随订单一起锁定，锁定截止时间就是订单的 `expireAt`。

### 7.3 订单（乘客）

#### 7.3.1 下单

```http
POST /api/orders
Content-Type: application/json

{
  "scheduleId": 10,
  "seats": [
    { "seatNo": "A1", "passengerName": "张三", "idCard": "440100199001010015", "phone": "13800138000" }
  ]
}
```

- `seats` 至少 1 项、最多 5 项；座位号不能重复；同一订单内乘船人身份证号不能重复。
- 每个座位必须有 `phone`，11 位手机号，匹配 `^1[3-9]\d{9}$`；`idCard` 必须为 18 位且校验位合法。
- 班次必须未发船；已发船返回 409 `班次已发船，无法下单`。
- 下单即锁座，`expireAt` = 下单时间 + `ferry.order-pay-minutes`（默认 15 分钟）。
- 成功返回 200，`message` 为 `下单成功`，`data` 为订单视图（见 7.3.4，不含 `tickets`）。

#### 7.3.2 支付

```http
POST /api/orders/{id}/pay
```

无请求体。待支付 → 已支付；票转已支付、座位转已售、清空 `expireAt`。非待支付或已超时返回 409。

#### 7.3.3 取消

```http
POST /api/orders/{id}/cancel
```

仅待支付订单可取消；票置已取消、座位释放。

#### 7.3.4 我的订单

```http
GET /api/orders/mine?status=已支付&page=1&size=10
```

分页接口。`status` 可选（`待支付`/`已支付`/`已检票`/`已完成`/`已取消`/`已退票`，不传为全部），`page` 从 1 开始，`size` 取 1–100。每单带一张嵌套的票表，前端一次只渲染一页，必须分页。

**成功响应** (200)

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "total": 312,
    "page": 1,
    "size": 10,
    "items": [
    {
      "id": 501,
      "scheduleId": 10,
      "routeId": 1,
      "routeName": "广州-香港",
      "startPort": "广州港",
      "endPort": "香港港",
      "shipName": "粤港01",
      "passengerId": 4,
      "sellerId": null,
      "totalAmount": 100.00,
      "status": "已支付",
      "payTime": "2026-11-21T15:00:00",
      "expireAt": null,
      "createTime": "2026-11-21T14:58:00",
      "tickets": [
        {
          "id": 901,
          "orderId": 501,
          "scheduleId": 10,
          "seatId": 301,
          "seatNo": "A1",
          "passengerName": "张三",
          "idCard": "440100199001010015",
          "phone": "13800138000",
          "price": 100.00,
          "status": "已支付",
          "refundAmount": null,
          "refundReason": null,
          "refundTime": null,
          "changedFromTicketId": null,
          "changedAt": null,
          "departTime": "2026-11-24T08:00:00"
        }
      ]
    }
    ]
  },
  "code": null
}
```

订单视图字段：`id`、`scheduleId`、`routeId`、`routeName`、`startPort`、`endPort`、`shipName`、`passengerId`、`sellerId`、`totalAmount`、`status`、`payTime`、`expireAt`、`createTime`、`tickets[]`。

票视图字段：`id`、`orderId`、`scheduleId`、`seatId`、`seatNo`、`passengerName`、`idCard`、`phone`、`price`、`status`、`refundAmount`、`refundReason`、`refundTime`、`changedFromTicketId`、`changedAt`、`departTime`（该票所属班次的发船时间，改签后的票是目标班次的时间；前端据此隐藏已发船的退改签按钮、给距发船不足或等于 1 小时的票置灰）、`routeName`、`shipName`（只有订单详情接口会填：按该票自己的班次取的航线名与船名）。

#### 7.3.5 订单详情

```http
GET /api/orders/{id}
```

权限与订单一致：乘车人本人、经手售票员、管理员可看。比列表多返回班次与航线信息，方便页面直接展示。

**成功响应** (200)

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "id": 501,
    "scheduleId": 10,
    "routeId": 1,
    "passengerId": 4,
    "sellerId": null,
    "totalAmount": 100.00,
    "status": "已支付",
    "payTime": "2026-11-21T15:00:00",
    "expireAt": null,
    "createTime": "2026-11-21T14:58:00",
    "routeName": "广州-香港",
    "startPort": "广州",
    "endPort": "香港",
    "shipName": "海洋一号",
    "departTime": "2026-11-24T08:00:00",
    "arriveTime": "2026-11-24T10:00:00",
    "tickets": [
      {
        "id": 901,
        "orderId": 501,
        "scheduleId": 10,
        "seatId": 301,
        "seatNo": "A1",
        "passengerName": "张三",
        "idCard": "440100199001010015",
        "phone": "13800138000",
        "price": 100.00,
        "status": "已支付",
        "refundAmount": null,
        "refundReason": null,
        "refundTime": null,
        "changedFromTicketId": null,
        "changedAt": null,
        "departTime": "2026-11-24T08:00:00"
      }
    ]
  },
  "code": null
}
```

订单不存在返回 404 `订单不存在`。

### 7.4 退票与改签

#### 7.4.1 退票（按单张票）

```http
POST /api/tickets/{id}/refund
Content-Type: application/json

{ "reason": "行程变更" }
```

请求体可选。`reason` 合法值只有 `行程变更`、`重复购票`、`误购`、`其他`，写入 `ticket.refund_reason`；不传或传空默认 `乘客退票`，非法值返回 400 `退票原因不合法：xxx`。售票员代退接口 `/api/seller/orders/tickets/{id}/refund` 同口径。

按距发船时间分三档：

| 距发船 | 实退金额 `refund_amount` |
|---|---|
| 超过 2 小时 | 票面全额 |
| 不足或等于 2 小时 | 票面 × 80%（扣 20% 手续费） |
| 已发船 | 拒绝，409 `发船后不能退票`，不落流水 |

效果：票 → `已退票`（`refund_amount` = 实退现金，`refund_reason` = 请求里的 `reason`，缺省 `乘客退票`），座位释放，`orders.total_amount` 递减实退额；这张单再没有有效票（`已支付`/`已检票`/`已完成`） 的票时订单 → `已退票`（判据是有效票计数，不是金额归零），否则保持 `已支付`。成功返回 200，`message` 为 `退票成功`，`data` 为票视图。

#### 7.4.2 改签（按单张票，多退少补，限同航线）

```http
POST /api/tickets/{id}/rebook
Content-Type: application/json

{ "targetScheduleId": 13, "targetSeatId": 77 }
```

- 仅已支付票、且所属订单为已支付。
- 改签窗口：**原班次与目标班次**的 `depart_time` 都必须在当前时刻 1 小时之后（两个都满足）；只要满足，改到更早的班次也允许。
- 目标班次必须售票中，且与原班次 `routeId` 相同。
- 目标座位必须属于目标班次，且当前可选。
- 同一乘船人不能在目标班次已有有效票（一人一票，口径见 GLOSSARY「有效票」）。
- 差价 = 新票价 − 原票价。原票 → `已退票`（`refund_reason` = `改签`，`refund_amount` = 退差额时的差额，补差价时为 0），原座位释放；`orders.total_amount` 加上差价（补差价 +，退差额 −）。
- 目标座位置 `已售` 并挂到原订单；新票 `已支付`，`changed_from_ticket_id` 指回原票，`changed_at` 记改签时间。

成功返回 200，`message` 为 `改签成功`，`data` 为新票视图（`changedFromTicketId` 即原票 ID）。

### 7.5 售票员与管理员

代售订单的 `passenger_id` 与 `seller_id` 都挂售票员本人，真实乘船人姓名与身份证写在 `ticket` 表。管理员可直接调用同一组接口。

```http
GET  /api/seller/orders                         订单列表（售票员只看自己，管理员看全部）
POST /api/seller/orders                         代售下单，请求体同 7.3.1
POST /api/seller/orders/{id}/pay                代付
POST /api/seller/orders/{id}/cancel             代取消
POST /api/seller/orders/tickets/{ticketId}/refund   代退，口径同 7.4.1
POST /api/seller/orders/tickets/{ticketId}/rebook   代改签，口径同 7.4.2
```

`GET /api/seller/orders` 分页返回 `PageView`（`{ total, page, size, items }`，结构同 7.3.4），支持以下可选 query 参数，同时传时按 AND 组合：

| 参数 | 格式 | 说明 |
|---|---|---|
| `dateFrom` | `YYYY-MM-DD` | 下单日期下界（含） |
| `dateTo` | `YYYY-MM-DD` | 下单日期上界（含） |
| `scheduleId` | number | 只看某个班次（命中订单原始班次或任一张票的班次，改签过的单在目标班次下也查得到） |
| `passengerName` | string | 按乘船人姓名模糊匹配 |
| `status` | string | 订单状态，取值同 7.3.4 |
| `orderId` | number | 精确订单号，**跨经手人查询**（不看 `seller_id`） |
| `idCard` | string | 乘船人 18 位身份证号，**跨经手人查询**（按票的 `id_card` 匹配，一张单多位乘客也能命中） |
| `page` | number | 页码，从 1 开始，默认 1 |
| `size` | number | 每页条数，1–100，默认 10 |

`dateFrom`/`dateTo`/`scheduleId`/`passengerName` 四个筛选目前只有管理端「全部订单」页接了表单；`orderId`/`idCard` 供售票端「代售订单」页的查询框使用——窗口代退/代改签要能定位乘客自己在线上买的票。只传 `orderId` 或 `idCard` 时不受 `seller_id` 限制；两者都不传才是「售票员只看自己经手的」。这两个参数查到的结果仍在内存里分页，其余组合直接由数据库分页。

### 7.6 前端页面与路由

hash 路由。同一份「订单 + 票」列表组件按角色挂在不同布局下：

| 角色 | 路径 | 页面文件 |
|---|---|---|
| 乘客 | `/` | `views/passenger/ScheduleSearch.vue` 查询班次 |
| 乘客 | `/schedule/:id` | `views/passenger/SeatSelect.vue` 选座下单 |
| 乘客 | `/my-orders` | `views/passenger/MyOrders.vue` 我的船票（退票 / 改签） |
| 售票员 | `/seller/sell` | `views/seller/SellerSell.vue` 代售开票 |
| 售票员 | `/seller/orders` | `views/seller/SellerOrders.vue` 代售订单（代付 / 代退 / 代改签） |
| 管理员 | `/admin/orders` | `views/admin/AdminOrders.vue` 全部订单 |

复用组件：`components/SeatMap.vue`（座位图）、`components/OrderList.vue`（订单与票表格 + 退改入口）、`components/RebookDialog.vue`（改签选目标班次与座位）。

### 7.7 错误码与典型文案

| 错误码 | HTTP 状态码 | 典型 message |
|---|---|---|
| `CONFLICT` | 409 | 班次不在售票中，无法下单 / 班次已发船，无法下单 / 座位不可用 / 座位已被占用 / 座位已被他人锁定，请稍后重试 / 乘船人已购买本班次船票（一人一票） / 订单状态不允许支付 / 订单已超时，请重新下单 / 只有待支付订单可以取消 / 只有已支付的船票可以退票 / 只有已支付的船票可以改签 / 发船后不能退票 / 目标班次不在售票中 / 改签仅限同航线 / 改签需换班次，同班次换座请退票重买 / 目标座位已被占用，请换一个座位 / 距发船不足 1 小时，不能改签 / 目标班次距发船不足 1 小时，不能改签（这两条「不足 1 小时」文案在剩余时间 ≤ 60 分钟时返回，恰好剩 1 小时也拒绝） / 乘船人已购买目标班次船票（一人一票） / 订单金额异常，改签失败 |
| `NOT_FOUND` | 404 | 班次不存在 / 座位不存在：A1 / 船票不存在 / 订单不存在 / 原班次不存在 / 目标座位不存在 |
| `VALIDATION_ERROR` | 400 | 参数校验失败（`@Valid`，如身份证号必须为 18 位、手机号不合法、单订单超过 5 张票）/ 座位号重复：A1 / 同一订单内乘船人身份证号不能重复 / 目标座位与目标班次不匹配 / 退票原因不合法：xxx / 请求体不是合法 JSON / 请求参数格式不正确 |
| `FORBIDDEN` | 403 | 只能操作自己的订单 |

## 8. 模块二：航线与班次管理（M2）

> 对应需求 `docs/reference/数据库实践-需求.html` 模块二（2.2 功能1–4、2.3 业务规则、2.4 状态流转）。
> 全部接口前缀 `/api/admin/**`，**仅 `ADMIN`** 可访问；其他角色 403，未登录 401。
> 座位图沿用第 7.2 节的 `GET /api/schedules/{id}/seats`（任何已登录用户可读），模块二不另开接口。

### 8.1 分页结构

列表接口统一返回公共分页类型 `PageView<T>`（与 §9.1 同一个 DTO，不另立一套）：

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "total": 12,
    "page": 1,
    "size": 10,
    "items": []
  },
  "code": null
}
```

| 参数 | 位置 | 默认 | 说明 |
|---|---|---|---|
| `page` | query | 1 | 页码，从 1 开始；小于 1 按 1 处理 |
| `size` | query | 10 | 每页条数，1–100；超出范围按默认值处理 |

`total` 是**满足筛选条件的总条数**，不是本页条数。
`page`/`size` 的归一化在后端统一做（`common/PageQuery`）：非法值不会变成 500，也不会放大查询量。

### 8.2 航线管理

#### 8.2.1 航线列表

```http
GET /api/admin/routes?page=1&size=10&name=&startPort=&endPort=
```

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `name` | string | 否 | 航线名称模糊匹配（含） |
| `startPort` | string | 否 | 出发港模糊匹配（含） |
| `endPort` | string | 否 | 到达港模糊匹配（含） |

`data.items` 元素结构（`RouteView`）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 航线 ID |
| `routeName` | string | 航线名称 |
| `startPort` / `endPort` | string | 出发港 / 到达港 |
| `durationMin` | number | 航程时长（分钟） |
| `description` | string/null | 航线描述（需求 2.2 功能1） |
| `status` | string | `正常` / `停运` |

#### 8.2.2 航线详情（含该航线班次）

```http
GET /api/admin/routes/{id}
```

`data` = `RouteView` + `schedules: AdminScheduleRowView[]`（该航线全部班次，按发船时间升序，**不分页**）。
`AdminScheduleRowView` 字段见 8.4.1。航线不存在返回 404 `航线不存在`。

#### 8.2.3 新增 / 编辑航线

```http
POST /api/admin/routes
PUT  /api/admin/routes/{id}
Content-Type: application/json

{
  "routeName": "广州-香港",
  "startPort": "广州港",
  "endPort": "香港港",
  "durationMin": 120,
  "description": "经珠江口南下",
  "status": "正常"
}
```

| 字段 | 必填 | 约束 |
|---|---|---|
| `routeName` | 是 | 1–100 字符，全局唯一 |
| `startPort` / `endPort` | 是 | 1–50 字符 |
| `durationMin` | 是 | 1–1440 的整数 |
| `description` | 否 | ≤200 字符 |
| `status` | 否 | `正常`（默认）/ `停运` |

成功返回 200，`message` 为 `新增航线成功` / `修改航线成功`，`data` 为 `RouteView`。

**业务守卫**

| 场景 | 状态码 | message / code |
|---|---|---|
| 名称重复（新增或改名撞已有） | 409 | `航线名称已存在` / `CONFLICT` |
| 该航线已有班次时修改 `durationMin` | 409 | `该航线已有班次，不能修改航程时长` / `CONFLICT` |
| 航线不存在（PUT） | 404 | `航线不存在` / `NOT_FOUND` |
| 参数不合法 | 400 | 字段级中文提示 / `VALIDATION_ERROR` |

#### 8.2.4 删除航线

```http
DELETE /api/admin/routes/{id}
```

成功返回 200，`message` 为 `删除航线成功`，`data` 为 `null`。

| 场景 | 状态码 | message |
|---|---|---|
| 该航线有 `待发布` / `售票中` 班次 | 409 | `该航线还有未完成班次，不能删除` |
| 该航线只有历史班次（已发船/已完成/已取消） | 409 | `该航线已有历史班次，请改为停运` |
| 无任何班次 | 200 | 逻辑删除（`deleted` 置为该行 id，记录保留） |
| 航线不存在 / 已删除 | 404 | `航线不存在` |

**逻辑删除**（需求 2.2 功能1）：`route` 表有 `deleted BIGINT NOT NULL DEFAULT 0`，
删除只把它写成该行 id，不做 `DELETE`。之后列表、详情、按航线的班次查询与删除守卫都看不到这条记录；
唯一键 `uk_route_name (route_name, deleted)` 保证同名航线可以重新创建（PR #11 审阅 P1-1）。

### 8.3 船舶管理

#### 8.3.1 船舶列表

```http
GET /api/admin/ships?page=1&size=10&name=
```

`name` 为船名模糊匹配（含）。`data.items` 元素结构（`ShipView`）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 船舶 ID |
| `shipName` | string | 船名，全局唯一 |
| `homePort` | string | 定位港（新建船舶必填，≤50 字符）；无有效班次时按它显示位置 |
| `totalSeats` | number | 总座位数（1–500） |
| `shipType` | string | `普通船` / `高速船` / `豪华船` |
| `description` | string/null | 描述（需求 2.2 功能2） |
| `status` | string | `正常` / `维修` / `停用` |
| `blockedSeatNos` | string[] | 船级不可用座位号列表（按座号顺序） |

#### 8.3.2 船舶详情 / 新增 / 编辑 / 删除

```http
GET    /api/admin/ships/{id}
POST   /api/admin/ships
PUT    /api/admin/ships/{id}
DELETE /api/admin/ships/{id}
```

请求体：

```json
{
  "shipName": "粤港01",
  "homePort": "广州港",
  "totalSeats": 120,
  "shipType": "高速船",
  "description": "双体高速客轮",
  "status": "正常",
  "blockedSeatNos": ["A1", "B2"]
}
```

`homePort` 为定位港（新建船舶时填写当前所在港口），`POST` 与 `PUT` 都必填；编辑已有班次的船舶时仍可修改定位港，不影响历史班次的到达港。

`blockedSeatNos` 为可选的船级不可用座位号列表，只接受 `^[A-Z]{1,2}[1-4]$` 且不能重复、不能超出总座位数；不传表示新建时为空、编辑时保持原配置。新建班次生成的座位会按它把对应座号置为 `不可用`；编辑船舶时会把尚未发船（`待发布`/`售票中`）班次的对应座位同步，若该座位已售或被锁定则返回 409 `存在已售或被锁定的座位，不能设为不可用`。

成功 `message` 分别为 `新增船舶成功` / `修改船舶成功` / `删除船舶成功`。

| 场景 | 状态码 | message |
|---|---|---|
| 船名重复 | 409 | `船舶名称已存在` |
| 该船已有班次时修改 `totalSeats` | 409 | `该船舶已有班次，不能修改总座位数` |
| 删除：有 `待发布` / `售票中` 班次 | 409 | `该船舶还有未完成班次，不能删除` |
| 删除：只有历史班次 | 409 | `该船舶已有历史班次，请将状态改为停用` |
| 删除：无任何班次 | 200 | 逻辑删除（`deleted` 置为该行 id；`uk_ship_name (ship_name, deleted)` 允许重建同名船） |
| 不存在 / 已删除 | 404 | `船舶不存在` |

### 8.4 班次管理（核心）

#### 8.4.1 班次列表

```http
GET /api/admin/schedules?routeId=&shipId=&dateFrom=&dateTo=&status=&page=1&size=10
```

| 参数 | 类型 | 说明 |
|---|---|---|
| `routeId` | number | 只看某航线 |
| `shipId` | number | 只看某船舶 |
| `dateFrom` / `dateTo` | `YYYY-MM-DD` | 按 `depart_time` 半开区间 `[dateFrom 00:00, dateTo 次日 00:00)` 过滤，两端日期都含 |
| `status` | string | `待发布` / `售票中` / `已发船` / `已完成` / `已取消` |

`data.items` 元素结构（`AdminScheduleRowView`）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 班次 ID |
| `routeId` / `routeName` / `startPort` / `endPort` | — | 航线信息 |
| `shipId` / `shipName` | — | 船舶信息 |
| `departTime` / `arriveTime` | string | ISO 本地时间（`Asia/Shanghai`）。`arriveTime` 由服务端按 §8.4.3 算成**真实到达时刻**：跨零点班次的 `arriveTime` 落在**次日**（日期已 +1），前端据「到达日期晚于发船日期」显示 `+1天` |
| `price` | number | 票价 |
| `totalSeats` | number | 总座位数（建班次时取自船舶） |
| `soldSeats` | number | 已售座位数（座位表 `已售` 计数） |
| `remainingSeats` | number | 余票 = `totalSeats` −（已售 + 未过期锁定），与第 7.1.1 节同口径 |
| `status` | string | 班次状态 |

#### 8.4.2 班次详情

```http
GET /api/admin/schedules/{id}
```

`data` 是**嵌套结构**，不是把班次字段摊平到顶层：

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "schedule": {
      "id": 10,
      "routeId": 1,
      "routeName": "广州-香港",
      "startPort": "广州港",
      "endPort": "香港港",
      "shipId": 1,
      "shipName": "粤港01",
      "departTime": "2026-11-26T08:00:00",
      "arriveTime": "2026-11-26T10:00:00",
      "price": 150.00,
      "totalSeats": 120,
      "soldSeats": 2,
      "remainingSeats": 118,
      "status": "售票中"
    },
    "seats": [
      { "seatId": 301, "seatNo": "A1", "state": "已售" },
      { "seatId": 302, "seatNo": "A2", "state": "可选" }
    ]
  },
  "code": null
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `data.schedule` | object | `AdminScheduleRowView`，全部字段见 8.4.1 |
| `data.seats` | array | 结构与 7.2 相同（`seatId` / `seatNo` / `state`），按座位号升序，长度等于 `schedule.totalSeats` |

班次不存在返回 404 `班次不存在`。

#### 8.4.3 新增班次

```http
POST /api/admin/schedules
Content-Type: application/json

{
  "routeId": 1,
  "shipId": 1,
  "departTime": "2026-11-26T08:00:00",
  "price": 150.00
}
```

- `arriveTime` 由服务端算：`departTime + route.durationMin`；若算出的到达时间不晚于发船时间，则**加 1 天**（跨零点班次，不支持跨两日）。
- `totalSeats` 取自 `ship.totalSeats`；座位由数据库触发器 `trg_schedule_generate_seats` 在同一事务里自动生成 `totalSeats` 行。
- 新建班次状态固定为 **`待发布`**，需调用 8.4.6 发布后才进入售票。
- 成功返回 200，`message` 为 `新增班次成功`，`data` 为 `AdminScheduleRowView`。

| 场景 | 状态码 | message |
|---|---|---|
| 同船时间区间重叠（`[depart, arrive)` 有交集） | 409 | `该船舶在该时段已有班次` |
| 航线不存在 / 停运 | 404 / 409 | `航线不存在` / `航线已停运，不能新建班次` |
| 船舶不存在 / 非正常 | 404 / 409 | `船舶不存在` / `该船舶当前状态不是正常，不能新建班次` |
| 票价 ≤ 0 或参数不合法 | 400 | 字段级提示（`票价必须大于 0`） |

#### 8.4.4 编辑班次

```http
PUT /api/admin/schedules/{id}

{ "shipId": 2, "departTime": "2026-11-27T09:00:00", "price": 180.00 }
```

| 场景 | 状态码 | message |
|---|---|---|
| 班次为 `已发船` / `已完成` / `已取消` | 409 | `班次已发船或已关闭，不能修改` |
| 班次**实际已到发船时间**（定时任务还没推进状态字段） | 409 | `班次已到发船时间，不能修改` |
| 该班次已有有效票（已支付/已检票/已完成）却要改发船时间或船舶 | 409 | `班次已售票，不能修改发船时间或船舶` |
| 该班次有任何售票记录（含已退票）却要换船 | 409 | `班次已有售票记录，不能更换船舶` |
| 改发船时间后与其他班次区间重叠 | 409 | `该船舶在该时段已有班次` |
| **改动后的**发船时间早于当前时刻 | 409 | `发船时间不能早于当前时间` |

**发船时间已过 = 整条班次只读**：状态字段由定时任务每分钟推进，任务延迟或停摆时会出现
「仍是 `售票中` 但已经开船」的窗口，因此 `update()` 先按 `departTime` 实时判断，
一旦 `departTime <= now` 就拒绝**任何**修改，不再用「这次没改时间」做豁免（PR #11 审阅 P2-1）。

请求体三个字段都可省略：

- `departTime` 省略表示不改时间；传了就必须晚于当前时刻；
- `shipId` 省略表示**不换船**：服务端不会读旧船、不重建座位，也不会因为「另一艘船在维修」拒绝一次纯改票价；
- `price` 省略表示不改票价；传了必须大于 0。

换船（且无任何售票记录）时：删除该班次全部座位并按新船座位数重建，`totalSeats` 同步更新。
成功返回 200，`message` 为 `修改班次成功`，`data` 为 `AdminScheduleRowView`。

#### 8.4.5 座位重建口径

座位号规则与触发器一致：每排 4 座，排号为 `A…Z`，第 27 排起两级字母 `AA…AZ`、`BA…`，末排不足 4 个就少几个；
座号形如 `A1`/`AB4`，受 `ck_seat_no` 约束。

#### 8.4.6 发布班次（待发布 → 售票中）

```http
POST /api/admin/schedules/{id}/publish
```

仅 `待发布` 可发布，成功 `message` 为 `班次已发布`，`data` 为 `AdminScheduleRowView`；
非 `待发布` 返回 409 `班次不在待发布状态，不能发布`。
若发船时间已过（状态字段滞后于真实时间时会出现），返回 409 `发船时间已过，不能发布`。

#### 8.4.7 取消班次（触发自动全额退票）

```http
POST /api/admin/schedules/{id}/cancel
```

仅 `待发布` / `售票中` 可取消（`已发船` 之后返回 409 `已发船的班次不能取消`）。
取消时按发船时间再校验一次：状态仍是 `售票中` 但实际已到发船时间的，同样按 `已发船` 拒绝，
不会给「已经开走的船」做全额退款。

取消效果（事务内完成，锁顺序 schedule → orders → ticket → seat）：

1. 该班次所有 `已支付` / `已检票` 票 → `已退票`，`refund_amount = ticket.price`（**全额**），`refund_reason = 班次取消`，座位释放；
   「已检票」也要退：提前检票与「发船前可取消」在时间上重叠，只退「已支付」会漏掉这些票（PR #11 审阅 P1-1）。
   普通退票仍只认「已支付」，取消班次走独立的 `markRefundedByCancel`。
2. 对应订单 `total_amount` 递减实退金额；订单没有有效票时 → `已退票`，否则保持 `已支付`；
3. 该班次所有 `待支付` 订单 → `已取消`（座位释放、票置 `已取消`）；
4. 班次 → `已取消`。

成功返回 200，`data`：

```json
{
  "id": 10,
  "refundedTickets": 2,
  "refundedAmount": 300.00,
  "cancelledOrders": 1
}
```

`message` 为 `班次已取消并完成退款`。

> 需求 2.3-3 的「系统通知」在本期降级：不建通知表（`docs/archive/PLAN.md` D7）。
> 乘客在「我的船票 / 订单详情」看到的票带 `refundReason = 班次取消`，前端据此显示「班次已取消，已全额退款」，
> 口径登记在 `docs/deviations.md`。

#### 8.4.8 批量生成班次

```http
POST /api/admin/schedules/batch
Content-Type: application/json

{
  "routeId": 1,
  "shipId": 1,
  "dateFrom": "2026-12-01",
  "dateTo": "2026-12-31",
  "departTime": "08:00:00",
  "price": 150.00
}
```

- `dateFrom`/`dateTo` 为 `YYYY-MM-DD`，两端都含；`dateFrom` 不能晚于 `dateTo`，跨度最多 **62 天**（含）。
- `departTime` 为每天的本地发船时刻（`HH:mm:ss`）。
- 逐日按 8.4.3 的规则生成；**冲突或已过发船时刻的日期跳过并回报原因**，其余照常生成（可重复执行）。
  过去日期返回 `reason = 发船时间早于当前时间`（与单条新增的 409 同一条规则，
  批量按「跳过」处理，避免整批失败），该日不会写入任何班次。
- 成功返回 200，`message` 为 `批量生成完成`，`data`：

```json
{
  "created": 2,
  "skipped": [
    { "date": "2026-12-02", "reason": "该船舶在该时段已有班次" },
    { "date": "2026-12-03", "reason": "发船时间早于当前时间" }
  ]
}
```

参数不合法返回 400 `日期范围不合法` / `批量生成最多 62 天` / `发船时刻格式不正确`。

#### 8.4.9 删除班次（逻辑删除）

```http
DELETE /api/admin/schedules/{id}
```

成功返回 200，`message` 为 `删除班次成功`，`data` 为 `null`。

| 场景 | 状态码 | message |
|---|---|---|
| 班次为 `已发船` / `已完成` | 409 | `已发船或已完成的班次不能删除` |
| 班次为 `售票中` | 409 | `售票中的班次不能删除，请先取消班次` |
| 该班次还有 `待支付` / `已支付` / `已检票` 的票 | 409 | `该班次还有未完成订单，请先取消班次` |
| `待发布` / `已取消` 且无未完成票 | 200 | 逻辑删除 |
| 班次不存在 / 已删除 | 404 | `班次不存在` |

删除只写 `schedule.deleted = id`，不做物理删除（需求 2.2 功能3，PR #11 审阅 P1-2）：
列表、详情、区间重叠判定、状态流转定时任务都会排除已删除的班次；
唯一键 `uk_ship_depart (ship_id, depart_time, deleted)` 保证同一个发船时刻可以重新排班。

### 8.5 班次状态流转（2.4）

```
待发布 --发布--> 售票中 --发船时间到--> 已发船 --到达时间到--> 已完成
售票中 --管理员取消--> 已取消
```

- `待发布 → 售票中`：只能由 8.4.6 手动发布。
- `售票中 → 已发船`、`已发船 → 已完成`：由服务端定时任务（每分钟）按 `depart_time` / `arrive_time` 自动推进。
- `售票中 → 已取消`：8.4.7 取消。
- 已发船、已完成、已取消，以及**实际已到发船时间**的班次只读；售票中且未到点的班次可改票价，
  未售票时可改发船时间与船舶。
- `待发布` / `已取消` 且无未完成票的班次可逻辑删除（8.4.9）。

### 8.6 模块二错误文案汇总

| 错误码 | HTTP | 典型 message |
|---|---|---|
| `VALIDATION_ERROR` | 400 | 航线名称不能为空 / 航程时长必须在 1–1440 分钟之间 / 船舶名称不能为空 / 定位港口不能为空 / 定位港口不能超过 50 个字符 / 总座位数必须在 1–500 之间 / 船舶类型只能是普通船、高速船或豪华船 / 班次不能为空 / 票价必须大于 0 / 票价最多 8 位整数、2 位小数 / 日期范围不合法 / 批量生成最多 62 天 / 发船时刻格式不正确 / 基础票价不能为空 / 基础票价必须大于 0 / 航程附加费不能为空 / 航程附加费不能为负数 / 标准票价（基础票价 + 航程附加费）不能超过 99999999.99 / 座位号不能为空 / 座位号格式不正确 / 不可用座位重复 / 座位号超出总座位数 / 已有不可用座位超出新的总座位数，请先在座位图中调整 |
| `NOT_FOUND` | 404 | 航线不存在 / 船舶不存在 / 班次不存在 / 该航线尚未设置票价标准 |
| `CONFLICT` | 409 | 航线名称已存在 / 船舶名称已存在 / 该航线还有未完成班次，不能删除 / 该航线已有历史班次，请改为停运 / 该航线已有班次，不能修改航程时长 / 该船舶还有未完成班次，不能删除 / 该船舶已有历史班次，请将状态改为停用 / 该船舶已有班次，不能修改总座位数 / 存在已售或被锁定的座位，不能设为不可用 / 该船舶在该时段已有班次 / 航线已停运，不能新建班次 / 该船舶当前状态不是正常，不能新建班次 / 班次已发船或已关闭，不能修改 / 班次已到发船时间，不能修改 / 班次已售票，不能修改发船时间或船舶 / 班次已有售票记录，不能更换船舶 / 发船时间不能早于当前时间 / 班次不在待发布状态，不能发布 / 发船时间已过，不能发布 / 只有待发布或售票中的班次可以取消 / 已发船的班次不能取消 / 已发船或已完成的班次不能删除 / 售票中的班次不能删除，请先取消班次 / 该班次还有未完成订单，请先取消班次 |
| `FORBIDDEN` | 403 | 当前角色没有执行该操作的权限 |

### 8.7 港口空闲船只与三端实时航线态势图

#### 8.7.1 管理员调度视图：`GET /api/admin/ports/idle-ships?port=&departTime=&arriveTime=`

仅限 `ADMIN`（其他角色返回 403 `FORBIDDEN`）。只读的调度辅助视图：管理员在排班前查看各港口有哪些空闲船只、哪些船被占用或在途。**不新增表、不写库、不改变任何排班校验**。

查询参数：

| 参数 | 必填 | 说明 |
|---|---|---|
| `port` | 否 | 只看某个港口，精确匹配 `route.start_port` / `route.end_port`，或船舶定位港 `ship.home_port` |
| `departTime` | 否 | 计划发船时间，ISO 本地时间；与 `arriveTime` 必须同时提供 |
| `arriveTime` | 否 | 计划到达时间，ISO 本地时间；必须晚于 `departTime` |

位置推导口径（只看未删除、状态不是 `已取消` 的班次）：

1. 当前时间落在 `[departTime, arriveTime)` → `IN_TRANSIT`（在途），`port` 为 `null`，带 `progressPercent`（0–100）；
2. 否则取最近一次 `arriveTime <= now` 的班次 → 位于该航线 `end_port`；
3. 否则取最早一次 `departTime > now` 的班次 → 位于该航线 `start_port`；
4. 否则若船舶填写了定位港 `homePort` → 位于该定位港（`AT_PORT`）；
5. 都没有 → `UNLOCATED`（未定位）。

是否可安排（`idle = true`）：非在途（`AT_PORT` 或 `UNLOCATED`）、船状态为「正常」，且传了 `departTime`/`arriveTime` 时，该时段内没有与该船任何未删除班次重叠（与 8.4.3 / 8.4.8 的区间重叠判定同口径，已取消但未删除的班次也参与占位）。`busyReason` 说明不可用原因；`routes` 返回全部未删除航线（含停运航线，前端默认隐藏并支持开关虚线显示）；`asOf` 精确到秒。

响应示例：

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "asOf": "2026-12-15T13:30:00",
    "windowFrom": null,
    "windowTo": null,
    "ports": [
      {
        "port": "广州港",
        "idleCount": 1,
        "idleShips": [
          {
            "id": 1,
            "shipName": "粤港01",
            "shipType": "高速船",
            "totalSeats": 120,
            "status": "正常",
            "locationType": "AT_PORT",
            "port": "广州港",
            "idle": true,
            "busyReason": null,
            "routeId": 1,
            "routeName": "广州-香港",
            "startPort": "广州港",
            "endPort": "香港港",
            "departTime": "2026-12-16T08:00:00",
            "arriveTime": "2026-12-16T10:00:00",
            "progressPercent": null,
            "scheduleId": 1
          }
        ],
        "busyShips": []
      }
    ],
    "inTransit": [],
    "unlocated": [],
    "routes": [
      {
        "id": 1,
        "routeName": "广州-香港",
        "startPort": "广州港",
        "endPort": "香港港",
        "durationMin": 120,
        "status": "正常"
      }
    ]
  },
  "code": null
}
```

参数错误（只传了其中一个时间，或到达时间不晚于发船时间）返回 400 `VALIDATION_ERROR`。

#### 8.7.2 售票员实时航线态势：`GET /api/seller/ports/map?port=`

权限：仅 `SELLER` 与 `ADMIN`（乘客返回 403 `FORBIDDEN`，未登录返回 401 `NOT_LOGGED_IN`）。

返回 `LiveMapView`（`scope = "SELLER"`）：仅包含正常运营航线与正常运营船舶（不暴露停运航线、维修/停用船、未定位船、内部 `busyReason` 及草稿班次），在途船只与各港近期可售班次附带实时 `soldSeats`、`remainingSeats`、`checkedInCount`。

#### 8.7.3 乘客实时航线地图：`GET /api/ports/map?port=`

权限：任意已登录用户（未登录返回 401 `NOT_LOGGED_IN`）。

返回 `LiveMapView`（`scope = "PASSENGER"`）：仅包含正常运营航线、正在航行中的船只（航线、进度%、发船/预计到达时间）与各港近期可售班次（`price`、`remainingSeats`）；不返回 `soldSeats`、`checkedInCount`、`busyReason`、`unlocated` 及停运/维修数据。

> 说明：前端采用纯离线珠江口矢量海图按航线关系与班次时间实时推导船位与航向，不是 GPS 定位，不引入外链或第三方地图服务。

### 8.8 航线票价标准（基础价 + 航程附加费）

管理员为每条航线维护一个**标准票价**：`标准价 = basePrice（基础价） + extraFee（航程附加费）`。
标准价只用于新增/批量排班时带入默认票价，**最终成交价仍是 `schedule.price`**；订单、退票、改签、收入统计都不读这张表。

绑定在航线（`route_id`）而不是仅按港口对：航程时长是航线的属性，同一对港口有不同时长的航线可以分别定价；航程附加费由管理员参考 `durationMin` 手动填写，系统不做距离/坐标计算。

#### 8.8.1 列表：`GET /api/admin/route-fares?port=&page=&size=`

- `port`：可选，模糊匹配出发港或到达港；
- 分页参数同 8.1；
- 返回所有未删除航线；未定价航线的价格字段为 `null`、`priced=false`。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "total": 1,
    "page": 1,
    "size": 10,
    "items": [
      {
        "routeId": 1,
        "routeName": "广州-香港",
        "startPort": "广州港",
        "endPort": "香港港",
        "durationMin": 120,
        "basePrice": 100.00,
        "extraFee": 50.00,
        "standardPrice": 150.00,
        "priced": true
      }
    ]
  },
  "code": null
}
```

#### 8.8.2 查询单条：`GET /api/admin/route-fares/{routeId}`

- 已定价 → 返回 `RouteFareView`；
- 航线存在但未定价 → `200` + `data: null`；
- 航线不存在 → `404 NOT_FOUND`（message：`航线不存在`）。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "routeId": 1,
    "routeName": "广州-香港",
    "startPort": "广州港",
    "endPort": "香港港",
    "durationMin": 120,
    "basePrice": 100.00,
    "extraFee": 50.00,
    "standardPrice": 150.00,
    "priced": true
  },
  "code": null
}
```

#### 8.8.3 新增 / 编辑：`PUT /api/admin/route-fares/{routeId}`

按航线 upsert：没有就新增，有就更新。请求体：

```json
{
  "basePrice": 100.00,
  "extraFee": 50.00
}
```

校验：`basePrice > 0`，`extraFee >= 0`，两者最多 8 位整数、2 位小数，且合计 `basePrice + extraFee <= 99999999.99`（`VALIDATION_ERROR`/400）；
航线不存在返回 404。成功返回保存后的 `RouteFareView`（金额统一两位小数），`standardPrice = basePrice + extraFee`。

#### 8.8.4 清除：`DELETE /api/admin/route-fares/{routeId}`

- 有标准 → 逻辑删除，返回 200；之后该航线变为「未定价」；
- 没有标准 → 404 `NOT_FOUND`（message：`该航线尚未设置票价标准`）；
- 清除/修改标准价只影响以后排班的默认价，**不影响已有班次、订单、票、退票、改签与统计**。

---

## 附录：测试账号

| 用户名 | 密码 | 角色 |
|--------|------|------|
| admin | admin123 | ADMIN |
| seller1 | seller123 | SELLER |
| passenger1 | 123456 | PASSENGER |

密码均为 BCrypt 哈希存储，种子哈希见 `database.sql` 末尾注释。


---

## 9. 模块一：管理员用户管理与个人中心（M1B）

### 9.1 公共分页

所有分页接口使用同一分页参数和响应结构：

| 参数 | 默认值 | 约束 |
|---|---:|---|
| `page` | 1 | 从 1 开始 |
| `size` | 10 | 1–100；大于 100 或小于 1 返回 400 `VALIDATION_ERROR` |

```json
{
  "total": 37,
  "page": 2,
  "size": 10,
  "items": []
}
```

`PageView<T>` 固定字段为 `total`、`page`、`size`、`items`。用户列表由数据库分页完成，不在应用层截取全表。

### 9.2 管理员用户接口

以下接口全部要求 `ADMIN`；未登录返回 401 `NOT_LOGGED_IN`，其他角色返回 403 `FORBIDDEN`。

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/admin/users` | 分页列表，支持 `username`、`name` 子串搜索和 `role` 筛选 |
| `POST` | `/api/admin/users` | 创建 `ADMIN` / `SELLER` 员工账号，初始状态 `ACTIVE` |
| `PATCH` | `/api/admin/users/{id}` | 修改姓名、手机号、身份证号、角色；用户名不可修改 |
| `PUT` | `/api/admin/users/{id}/password` | 管理员重置密码 |
| `PATCH` | `/api/admin/users/{id}/status` | 启用或禁用用户，只接受 `ACTIVE` / `DISABLED` |

列表响应示例：

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "total": 1,
    "page": 1,
    "size": 10,
    "items": [
      {
        "id": 2,
        "username": "seller1",
        "role": "SELLER",
        "name": "张售票",
        "phone": "13800000002",
        "idCard": "440100199002021002",
        "status": "ACTIVE",
        "createTime": "2026-11-20T21:18:25"
      }
    ]
  },
  "code": null
}
```

创建请求字段：

```json
{
  "username": "staff1",
  "password": "123456",
  "name": "新员工",
  "phone": "13800000000",
  "idCard": "440100199001010015",
  "role": "SELLER"
}
```

编辑请求只接受 `name`、`phone`、`idCard`、`role`；请求中出现非 `null` 的 `username`、`password` 或 `status` 时返回 400。状态变更使用单独的 `PATCH /status` 接口。重置密码请求体为 `{ "newPassword": "..." }`。

不能禁用或降级最后一名启用管理员，冲突返回 409 `LAST_ADMIN`。禁用代替物理删除；用户被禁用、角色变化、密码被修改或管理员重置密码会递增认证版本，旧会话/旧 Remember Me 凭据不能继续使用。管理员修改自己的角色或状态后，下一次受保护请求返回 401 并需要重新登录。

### 9.3 三端个人中心

| 角色 | 页面 |
|---|---|
| `ADMIN` | `/admin/profile` |
| `SELLER` | `/seller/profile` |
| `PASSENGER` | `/profile` |

三端复用 `ProfileView.vue`，均通过 `GET /api/auth/current` 读取本人完整资料；本人资料修改和密码修改使用 3.5、3.6。管理员用户列表和本人资料响应均不包含 `password` 或密码哈希。

---

## 10. 跨模块基础契约（模块一预留）

本节冻结模块一为模块二、四、五提供的命名和共享类型。`/api/schedules` 和 `/api/orders/mine` 已有实现，下文按“已有接口”标注；其余列出的路径是后续模块契约，不创建空接口或占位页面。

### 10.1 当前身份与只读用户目录

后续模块的当前用户 ID 只能从登录上下文取得，不能接受请求体伪造的 `sellerId` 或 `userId`。模块四的检票员身份和模块五的售票员身份均按此规则处理。

`UserDirectoryService` 是后端内部只读服务，模块四、五通过依赖注入使用，本阶段不新增公开的 `GET /api/users` 接口。

| 方法 | 返回 | 说明 |
|---|---|---|
| `findById(Long)` | `Optional<UserReference>` | 单个用户；不存在时返回空 |
| `findAllByIds(Collection<Long>)` | `List<UserReference>` | 批量解析，单次数据库查询 |
| `findByRole(Role)` | `List<UserReference>` | 按角色查询，包含非 `ACTIVE` 用户 |

`UserReference` 固定字段：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 用户 ID |
| `username` | string | 登录名 |
| `name` | string | 当前显示姓名 |
| `role` | `ADMIN` / `SELLER` / `PASSENGER` | 当前角色 |
| `status` | `ACTIVE` / `DISABLED` / `PENDING` / `REJECTED` | 当前状态 |

用户目录不返回手机号、身份证号、密码或密码哈希。默认包含 `DISABLED` 用户，保证历史订单、船票、检票和报表仍能解析人员；姓名按当前资料显示，不维护姓名历史表。

### 10.2 模块二：航线、船舶与班次

模块二管理接口只允许 `ADMIN` 写入；售票员和乘客只读。

| 类型 | 路径 | 权限 | 说明 |
|---|---|---|---|
| 管理 | `/api/admin/routes/**` | `ADMIN` | 航线维护 |
| 管理 | `/api/admin/ships/**` | `ADMIN` | 船舶维护 |
| 管理 | `/api/admin/schedules/**` | `ADMIN` | 班次维护 |
| 只读 | `/api/routes` | 已登录 | 航线列表 |
| 只读 | `/api/ships` | 已登录 | 船舶列表 |
| 只读 | `/api/schedules` | 已登录 | 已有接口；只返回 `status='售票中'` 且未发船的班次 |

前端入口为 `/admin/routes`、`/admin/ships`、`/admin/schedules`，已在模块二页面与路由落地后加入 `navigation.js` 的 `MENU_ITEMS`（菜单唯一来源，`LayoutShell.vue` 只调 `navigationFor`）。

模块二向模块四、五提供以下只读引用：

| DTO | 固定字段 |
|---|---|
| `RouteReference` | `id`、`routeName`、`startPort`、`endPort`、`status` |
| `ShipReference` | `id`、`shipName`、`totalSeats`、`shipType`、`status` |
| `ScheduleReference` | `id`、`routeId`、`shipId`、`departTime`、`arriveTime`、`price`、`status`、`routeName`、`shipName` |

`ScheduleReference` 的 `routeName`、`shipName` 是展示补充字段，可为空；其余字段是稳定标识。引用 DTO 不包含用户敏感信息。

### 10.3 模块四、五：检票与报表

| 模块 | 路径 | 权限 | 状态与说明 |
|---|---|---|---|
| 模块四 | `/api/seller/check-ins` | `SELLER` / `ADMIN` | 已实现；检票选班次、预查、执行、记录分页与统计，详见第 11 节 |
| 模块四 | `/api/orders/mine` | 已登录 | 已有接口；复用订单 / 船票视图 |
| 模块五 | `/api/seller/performance` | `SELLER` / `ADMIN` | 预留；仅返回登录人的个人业绩，不接收 `sellerId` |
| 模块五 | `/api/admin/reports/**` | `ADMIN` | 预留；全站统计和售票员排名 |

模块四、五的当前用户 ID 只能从登录上下文取得。检票记录以 `check_in.seller_id` 为人员事实，销售业绩以 `orders.seller_id` 为人员事实；通过 `UserReference` 解析姓名，但不根据当前 `user.role` 反推历史身份。`/api/seller/performance` 的 `ADMIN` 调用同样只看登录人本人；管理员查看全站售票员排名使用 `/api/admin/reports/**`。

---

## 11. 检票乘船管理（模块四）

模块四的 5 个接口统一位于 `/api/seller/check-ins`，权限固定为 `SELLER` / `ADMIN`。检票员身份只从登录态 `LoginUser.getId()` 获取，请求体不得传 `sellerId` 或 `userId`；`POST` 仍受 CSRF 防护。

### 接口总览

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/seller/check-ins/schedules` | 检票可选班次 |
| `GET` | `/api/seller/check-ins/preview` | 只读预查单票或整单 |
| `POST` | `/api/seller/check-ins` | 执行单票或整单检票 |
| `GET` | `/api/seller/check-ins` | 检票记录分页 |
| `GET` | `/api/seller/check-ins/summary` | 班次检票统计 |

### 检票可选班次

`GET /api/seller/check-ins/schedules`

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `dateFrom` | query | 否 | 发船日期起日，`yyyy-MM-dd`，含当日 |
| `dateTo` | query | 否 | 发船日期止日，`yyyy-MM-dd`，含当日 |
| `status` | query | 否 | `待发布` / `售票中` / `已发船` / `已完成` / `已取消` |

- 日期按半开区间 `[dateFrom 00:00, dateTo 次日 00:00)` 查询；`dateFrom > dateTo` 返回 `400 VALIDATION_ERROR`。
- 空白 `status` 按未传处理，非法状态返回 `400 VALIDATION_ERROR`。
- 结果按 `departTime ASC, id ASC` 排序，逻辑删除班次不返回。

```json
{
  "success": true,
  "message": "操作成功",
  "data": [
    {
      "id": 18,
      "routeId": 3,
      "shipId": 5,
      "departTime": "2026-12-12T14:30:00",
      "arriveTime": "2026-12-12T15:20:00",
      "price": 88.00,
      "status": "售票中",
      "routeName": "海安港-徐闻港",
      "shipName": "海风号"
    }
  ],
  "code": null
}
```

### 只读预查

`GET /api/seller/check-ins/preview`

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `scheduleId` | query | 是 | 目标班次 ID，必须为正整数 |
| `ticketId` | query | 二选一 | 单票模式票号，必须为正整数 |
| `orderId` | query | 二选一 | 整单模式订单号，必须为正整数 |

- `ticketId` 与 `orderId` 必须且只能传一个；同空、同传或非正整数均返回 `400 VALIDATION_ERROR`。
- 预查只读，不写 `check_in`；班次、船票、订单不存在或订单下无票时返回 `404 NOT_FOUND`。
- `mode`：单票为 `TICKET`，整单为 `ORDER`。
- 核验顺序固定为：`已退票` → `未支付`（`待支付` / `已取消`）→ `已检票`（`已检票` / `已完成`）→ `非本次班` → `班次未开售` → `班次已取消` → `已过期` → 可检票。
- `ticketStatus` 仍是数据库当前票状态；`checkable=true` 时 `failReason` 必为 `null`。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "mode": "ORDER",
    "schedule": {
      "id": 18,
      "routeId": 3,
      "shipId": 5,
      "departTime": "2026-12-12T14:30:00",
      "arriveTime": "2026-12-12T15:20:00",
      "price": 88.00,
      "status": "售票中",
      "routeName": "海安港-徐闻港",
      "shipName": "海风号"
    },
    "orderId": 2601,
    "orderStatus": "已支付",
    "totalCount": 2,
    "checkableCount": 1,
    "uncheckableCount": 1,
    "items": [
      {
        "ticketId": 9101,
        "orderId": 2601,
        "scheduleId": 18,
        "seatNo": "A1",
        "passengerName": "张三",
        "ticketStatus": "已支付",
        "checkable": true,
        "failReason": null
      },
      {
        "ticketId": 9102,
        "orderId": 2601,
        "scheduleId": 18,
        "seatNo": "A2",
        "passengerName": "李四",
        "ticketStatus": "已退票",
        "checkable": false,
        "failReason": "已退票"
      }
    ]
  },
  "code": null
}
```

### 执行检票

`POST /api/seller/check-ins`

请求体：

```json
{
  "scheduleId": 18,
  "ticketId": 9101,
  "orderId": null,
  "sellerId": null,
  "userId": null
}
```

- `scheduleId` 必填且为正整数；`ticketId` 与 `orderId` 必须二选一且为正整数。
- `sellerId`、`userId` 必须为 `null`，否则 Bean Validation 返回 `400 VALIDATION_ERROR`。
- 写事务按 ADR-0002 使用 `schedule → orders → ticket → seat` 锁顺序；锁前读取只用于定位关联 ID，实际状态在取得锁后重新读取。
- 单票成功时票状态改为 `已检票`，写入一条 `成功` 记录；真实核验失败返回 HTTP `200`，同时写入 `失败` 记录，不靠异常回滚失败流水。
- 整单存在至少一张本班次可检票票时，本班次可检票票逐张处理，其余不可检票票返回 `SKIPPED` 且不写 `check_in`；整单零张可检票时，每张票各写一条 `失败` 记录。
- 订单内已无 `已支付` 票且至少存在一张 `已检票 / 已完成` 票时，订单联动为 `已检票`。
- `outcome`：`SUCCESS`（成功）、`FAILED`（失败已落库）、`SKIPPED`（整单中跳过且未落库）；`SKIPPED` 的 `checkInId` 与 `checkTime` 为 `null`。
- 存在 `班次未开售` 或 `班次已取消` 核验结果时返回 `409 CONFLICT`，不写检票记录（若船票先命中 `已退票`、`未支付`、`已检票` 或 `非本次班`，则与预查顺序一致按对应原因落库失败）；数据库同票重复成功由 `trg_checkin_unique` 兜底并同样返回 `409 CONFLICT`。
- 班次、票号、订单不存在或订单无票时返回 `404 NOT_FOUND`，不写 `check_in`。
- 成功文案：全部成功为 `检票成功`；有成功且有失败/跳过为 `部分检票成功`；无成功为 `检票未通过`。

```json
{
  "success": true,
  "message": "检票成功",
  "data": {
    "mode": "TICKET",
    "schedule": {
      "id": 18,
      "routeId": 3,
      "shipId": 5,
      "departTime": "2026-12-12T14:30:00",
      "arriveTime": "2026-12-12T15:20:00",
      "price": 88.00,
      "status": "售票中",
      "routeName": "海安港-徐闻港",
      "shipName": "海风号"
    },
    "orderId": 2601,
    "orderStatus": "已检票",
    "successCount": 1,
    "failedCount": 0,
    "skippedCount": 0,
    "seller": {
      "id": 7,
      "username": "seller01",
      "name": "王检票",
      "role": "SELLER",
      "status": "ACTIVE"
    },
    "items": [
      {
        "checkInId": 501,
        "ticketId": 9101,
        "orderId": 2601,
        "scheduleId": 18,
        "seatNo": "A1",
        "passengerName": "张三",
        "ticketStatus": "已检票",
        "outcome": "SUCCESS",
        "failReason": null,
        "checkTime": "2026-12-12T13:55:00"
      }
    ]
  },
  "code": null
}
```

整单部分成功示例：

```json
{
  "success": true,
  "message": "部分检票成功",
  "data": {
    "mode": "ORDER",
    "schedule": {
      "id": 18,
      "routeId": 3,
      "shipId": 5,
      "departTime": "2026-12-12T14:30:00",
      "arriveTime": "2026-12-12T15:20:00",
      "price": 88.00,
      "status": "售票中",
      "routeName": "海安港-徐闻港",
      "shipName": "海风号"
    },
    "orderId": 2601,
    "orderStatus": "已支付",
    "successCount": 1,
    "failedCount": 0,
    "skippedCount": 1,
    "seller": {
      "id": 7,
      "username": "seller01",
      "name": "王检票",
      "role": "SELLER",
      "status": "ACTIVE"
    },
    "items": [
      {
        "checkInId": 502,
        "ticketId": 9101,
        "orderId": 2601,
        "scheduleId": 18,
        "seatNo": "A1",
        "passengerName": "张三",
        "ticketStatus": "已检票",
        "outcome": "SUCCESS",
        "failReason": null,
        "checkTime": "2026-12-12T13:55:00"
      },
      {
        "checkInId": null,
        "ticketId": 9102,
        "orderId": 2601,
        "scheduleId": 19,
        "seatNo": "B3",
        "passengerName": "李四",
        "ticketStatus": "已支付",
        "outcome": "SKIPPED",
        "failReason": "非本次班",
        "checkTime": null
      }
    ]
  },
  "code": null
}
```

### 检票记录分页

`GET /api/seller/check-ins`

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `scheduleId` | query | 是 | 目标班次 ID，必须为正整数 |
| `status` | query | 否 | `成功` / `失败` |
| `page` | query | 否 | 页码从 1 开始，默认 1 |
| `size` | query | 否 | 每页 1–100 条，默认 10 |

- 班次不存在返回 `404 NOT_FOUND`；非法状态、页码或页大小返回 `400 VALIDATION_ERROR`。
- 班次过滤关联 `ticket.schedule_id`，分页与计数在数据库完成，固定按 `checkTime DESC, id DESC` 排序。
- 受 `check_in` 表无 `schedule_id` 列限制，`非本次班` 失败记录归档在船票所属班次（`ticket.schedule_id`）的记录列表中，而非扫码当下选中的目标班次。
- `seller` 来自只读用户目录，包含已禁用账号，只暴露 `id / username / name / role / status`。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "total": 1,
    "page": 1,
    "size": 10,
    "items": [
      {
        "id": 501,
        "ticketId": 9101,
        "orderId": 2601,
        "scheduleId": 18,
        "seatNo": "A1",
        "passengerName": "张三",
        "status": "成功",
        "failReason": null,
        "checkTime": "2026-12-12T13:55:00",
        "seller": {
          "id": 7,
          "username": "seller01",
          "name": "王检票",
          "role": "SELLER",
          "status": "ACTIVE"
        }
      }
    ]
  },
  "code": null
}
```

### 班次检票统计

`GET /api/seller/check-ins/summary?scheduleId=18`

- 班次不存在返回 `404 NOT_FOUND`，班次 ID 非正整数返回 `400 VALIDATION_ERROR`。
- `checkedInCount` 统计 `已检票 / 已完成` 票数；`uncheckedCount` 统计 `已支付` 票数。
- `totalSold = checkedInCount + uncheckedCount`，三个数字在同一口径下自洽。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "schedule": {
      "id": 18,
      "routeId": 3,
      "shipId": 5,
      "departTime": "2026-12-12T14:30:00",
      "arriveTime": "2026-12-12T15:20:00",
      "price": 88.00,
      "status": "售票中",
      "routeName": "海安港-徐闻港",
      "shipName": "海风号"
    },
    "totalSold": 120,
    "checkedInCount": 86,
    "uncheckedCount": 34
  },
  "code": null
}
```

### 错误响应

鉴权、参数、资源不存在和冲突统一使用第 1 节的 `Result` 结构：

| HTTP | `code` | 典型场景 |
|---|---|---|
| `400` | `VALIDATION_ERROR` | 日期倒置、非法状态、标靶二选一不成立、分页越界、伪造 `sellerId` / `userId` |
| `401` | `NOT_LOGGED_IN` | 未登录或会话失效 |
| `403` | `FORBIDDEN` | 非 `SELLER` / `ADMIN`，或 POST 缺少 CSRF Token |
| `404` | `NOT_FOUND` | 班次、船票、订单不存在，或订单下无船票 |
| `409` | `CONFLICT` | 待发布或已取消班次中的本班已支付票（核验结果为 `班次未开售` / `班次已取消`）、重复成功检票 |

```json
{
  "success": false,
  "message": "该票已成功检票，不能重复检票",
  "data": null,
  "code": "CONFLICT"
}
```

## 12. 统计报表管理（模块五）

模块五共 7 个接口：管理员 6 个报表接口位于 `/api/admin/reports`，个人业绩接口位于 `/api/seller/performance`。管理员接口权限为 `ADMIN`，个人业绩接口权限为 `SELLER` / `ADMIN`。所有 JSON 响应继续使用 `Result.ok(...)`，CSV 接口直接返回文件字节流。

### 接口总览

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/api/admin/reports/overview` | `ADMIN` | 概览指标 |
| `GET` | `/api/admin/reports/sales` | `ADMIN` | 售票趋势、航线汇总与班次分页 |
| `GET` | `/api/admin/reports/occupancy` | `ADMIN` | 上座率汇总、班次分页、航线与时段统计 |
| `GET` | `/api/admin/reports/revenue` | `ADMIN` | 净收入、退票损失、趋势与收入构成 |
| `GET` | `/api/admin/reports/sellers` | `ADMIN` | 售票员业绩排行 |
| `GET` | `/api/admin/reports/export` | `ADMIN` | 报表 CSV 导出 |
| `GET` | `/api/seller/performance` | `SELLER` / `ADMIN` | 当前登录人的全量、区间与每日业绩 |

### 通用参数与统计口径

- `dateFrom`、`dateTo`：可选 `yyyy-MM-dd`。必须同时传入或同时省略；开始日期不能晚于结束日期；含首尾日期最多 366 天。时间窗口统一按 `[dateFrom 00:00, dateTo 次日 00:00)` 的半开区间查询。
- 默认区间：除售票员全量排行和个人业绩的 `allTime` 外，省略日期时默认 `dateTo = 今天`、`dateFrom = 今天减 29 天`。
- `GET /api/admin/reports/sellers` 与 `export?type=sellers`：日期同时省略时读取全量 `v_seller_performance`；成对传入时按区间聚合。
- `GET /api/seller/performance`：`allTime` 始终读取登录人的全量视图；`period` 和 `dailyTrend` 在日期省略时默认近 30 天。
- 分页参数 `page` 从 1 开始，`size` 为 1–100；非法值返回 `400 VALIDATION_ERROR`。
- `granularity` 仅支持 `day` / `week` / `month`，默认 `day`，忽略首尾空白与大小写；响应回传小写。周桶使用 ISO `YYYY-Www`，月桶使用 `YYYY-MM`，服务端补齐区间内连续零值桶。
- `sort` 仅支持 `asc` / `desc`，默认 `asc`；上座率升序用于低上座率预警。
- `type` 仅支持 `sales` / `occupancy` / `revenue` / `sellers`，缺失或非法返回 `400 VALIDATION_ERROR`。
- 有效票状态为 `已支付 / 已检票 / 已完成`；历史开票状态为 `已支付 / 已检票 / 已完成 / 已退票`。上座率分子不使用冗余售出数。
- 净收入按 `orders.pay_time` 归属日期，直接汇总 `orders.total_amount` 且排除 `已取消` 订单；退票数、退票损失和退票原因按 `ticket.refund_time` 归属日期，排除 `refund_reason = '改签'`，保留 `NULL` 和空串并归入 `未填写原因`。
- 上座率为 `有效票数 * 100 / 总座位数`，按座位数加权并保留两位小数；低上座率严格判定为 `总座位数 > 0 且 有效票数 * 2 < 总座位数`。
- 活跃班次排除逻辑删除、`待发布` 与 `已取消`（即 `schedule.deleted = 0 AND schedule.status NOT IN ('待发布', '已取消')`），关联航线/船舶使用 `LEFT JOIN` 且不按 `deleted = 0` 过滤，删除后仍保留历史名称；名称为空分别回退 `未知航线` / `未知船舶` / `未知船型`。
- 早班为 00:00–11:59，午班为 12:00–17:59，晚班为 18:00–23:59；时段统计固定返回三行并补零。
- 收入构成严格按订单主班次 `orders.schedule_id` 归属航线与船型；各分类净收入之和应与总净收入一致。

### 报表概览

`GET /api/admin/reports/overview`

参数：`dateFrom`、`dateTo`（均可选，规则见通用参数）。

响应 `data` 字段：`dateFrom`、`dateTo`、`paidOrderCount`、`validTickets`、`issuedTickets`、`refundedTickets`、`netRevenue`、`refundLoss`、`scheduleCount`、`totalSeats`、`scheduleValidTickets`、`averageOccupancyRate`、`lowOccupancyCount`。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "dateFrom": "2026-11-14",
    "dateTo": "2026-12-13",
    "paidOrderCount": 120,
    "validTickets": 356,
    "issuedTickets": 380,
    "refundedTickets": 12,
    "netRevenue": 12680.00,
    "refundLoss": 560.00,
    "scheduleCount": 24,
    "totalSeats": 4800,
    "scheduleValidTickets": 352,
    "averageOccupancyRate": 7.33,
    "lowOccupancyCount": 22
  },
  "code": null
}
```

### 售票统计

`GET /api/admin/reports/sales`

参数：`dateFrom`、`dateTo`、`granularity`（默认 `day`）、`page`（默认 `1`）、`size`（默认 `20`）。

响应 `data` 包含：

- `trend`：`bucket`、`startDate`、`endDate`、`validTickets`、`issuedTickets`、`refundedTickets`、`netRevenue`。
- `byRoute`：`routeId`、`routeName`、`scheduleCount`、`totalSeats`、`validTickets`、`issuedTickets`、`refundedTickets`、`orderNetRevenue`，按 `validTickets DESC, orderNetRevenue DESC, routeId ASC` 排序。
- `schedules`：标准 `PageView`；项目字段为 `scheduleId`、`routeId`、`routeName`、`shipId`、`shipName`、`shipType`、`departTime`、`status`、`totalSeats`、`validTickets`、`issuedTickets`、`refundedTickets`、`orderNetRevenue`、`occupancyRate`、`lowOccupancy`，按发船时间与班次号倒序。班次订单净收入只统计该班次下已支付且未取消的订单，按 `orders.total_amount` 独立汇总。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "dateFrom": "2026-11-14",
    "dateTo": "2026-12-13",
    "granularity": "day",
    "trend": [
      {
        "bucket": "2026-12-12",
        "startDate": "2026-12-12",
        "endDate": "2026-12-12",
        "validTickets": 48,
        "issuedTickets": 52,
        "refundedTickets": 2,
        "netRevenue": 2160.00
      }
    ],
    "byRoute": [
      {
        "routeId": 3,
        "routeName": "海安港-徐闻港",
        "scheduleCount": 8,
        "totalSeats": 1200,
        "validTickets": 320,
        "issuedTickets": 340,
        "refundedTickets": 6,
        "orderNetRevenue": 8320.00
      }
    ],
    "schedules": {
      "total": 1,
      "page": 1,
      "size": 20,
      "items": [
        {
          "scheduleId": 18,
          "routeId": 3,
          "routeName": "海安港-徐闻港",
          "shipId": 5,
          "shipName": "海风号",
          "shipType": "普通船",
          "departTime": "2026-12-12T14:30:00",
          "status": "售票中",
          "totalSeats": 100,
          "validTickets": 48,
          "issuedTickets": 52,
          "refundedTickets": 2,
          "orderNetRevenue": 2160.00,
          "occupancyRate": 48.00,
          "lowOccupancy": true
        }
      ]
    }
  },
  "code": null
}
```
### 上座率统计

`GET /api/admin/reports/occupancy`

参数：`dateFrom`、`dateTo`、`sort`（默认 `asc`）、`onlyLowOccupancy`（默认 `false`）、`page`（默认 `1`）、`size`（默认 `20`）。

`onlyLowOccupancy=true` 时，汇总指标、班次分页、航线统计和时段统计均只统计低于 50% 的班次。响应字段：

- `scheduleCount`、`totalSeats`、`validTickets`、`averageOccupancyRate`、`lowOccupancyCount`：按座位数加权的汇总。
- `schedules`：标准 `PageView`；项目字段为 `scheduleId`、`routeId`、`routeName`、`shipId`、`shipName`、`shipType`、`departTime`、`status`、`totalSeats`、`validTickets`、`occupancyRate`、`lowOccupancy`。
- `byRoute`：`routeId`、`routeName`、`scheduleCount`、`totalSeats`、`validTickets`、`averageOccupancyRate`、`lowOccupancyCount`，按平均上座率倒序。
- `byTimeSlot`：固定三条 `MORNING / 早班 / 00:00-11:59`、`AFTERNOON / 午班 / 12:00-17:59`、`EVENING / 晚班 / 18:00-23:59`，并返回 `scheduleCount`、`totalSeats`、`validTickets`、`averageOccupancyRate`、`lowOccupancyCount`。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "dateFrom": "2026-11-14",
    "dateTo": "2026-12-13",
    "sort": "asc",
    "onlyLowOccupancy": false,
    "scheduleCount": 24,
    "totalSeats": 4800,
    "validTickets": 352,
    "averageOccupancyRate": 7.33,
    "lowOccupancyCount": 22,
    "schedules": { "total": 24, "page": 1, "size": 20, "items": [] },
    "byRoute": [],
    "byTimeSlot": [
      {
        "slot": "MORNING",
        "label": "早班",
        "timeRange": "00:00-11:59",
        "scheduleCount": 8,
        "totalSeats": 1600,
        "validTickets": 120,
        "averageOccupancyRate": 7.50,
        "lowOccupancyCount": 7
      }
    ]
  },
  "code": null
}
```

### 收入统计

`GET /api/admin/reports/revenue`

参数：`dateFrom`、`dateTo`、`granularity`（默认 `day`）。

响应字段：`dateFrom`、`dateTo`、`granularity`、`paidOrderCount`、`issuedTickets`、`refundedTickets`、`netRevenue`、`refundLoss`、`refundRate`、`trend`、`byRoute`、`byShipType`、`refundReasons`。

- `trend`：`bucket`、`startDate`、`endDate`、`netRevenue`、`refundLoss`、`refundedTickets`。
- `byRoute`：`routeId`、`routeName`、`orderCount`、`netRevenue`、`shareRate`；按净收入倒序。
- `byShipType`：`shipType`、`orderCount`、`netRevenue`、`shareRate`；按净收入倒序。
- `refundReasons`：`reason`、`refundedTickets`、`refundLoss`；按 `refundLoss` 降序、`refundedTickets` 降序、`reason` 升序排列。
- `refundRate = refundedTickets * 100 / issuedTickets`，分母为 0 时返回 `0.00`。因 `refundedTickets` 按 `refund_time` 归属、`issuedTickets` 按 `pay_time` 归属，窄查询区间内可能包含早于该区间支付订单的退票记录，此时 `refundRate` 允许高于 `100.00`。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "dateFrom": "2026-12-01",
    "dateTo": "2026-12-13",
    "granularity": "day",
    "paidOrderCount": 120,
    "issuedTickets": 380,
    "refundedTickets": 12,
    "netRevenue": 12680.00,
    "refundLoss": 560.00,
    "refundRate": 3.16,
    "trend": [],
    "byRoute": [],
    "byShipType": [],
    "refundReasons": []
  },
  "code": null
}
```

### 售票员业绩排行

`GET /api/admin/reports/sellers`

参数：`dateFrom`、`dateTo`。两者同时省略时返回全量 `v_seller_performance`（`filtered=false`）；成对传入时按区间聚合（`filtered=true`）。区间聚合采用双时间轴：`totalOrders` 按 `orders.create_time` 统计（包含全部订单状态）；`totalTickets`、`validTickets` 与 `totalRevenue` 按 `orders.pay_time` 统计并排除 `已取消` 订单。

响应 `data`：`filtered`、`dateFrom`、`dateTo`、`items`。`items` 字段为 `sellerId`、`username`、`sellerName`、`role`、`status`、`totalOrders`、`totalTickets`、`validTickets`、`totalRevenue`，按 `totalRevenue DESC, totalTickets DESC, totalOrders DESC, sellerId ASC` 排序。身份字段只来自 `UserDirectoryService` 的安全引用；缺失时 `username` / `role` / `status` 为 `null`，显示名回退 `v_seller_performance.seller_name` 或 `用户#sellerId`。

### 报表导出

`GET /api/admin/reports/export`

参数：`type`（必填：`sales` / `occupancy` / `revenue` / `sellers`）、`dateFrom`、`dateTo`、`granularity`（默认 `day`，用于收入报表）。

成功返回 HTTP `200`：

- `Content-Type: text/csv; charset=UTF-8`
- `Content-Disposition: attachment; filename="ferry-report-<type>-<scope>.csv"`
- `<scope>` 为 `dateFrom_dateTo`；全量 `sellers` 为 `all`。
- 文件以 UTF-8 BOM 开头、CRLF 行尾，并遵循 RFC 4180 引号转义。
- 文本单元格若以制表符、回车或换行开头，或跳过前导空白后以 `=`、`+`、`-`、`@` 开头，前置单引号防止表格公式注入；数字、金额、日期使用固定格式器，不加单引号。
- `sales` / `occupancy` 导出该日期区间全部活跃班次，不受页面大小 20 截断；导出内容不包含手机号、身份证号或密码。

常用表头：

| `type` | 表头 |
|---|---|
| `sales` | `scheduleId,routeId,routeName,shipId,shipName,shipType,departTime,status,totalSeats,validTickets,issuedTickets,refundedTickets,orderNetRevenue,occupancyRate,lowOccupancy` |
| `occupancy` | `scheduleId,routeId,routeName,shipId,shipName,shipType,departTime,status,totalSeats,validTickets,occupancyRate,lowOccupancy` |
| `sellers` | `sellerId,username,sellerName,role,status,totalOrders,totalTickets,validTickets,totalRevenue` |
| `revenue` | `metric,value` 摘要后接趋势、航线、船型、退票原因分区 |

### 个人业绩

`GET /api/seller/performance`

参数：`dateFrom`、`dateTo`（可选，规则见通用参数）、`sellerId`（可选但传入即拒绝）、`userId`（可选但传入即拒绝）。登录人身份只取 `LoginUser.getId()`，管理员调用同样只读取本人代售业绩；不得信任请求中的身份参数。

响应 `data` 字段：`sellerId`、`username`、`sellerName`、`role`、`status`、`filtered`、`allTime`、`period`、`dailyTrend`。

- `allTime`：`totalOrders`、`totalTickets`、`validTickets`、`totalRevenue`，直查全量 `v_seller_performance`。
- `period`：`dateFrom`、`dateTo`、`totalOrders`、`totalTickets`、`validTickets`、`totalRevenue`，按查询区间或默认近 30 天；其中 `totalOrders` 按 `orders.create_time` 统计（含全部订单状态），`totalTickets`、`validTickets`、`totalRevenue` 按 `orders.pay_time` 统计并排除 `已取消` 订单。
- `dailyTrend`：覆盖 `period.dateFrom..period.dateTo` 每个日期，字段为 `date`、`paidOrderCount`、`issuedTickets`、`validTickets`、`netRevenue`，零值补桶；所有字段（含 `paidOrderCount`）均按 `orders.pay_time` 统计并排除 `已取消` 订单。
- 零业绩用户返回全 `0` / `0.00`，不返回 404。

```json
{
  "success": true,
  "message": "操作成功",
  "data": {
    "sellerId": 7,
    "username": "seller-7",
    "sellerName": "张三",
    "role": "SELLER",
    "status": "ACTIVE",
    "filtered": false,
    "allTime": {
      "totalOrders": 0,
      "totalTickets": 0,
      "validTickets": 0,
      "totalRevenue": 0.00
    },
    "period": {
      "dateFrom": "2026-11-14",
      "dateTo": "2026-12-13",
      "totalOrders": 0,
      "totalTickets": 0,
      "validTickets": 0,
      "totalRevenue": 0.00
    },
    "dailyTrend": []
  },
  "code": null
}
```

### 错误响应

| HTTP | `code` | 典型场景 |
|---|---|---|
| `400` | `VALIDATION_ERROR` | 日期半边/倒置/超过 366 天、非法 `granularity` / `sort` / `type`、分页越界、传入 `sellerId` / `userId` |
| `401` | `NOT_LOGGED_IN` | 未登录或会话失效 |
| `403` | `FORBIDDEN` | 非管理员访问 `/api/admin/reports/**`，或乘客访问 `/api/seller/performance` |

```json
{
  "success": false,
  "message": "dateFrom 与 dateTo 必须同时传入或同时省略",
  "data": null,
  "code": "VALIDATION_ERROR"
}
```
