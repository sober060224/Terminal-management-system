"""M5 report API, independent-SQL, CSV and privacy acceptance checks."""

import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, timedelta
from decimal import Decimal, ROUND_HALF_UP

from m5_fixture import BASE, TODAY, Client, build_fixture, cleanup_fixture, login, sql_rows, sql_scalar

try:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
except Exception:
    pass

CENT = Decimal("0.01")
ZERO = Decimal("0.00")
failures = []
assertions = 0
response_texts = []

SALES_HEADER = (
    "scheduleId,routeId,routeName,shipId,shipName,shipType,departTime,status,totalSeats,"
    "validTickets,issuedTickets,refundedTickets,orderNetRevenue,occupancyRate,lowOccupancy"
)
OCCUPANCY_HEADER = (
    "scheduleId,routeId,routeName,shipId,shipName,shipType,departTime,status,totalSeats,"
    "validTickets,occupancyRate,lowOccupancy"
)
REVENUE_HEADER = "metric,value"
SELLERS_HEADER = (
    "sellerId,username,sellerName,role,status,totalOrders,totalTickets,validTickets,totalRevenue"
)


def check(label, actual, expected):
    global assertions
    assertions += 1
    ok = actual == expected
    if not ok:
        failures.append(f"{label}: got={actual!r} want={expected!r}")
        print(f"FAIL {label} | got={actual!r} | want={expected!r}")
    else:
        print(f"PASS {label}")


def check_contains(label, actual, expected):
    global assertions
    assertions += 1
    ok = expected in actual
    if not ok:
        failures.append(f"{label}: {expected!r} not found in {actual!r}")
        print(f"FAIL {label} | missing={expected!r}")
    else:
        print(f"PASS {label}")


def check_float(label, actual, expected):
    similar = abs(float(actual) - float(expected)) < 0.000001
    check(label, similar, True)


def money(value):
    if value is None or value == "" or value == "\\N":
        return ZERO
    return Decimal(str(value)).quantize(CENT, rounding=ROUND_HALF_UP)


def money_text(value):
    return format(money(value), ".2f")


def rate(numerator, denominator):
    numerator = int(numerator or 0)
    denominator = int(denominator or 0)
    if denominator <= 0:
        return ZERO
    return (Decimal(numerator) * Decimal(100) / Decimal(denominator)).quantize(
        CENT, rounding=ROUND_HALF_UP
    )


def rate_text(numerator, denominator):
    return format(rate(numerator, denominator), ".2f")


def as_int(value):
    return int(value or 0)


def as_text(value):
    return None if value is None or value == "\\N" else str(value)


def sql_quote(value):
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


def data_of(body):
    return body.get("data") if isinstance(body, dict) else None


def path_with_params(path, params=None):
    if not params:
        return path
    pairs = []
    for key, value in params.items():
        if value is None:
            continue
        pairs.append((key, str(value).lower() if isinstance(value, bool) else str(value)))
    return path + ("?" + urllib.parse.urlencode(pairs) if pairs else "")


def api_get(client, path, params=None, collect=True):
    status, body = client.get(path_with_params(path, params))
    if collect and isinstance(body, (dict, list)):
        response_texts.append(json.dumps(body, ensure_ascii=False, separators=(",", ":")))
    return status, body


def get_data(label, client, path, params=None):
    status, body = api_get(client, path, params)
    check(f"{label} HTTP 200", status, 200)
    data = data_of(body)
    if not isinstance(data, dict):
        failures.append(f"{label}: response data is not an object: {body!r}")
        print(f"FAIL {label} | response data is not an object")
        return {}
    return data


def raw_get(client, path, params=None):
    url = BASE + path_with_params(path, params)
    request = urllib.request.Request(url, method="GET")
    try:
        response = client.opener.open(request)
        body = response.read()
        status = response.status
        headers = {key.lower(): value for key, value in response.headers.items()}
    except urllib.error.HTTPError as exc:
        status = exc.code
        body = exc.read()
        headers = {key.lower(): value for key, value in exc.headers.items()}
    return status, headers, body


def check_error_validation(label, client, path, params=None):
    status, body = api_get(client, path, params)
    check(f"{label} HTTP 400", status, 400)
    check(f"{label} code", body.get("code") if isinstance(body, dict) else None, "VALIDATION_ERROR")


def check_status_only(label, client, path, params=None, expected=200):
    status, _ = api_get(client, path, params, collect=False)
    check(f"{label} HTTP {expected}", status, expected)


def row_int(row, index):
    return int(row[index])


def row_money(row, index):
    return money_text(row[index])


def schedule_metrics_sql(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    return f"""
        SELECT
            sch.id AS schedule_id,
            sch.route_id AS route_id,
            COALESCE(NULLIF(TRIM(r.route_name), ''), '未知航线') AS route_name,
            sch.ship_id AS ship_id,
            COALESCE(NULLIF(TRIM(sh.ship_name), ''), '未知船舶') AS ship_name,
            COALESCE(NULLIF(TRIM(sh.ship_type), ''), '未知船型') AS ship_type,
            DATE_FORMAT(sch.depart_time, '%Y-%m-%dT%H:%i:%s') AS depart_time,
            sch.status AS schedule_status,
            sch.total_seats AS total_seats,
            (SELECT COUNT(*) FROM ticket tv
              WHERE tv.schedule_id = sch.id
                AND tv.status IN ('已支付', '已检票', '已完成')) AS valid_tickets,
            (SELECT COUNT(*) FROM ticket ti
              WHERE ti.schedule_id = sch.id
                AND ti.status IN ('已支付', '已检票', '已完成', '已退票')) AS issued_tickets,
            (SELECT COUNT(*) FROM ticket tr
              WHERE tr.schedule_id = sch.id
                AND tr.status = '已退票'
                AND COALESCE(tr.refund_reason, '') <> '改签') AS refunded_tickets,
            (SELECT COALESCE(SUM(o.total_amount), 0)
               FROM orders o
              WHERE o.schedule_id = sch.id
                AND o.pay_time IS NOT NULL
                AND o.status <> '已取消') AS order_net_revenue,
            HOUR(sch.depart_time) AS depart_hour
        FROM schedule sch
        LEFT JOIN route r ON r.id = sch.route_id
        LEFT JOIN ship sh ON sh.id = sch.ship_id
        WHERE sch.deleted = 0
          AND sch.status NOT IN ('待发布', '已取消')
          AND sch.depart_time >= {sql_quote(start)}
          AND sch.depart_time < {sql_quote(end)}
    """


def expected_overview(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    paid = sql_rows(
        f"SELECT COUNT(*), COALESCE(SUM(o.total_amount), 0) FROM orders o "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)};"
    )[0]
    tickets = sql_rows(
        f"SELECT "
        f"COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成') THEN 1 ELSE 0 END), 0), "
        f"COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成', '已退票') THEN 1 ELSE 0 END), 0) "
        f"FROM ticket t JOIN orders o ON o.id=t.order_id "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)};"
    )[0]
    refunds = sql_rows(
        f"SELECT COUNT(*), COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0) FROM ticket t "
        f"WHERE t.status='已退票' AND COALESCE(t.refund_reason, '') <> '改签' "
        f"AND t.refund_time IS NOT NULL AND t.refund_time >= {sql_quote(start)} "
        f"AND t.refund_time < {sql_quote(end)};"
    )[0]
    schedules = sql_rows(
        "SELECT COUNT(*), COALESCE(SUM(s.total_seats), 0), COALESCE(SUM(s.valid_tickets), 0), "
        "COALESCE(SUM(CASE WHEN s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats THEN 1 ELSE 0 END), 0) "
        "FROM (" + schedule_metrics_sql(date_from, date_to) + ") s;"
    )[0]
    valid = as_int(tickets[0])
    seats = as_int(schedules[1])
    return {
        "dateFrom": date_from.isoformat(),
        "dateTo": date_to.isoformat(),
        "paidOrderCount": as_int(paid[0]),
        "validTickets": valid,
        "issuedTickets": as_int(tickets[1]),
        "refundedTickets": as_int(refunds[0]),
        "netRevenue": money_text(paid[1]),
        "refundLoss": money_text(refunds[1]),
        "scheduleCount": as_int(schedules[0]),
        "totalSeats": seats,
        "scheduleValidTickets": as_int(schedules[2]),
        "averageOccupancyRate": rate_text(schedules[2], seats),
        "lowOccupancyCount": as_int(schedules[3]),
    }


def build_buckets(date_from, date_to, granularity):
    buckets = []
    if granularity == "day":
        current = date_from
        while current <= date_to:
            buckets.append((current.isoformat(), current, current))
            current += timedelta(days=1)
    elif granularity == "week":
        cursor = date_from - timedelta(days=date_from.weekday())
        while cursor <= date_to:
            end = cursor + timedelta(days=6)
            clipped_start = max(cursor, date_from)
            clipped_end = min(end, date_to)
            iso = cursor.isocalendar()
            buckets.append((f"{iso.year:04d}-W{iso.week:02d}", clipped_start, clipped_end))
            cursor += timedelta(days=7)
    elif granularity == "month":
        cursor = date(date_from.year, date_from.month, 1)
        while cursor <= date_to:
            if cursor.month == 12:
                next_month = date(cursor.year + 1, 1, 1)
            else:
                next_month = date(cursor.year, cursor.month + 1, 1)
            end = next_month - timedelta(days=1)
            buckets.append((f"{cursor.year:04d}-{cursor.month:02d}", max(cursor, date_from), min(end, date_to)))
            cursor = next_month
    else:
        raise ValueError(granularity)
    return buckets


def daily_sales_map(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    days = {}
    for raw_date, revenue in sql_rows(
        f"SELECT DATE_FORMAT(o.pay_time, '%Y-%m-%d'), COALESCE(SUM(o.total_amount), 0) "
        f"FROM orders o WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"GROUP BY DATE_FORMAT(o.pay_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [0, 0, 0, ZERO])
        days[raw_date][3] = money(revenue)
    for raw_date, valid, issued in sql_rows(
        f"SELECT DATE_FORMAT(o.pay_time, '%Y-%m-%d'), "
        f"COALESCE(SUM(CASE WHEN t.status IN ('已支付','已检票','已完成') THEN 1 ELSE 0 END), 0), "
        f"COALESCE(SUM(CASE WHEN t.status IN ('已支付','已检票','已完成','已退票') THEN 1 ELSE 0 END), 0) "
        f"FROM ticket t JOIN orders o ON o.id=t.order_id "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"GROUP BY DATE_FORMAT(o.pay_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [0, 0, 0, ZERO])
        days[raw_date][0] = as_int(valid)
        days[raw_date][1] = as_int(issued)
    for raw_date, count in sql_rows(
        f"SELECT DATE_FORMAT(t.refund_time, '%Y-%m-%d'), COUNT(*) FROM ticket t "
        f"WHERE t.status='已退票' AND COALESCE(t.refund_reason, '') <> '改签' "
        f"AND t.refund_time IS NOT NULL AND t.refund_time >= {sql_quote(start)} "
        f"AND t.refund_time < {sql_quote(end)} GROUP BY DATE_FORMAT(t.refund_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [0, 0, 0, ZERO])
        days[raw_date][2] = as_int(count)
    return days


def expected_sales_trend(date_from, date_to, granularity):
    days = daily_sales_map(date_from, date_to)
    result = []
    for label, start, end in build_buckets(date_from, date_to, granularity):
        valid = issued = refunded = 0
        net = ZERO
        current = start
        while current <= end:
            values = days.get(current.isoformat())
            if values:
                valid += values[0]
                issued += values[1]
                refunded += values[2]
                net += values[3]
            current += timedelta(days=1)
        result.append(
            {
                "bucket": label,
                "startDate": start.isoformat(),
                "endDate": end.isoformat(),
                "validTickets": valid,
                "issuedTickets": issued,
                "refundedTickets": refunded,
                "netRevenue": money_text(net),
            }
        )
    return result

def expected_schedule_sales(date_from, date_to):
    rows = sql_rows(
        "SELECT s.schedule_id, s.route_id, s.route_name, s.ship_id, s.ship_name, s.ship_type, "
        "s.depart_time, s.schedule_status, s.total_seats, s.valid_tickets, s.issued_tickets, "
        "s.refunded_tickets, s.order_net_revenue FROM ("
        + schedule_metrics_sql(date_from, date_to)
        + ") s ORDER BY s.depart_time DESC, s.schedule_id DESC;"
    )
    result = []
    for row in rows:
        total_seats = row_int(row, 8)
        valid_tickets = row_int(row, 9)
        result.append(
            {
                "scheduleId": row_int(row, 0),
                "routeId": row_int(row, 1),
                "routeName": row[2],
                "shipId": row_int(row, 3),
                "shipName": row[4],
                "shipType": row[5],
                "departTime": row[6],
                "status": row[7],
                "totalSeats": total_seats,
                "validTickets": valid_tickets,
                "issuedTickets": row_int(row, 10),
                "refundedTickets": row_int(row, 11),
                "orderNetRevenue": money_text(row[12]),
                "occupancyRate": rate_text(valid_tickets, total_seats),
                "lowOccupancy": total_seats > 0 and valid_tickets * 2 < total_seats,
            }
        )
    return result


def expected_route_sales(date_from, date_to):
    rows = sql_rows(
        "SELECT s.route_id, s.route_name, COUNT(*), COALESCE(SUM(s.total_seats), 0), "
        "COALESCE(SUM(s.valid_tickets), 0), COALESCE(SUM(s.issued_tickets), 0), "
        "COALESCE(SUM(s.refunded_tickets), 0), COALESCE(SUM(s.order_net_revenue), 0) "
        "FROM (" + schedule_metrics_sql(date_from, date_to) + ") s "
        "GROUP BY s.route_id, s.route_name;"
    )
    result = []
    for row in rows:
        result.append(
            {
                "routeId": row_int(row, 0),
                "routeName": row[1],
                "scheduleCount": row_int(row, 2),
                "totalSeats": row_int(row, 3),
                "validTickets": row_int(row, 4),
                "issuedTickets": row_int(row, 5),
                "refundedTickets": row_int(row, 6),
                "orderNetRevenue": money_text(row[7]),
            }
        )
    result.sort(key=lambda item: (-item["validTickets"], -money(item["orderNetRevenue"]), item["routeId"]))
    return result


def expected_occupancy_aggregate(date_from, date_to, only_low):
    where = " WHERE s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats" if only_low else ""
    row = sql_rows(
        "SELECT COUNT(*), COALESCE(SUM(s.total_seats), 0), COALESCE(SUM(s.valid_tickets), 0), "
        "COALESCE(SUM(CASE WHEN s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats THEN 1 ELSE 0 END), 0) "
        "FROM (" + schedule_metrics_sql(date_from, date_to) + ") s" + where + ";"
    )[0]
    return {
        "scheduleCount": row_int(row, 0),
        "totalSeats": row_int(row, 1),
        "validTickets": row_int(row, 2),
        "averageOccupancyRate": rate_text(row[2], row[1]),
        "lowOccupancyCount": row_int(row, 3),
    }


def expected_occupancy_schedules(date_from, date_to, sort, only_low):
    where = " WHERE s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats" if only_low else ""
    direction = "DESC" if sort == "desc" else "ASC"
    rows = sql_rows(
        "SELECT s.schedule_id, s.route_id, s.route_name, s.ship_id, s.ship_name, s.ship_type, "
        "s.depart_time, s.schedule_status, s.total_seats, s.valid_tickets "
        "FROM (" + schedule_metrics_sql(date_from, date_to) + ") s" + where
        + " ORDER BY CASE WHEN s.total_seats <= 0 THEN 0.0 ELSE (s.valid_tickets * 1.000000 / s.total_seats) END "
        + direction + f", s.valid_tickets {direction}, s.depart_time DESC, s.schedule_id DESC;"
    )
    result = []
    for row in rows:
        total_seats = row_int(row, 8)
        valid_tickets = row_int(row, 9)
        result.append(
            {
                "scheduleId": row_int(row, 0),
                "routeId": row_int(row, 1),
                "routeName": row[2],
                "shipId": row_int(row, 3),
                "shipName": row[4],
                "shipType": row[5],
                "departTime": row[6],
                "status": row[7],
                "totalSeats": total_seats,
                "validTickets": valid_tickets,
                "occupancyRate": rate_text(valid_tickets, total_seats),
                "lowOccupancy": total_seats > 0 and valid_tickets * 2 < total_seats,
            }
        )
    return result


def expected_occupancy_by_route(date_from, date_to, only_low):
    where = " WHERE s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats" if only_low else ""
    rows = sql_rows(
        "SELECT s.route_id, s.route_name, COUNT(*), COALESCE(SUM(s.total_seats), 0), "
        "COALESCE(SUM(s.valid_tickets), 0), "
        "COALESCE(SUM(CASE WHEN s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats THEN 1 ELSE 0 END), 0) "
        "FROM (" + schedule_metrics_sql(date_from, date_to) + ") s" + where
        + " GROUP BY s.route_id, s.route_name;"
    )
    result = []
    for row in rows:
        result.append(
            {
                "routeId": row_int(row, 0),
                "routeName": row[1],
                "scheduleCount": row_int(row, 2),
                "totalSeats": row_int(row, 3),
                "validTickets": row_int(row, 4),
                "averageOccupancyRate": rate_text(row[4], row[3]),
                "lowOccupancyCount": row_int(row, 5),
            }
        )
    result.sort(
        key=lambda item: (
            -Decimal(item["averageOccupancyRate"]),
            -item["validTickets"],
            item["routeId"],
        )
    )
    return result


def expected_time_slots(date_from, date_to, only_low):
    where = " WHERE s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats" if only_low else ""
    rows = sql_rows(
        "SELECT s.depart_hour, COUNT(*), COALESCE(SUM(s.total_seats), 0), "
        "COALESCE(SUM(s.valid_tickets), 0), "
        "COALESCE(SUM(CASE WHEN s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats THEN 1 ELSE 0 END), 0) "
        "FROM (" + schedule_metrics_sql(date_from, date_to) + ") s" + where
        + " GROUP BY s.depart_hour;"
    )
    hourly = {row_int(row, 0): row for row in rows}
    result = []
    for slot, label, time_range, start_hour, end_hour in (
        ("MORNING", "早班", "00:00-11:59", 0, 11),
        ("AFTERNOON", "午班", "12:00-17:59", 12, 17),
        ("EVENING", "晚班", "18:00-23:59", 18, 23),
    ):
        schedules = seats = valid = low = 0
        for hour in range(start_hour, end_hour + 1):
            row = hourly.get(hour)
            if row:
                schedules += row_int(row, 1)
                seats += row_int(row, 2)
                valid += row_int(row, 3)
                low += row_int(row, 4)
        result.append(
            {
                "slot": slot,
                "label": label,
                "timeRange": time_range,
                "scheduleCount": schedules,
                "totalSeats": seats,
                "validTickets": valid,
                "averageOccupancyRate": rate_text(valid, seats),
                "lowOccupancyCount": low,
            }
        )
    return result


def expected_revenue_totals(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    paid = sql_rows(
        f"SELECT COUNT(*), COALESCE(SUM(o.total_amount), 0) FROM orders o "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)};"
    )[0]
    issued = sql_scalar(
        f"SELECT COUNT(*) FROM ticket t JOIN orders o ON o.id=t.order_id "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"AND t.status IN ('已支付','已检票','已完成','已退票');"
    )
    refunds = sql_rows(
        f"SELECT COUNT(*), COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0) FROM ticket t "
        f"WHERE t.status='已退票' AND COALESCE(t.refund_reason, '') <> '改签' "
        f"AND t.refund_time IS NOT NULL AND t.refund_time >= {sql_quote(start)} "
        f"AND t.refund_time < {sql_quote(end)};"
    )[0]
    return {
        "paidOrderCount": row_int(paid, 0),
        "issuedTickets": as_int(issued),
        "refundedTickets": row_int(refunds, 0),
        "netRevenue": money_text(paid[1]),
        "refundLoss": money_text(refunds[1]),
        "refundRate": rate_text(refunds[0], issued),
    }


def expected_revenue_trend(date_from, date_to, granularity):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    days = {}
    for raw_date, net in sql_rows(
        f"SELECT DATE_FORMAT(o.pay_time, '%Y-%m-%d'), COALESCE(SUM(o.total_amount), 0) "
        f"FROM orders o WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"GROUP BY DATE_FORMAT(o.pay_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [ZERO, ZERO, 0])
        days[raw_date][0] = money(net)
    for raw_date, count, loss in sql_rows(
        f"SELECT DATE_FORMAT(t.refund_time, '%Y-%m-%d'), COUNT(*), "
        f"COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0) FROM ticket t "
        f"WHERE t.status='已退票' AND COALESCE(t.refund_reason, '') <> '改签' "
        f"AND t.refund_time IS NOT NULL AND t.refund_time >= {sql_quote(start)} "
        f"AND t.refund_time < {sql_quote(end)} GROUP BY DATE_FORMAT(t.refund_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [ZERO, ZERO, 0])
        days[raw_date][1] = money(loss)
        days[raw_date][2] = as_int(count)

    result = []
    for label, bucket_start, bucket_end in build_buckets(date_from, date_to, granularity):
        net = loss = ZERO
        refunded = 0
        current = bucket_start
        while current <= bucket_end:
            values = days.get(current.isoformat())
            if values:
                net += values[0]
                loss += values[1]
                refunded += values[2]
            current += timedelta(days=1)
        result.append(
            {
                "bucket": label,
                "startDate": bucket_start.isoformat(),
                "endDate": bucket_end.isoformat(),
                "netRevenue": money_text(net),
                "refundLoss": money_text(loss),
                "refundedTickets": refunded,
            }
        )
    return result


def expected_revenue_by_route(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    rows = sql_rows(
        f"SELECT sch.route_id, COALESCE(NULLIF(TRIM(r.route_name), ''), '未知航线'), "
        f"COUNT(o.id), COALESCE(SUM(o.total_amount), 0) "
        f"FROM orders o LEFT JOIN schedule sch ON sch.id=o.schedule_id "
        f"LEFT JOIN route r ON r.id=sch.route_id "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"GROUP BY sch.route_id, COALESCE(NULLIF(TRIM(r.route_name), ''), '未知航线');"
    )
    total_net = money(rows and sum(money(row[3]) for row in rows) or ZERO)
    result = []
    for row in rows:
        net = money(row[3])
        result.append(
            {
                "routeId": row_int(row, 0),
                "routeName": row[1],
                "orderCount": row_int(row, 2),
                "netRevenue": money_text(net),
                "shareRate": format((net * Decimal(100) / total_net).quantize(CENT, rounding=ROUND_HALF_UP), ".2f")
                if total_net
                else "0.00",
            }
        )
    result.sort(key=lambda item: (-money(item["netRevenue"]), -item["orderCount"], item["routeId"]))
    return result


def expected_revenue_by_ship_type(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    rows = sql_rows(
        f"SELECT COALESCE(NULLIF(TRIM(sh.ship_type), ''), '未知船型'), COUNT(o.id), "
        f"COALESCE(SUM(o.total_amount), 0) FROM orders o "
        f"LEFT JOIN schedule sch ON sch.id=o.schedule_id LEFT JOIN ship sh ON sh.id=sch.ship_id "
        f"WHERE o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"GROUP BY COALESCE(NULLIF(TRIM(sh.ship_type), ''), '未知船型');"
    )
    total_net = money(rows and sum(money(row[2]) for row in rows) or ZERO)
    result = []
    for row in rows:
        net = money(row[2])
        result.append(
            {
                "shipType": row[0],
                "orderCount": row_int(row, 1),
                "netRevenue": money_text(net),
                "shareRate": format((net * Decimal(100) / total_net).quantize(CENT, rounding=ROUND_HALF_UP), ".2f")
                if total_net
                else "0.00",
            }
        )
    result.sort(key=lambda item: (-money(item["netRevenue"]), -item["orderCount"], item["shipType"]))
    return result


def expected_refund_reasons(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    rows = sql_rows(
        f"SELECT CASE WHEN t.refund_reason IS NULL OR TRIM(t.refund_reason)='' THEN '未填写原因' "
        f"ELSE TRIM(t.refund_reason) END AS reason, COUNT(*), "
        f"COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0) FROM ticket t "
        f"WHERE t.status='已退票' AND COALESCE(t.refund_reason, '') <> '改签' "
        f"AND t.refund_time IS NOT NULL AND t.refund_time >= {sql_quote(start)} "
        f"AND t.refund_time < {sql_quote(end)} GROUP BY reason;"
    )
    result = [
        {
            "reason": row[0],
            "refundedTickets": row_int(row, 1),
            "refundLoss": money_text(row[2]),
        }
        for row in rows
    ]
    result.sort(key=lambda item: (-money(item["refundLoss"]), -item["refundedTickets"], item["reason"]))
    return result


def expected_seller_all():
    rows = sql_rows(
        "SELECT v.seller_id, v.seller_name, v.total_orders, v.total_tickets, v.total_revenue, "
        "u.username, u.name, u.role, u.status, "
        "(SELECT COUNT(*) FROM ticket t JOIN orders o ON o.id=t.order_id "
        " WHERE o.seller_id=v.seller_id AND t.status IN ('已支付','已检票','已完成')) AS valid_tickets "
        "FROM v_seller_performance v LEFT JOIN user u ON u.id=v.seller_id;"
    )
    result = []
    for row in rows:
        seller_id = row_int(row, 0)
        seller_name = row[6] if row[6] not in (None, "\\N") else row[1]
        if not seller_name or seller_name == "\\N":
            seller_name = f"用户#{seller_id}"
        result.append(
            {
                "sellerId": seller_id,
                "username": as_text(row[5]),
                "sellerName": seller_name,
                "role": as_text(row[7]),
                "status": as_text(row[8]),
                "totalOrders": row_int(row, 2),
                "totalTickets": row_int(row, 3),
                "validTickets": row_int(row, 9),
                "totalRevenue": money_text(row[4]),
            }
        )
    result.sort(
        key=lambda item: (
            -money(item["totalRevenue"]),
            -item["totalTickets"],
            -item["totalOrders"],
            item["sellerId"],
        )
    )
    return result


def expected_seller_filtered(date_from, date_to):
    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    rows = sql_rows(
        f"SELECT u.id, u.name, "
        f"(SELECT COUNT(*) FROM orders o1 WHERE o1.seller_id=u.id "
        f" AND o1.create_time >= {sql_quote(start)} AND o1.create_time < {sql_quote(end)}), "
        f"(SELECT COUNT(*) FROM ticket t2 JOIN orders o2 ON o2.id=t2.order_id "
        f" WHERE o2.seller_id=u.id AND o2.pay_time >= {sql_quote(start)} AND o2.pay_time < {sql_quote(end)} "
        f" AND o2.status <> '已取消' AND t2.status IN ('已支付','已检票','已完成','已退票')), "
        f"(SELECT COUNT(*) FROM ticket t4 JOIN orders o4 ON o4.id=t4.order_id "
        f" WHERE o4.seller_id=u.id AND o4.pay_time >= {sql_quote(start)} AND o4.pay_time < {sql_quote(end)} "
        f" AND o4.status <> '已取消' AND t4.status IN ('已支付','已检票','已完成')), "
        f"(SELECT COALESCE(SUM(o3.total_amount), 0) FROM orders o3 "
        f" WHERE o3.seller_id=u.id AND o3.pay_time >= {sql_quote(start)} AND o3.pay_time < {sql_quote(end)} "
        f" AND o3.status <> '已取消'), u.username, u.role, u.status "
        f"FROM user u WHERE u.role='SELLER' OR EXISTS "
        f"(SELECT 1 FROM orders ox WHERE ox.seller_id=u.id);"
    )
    result = []
    for row in rows:
        result.append(
            {
                "sellerId": row_int(row, 0),
                "username": as_text(row[6]),
                "sellerName": row[1],
                "role": as_text(row[7]),
                "status": as_text(row[8]),
                "totalOrders": row_int(row, 2),
                "totalTickets": row_int(row, 3),
                "validTickets": row_int(row, 4),
                "totalRevenue": money_text(row[5]),
            }
        )
    result.sort(
        key=lambda item: (
            -money(item["totalRevenue"]),
            -item["totalTickets"],
            -item["totalOrders"],
            item["sellerId"],
        )
    )
    return result


def expected_personal(seller_id, date_from, date_to):
    matched = next((item for item in expected_seller_all() if item["sellerId"] == seller_id), None)
    period = next((item for item in expected_seller_filtered(date_from, date_to) if item["sellerId"] == seller_id), None)
    user_row = sql_rows(
        f"SELECT username, name, role, status FROM user WHERE id={seller_id};"
    )
    if user_row:
        user = user_row[0]
        seller_name = user[1]
        username = user[0]
        role = user[2]
        status = user[3]
    else:
        seller_name = matched["sellerName"] if matched else f"用户#{seller_id}"
        username = None
        role = None
        status = None

    start = f"{date_from} 00:00:00"
    end = f"{(date_to + timedelta(days=1))} 00:00:00"
    days = {}
    for raw_date, count, net in sql_rows(
        f"SELECT DATE_FORMAT(o.pay_time, '%Y-%m-%d'), COUNT(*), COALESCE(SUM(o.total_amount), 0) "
        f"FROM orders o WHERE o.seller_id={seller_id} AND o.pay_time IS NOT NULL "
        f"AND o.status <> '已取消' AND o.pay_time >= {sql_quote(start)} "
        f"AND o.pay_time < {sql_quote(end)} GROUP BY DATE_FORMAT(o.pay_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [0, 0, 0, ZERO])
        days[raw_date][0] = as_int(count)
        days[raw_date][3] = money(net)
    for raw_date, issued, valid in sql_rows(
        f"SELECT DATE_FORMAT(o.pay_time, '%Y-%m-%d'), "
        f"COALESCE(SUM(CASE WHEN t.status IN ('已支付','已检票','已完成','已退票') THEN 1 ELSE 0 END), 0), "
        f"COALESCE(SUM(CASE WHEN t.status IN ('已支付','已检票','已完成') THEN 1 ELSE 0 END), 0) "
        f"FROM ticket t JOIN orders o ON o.id=t.order_id WHERE o.seller_id={seller_id} "
        f"AND o.pay_time IS NOT NULL AND o.status <> '已取消' "
        f"AND o.pay_time >= {sql_quote(start)} AND o.pay_time < {sql_quote(end)} "
        f"GROUP BY DATE_FORMAT(o.pay_time, '%Y-%m-%d');"
    ):
        days.setdefault(raw_date, [0, 0, 0, ZERO])
        days[raw_date][1] = as_int(issued)
        days[raw_date][2] = as_int(valid)

    daily = []
    current = date_from
    while current <= date_to:
        values = days.get(current.isoformat(), [0, 0, 0, ZERO])
        daily.append(
            {
                "date": current.isoformat(),
                "paidOrderCount": values[0],
                "issuedTickets": values[1],
                "validTickets": values[2],
                "netRevenue": money_text(values[3]),
            }
        )
        current += timedelta(days=1)

    all_time = {
        "totalOrders": matched["totalOrders"] if matched else 0,
        "totalTickets": matched["totalTickets"] if matched else 0,
        "validTickets": matched["validTickets"] if matched else 0,
        "totalRevenue": matched["totalRevenue"] if matched else "0.00",
    }
    period_summary = {
        "dateFrom": date_from.isoformat(),
        "dateTo": date_to.isoformat(),
        "totalOrders": period["totalOrders"] if period else 0,
        "totalTickets": period["totalTickets"] if period else 0,
        "validTickets": period["validTickets"] if period else 0,
        "totalRevenue": period["totalRevenue"] if period else "0.00",
    }
    return {
        "sellerId": seller_id,
        "username": username,
        "sellerName": seller_name,
        "role": role,
        "status": status,
        "filtered": True,
        "allTime": all_time,
        "period": period_summary,
        "dailyTrend": daily,
    }
def canon_overview(data):
    return {
        "dateFrom": data.get("dateFrom"),
        "dateTo": data.get("dateTo"),
        "paidOrderCount": as_int(data.get("paidOrderCount")),
        "validTickets": as_int(data.get("validTickets")),
        "issuedTickets": as_int(data.get("issuedTickets")),
        "refundedTickets": as_int(data.get("refundedTickets")),
        "netRevenue": money_text(data.get("netRevenue")),
        "refundLoss": money_text(data.get("refundLoss")),
        "scheduleCount": as_int(data.get("scheduleCount")),
        "totalSeats": as_int(data.get("totalSeats")),
        "scheduleValidTickets": as_int(data.get("scheduleValidTickets")),
        "averageOccupancyRate": format(money(data.get("averageOccupancyRate")), ".2f"),
        "lowOccupancyCount": as_int(data.get("lowOccupancyCount")),
    }


def canon_trend(items):
    return [
        {
            "bucket": item.get("bucket"),
            "startDate": item.get("startDate"),
            "endDate": item.get("endDate"),
            "validTickets": as_int(item.get("validTickets")),
            "issuedTickets": as_int(item.get("issuedTickets")),
            "refundedTickets": as_int(item.get("refundedTickets")),
            "netRevenue": money_text(item.get("netRevenue")),
        }
        for item in (items or [])
    ]


def canon_route_sales(items):
    return [
        {
            "routeId": as_int(item.get("routeId")),
            "routeName": item.get("routeName"),
            "scheduleCount": as_int(item.get("scheduleCount")),
            "totalSeats": as_int(item.get("totalSeats")),
            "validTickets": as_int(item.get("validTickets")),
            "issuedTickets": as_int(item.get("issuedTickets")),
            "refundedTickets": as_int(item.get("refundedTickets")),
            "orderNetRevenue": money_text(item.get("orderNetRevenue")),
        }
        for item in (items or [])
    ]


def canon_schedule_sales(items):
    return [
        {
            "scheduleId": as_int(item.get("scheduleId")),
            "routeId": as_int(item.get("routeId")),
            "routeName": item.get("routeName"),
            "shipId": as_int(item.get("shipId")),
            "shipName": item.get("shipName"),
            "shipType": item.get("shipType"),
            "departTime": item.get("departTime"),
            "status": item.get("status"),
            "totalSeats": as_int(item.get("totalSeats")),
            "validTickets": as_int(item.get("validTickets")),
            "issuedTickets": as_int(item.get("issuedTickets")),
            "refundedTickets": as_int(item.get("refundedTickets")),
            "orderNetRevenue": money_text(item.get("orderNetRevenue")),
            "occupancyRate": format(money(item.get("occupancyRate")), ".2f"),
            "lowOccupancy": bool(item.get("lowOccupancy")),
        }
        for item in (items or [])
    ]


def canon_page_sales(page):
    page = page or {}
    return {
        "total": as_int(page.get("total")),
        "page": as_int(page.get("page")),
        "size": as_int(page.get("size")),
        "items": canon_schedule_sales(page.get("items")),
    }


def canon_route_occupancy(items):
    return [
        {
            "routeId": as_int(item.get("routeId")),
            "routeName": item.get("routeName"),
            "scheduleCount": as_int(item.get("scheduleCount")),
            "totalSeats": as_int(item.get("totalSeats")),
            "validTickets": as_int(item.get("validTickets")),
            "averageOccupancyRate": format(money(item.get("averageOccupancyRate")), ".2f"),
            "lowOccupancyCount": as_int(item.get("lowOccupancyCount")),
        }
        for item in (items or [])
    ]


def canon_schedule_occupancy(items):
    return [
        {
            "scheduleId": as_int(item.get("scheduleId")),
            "routeId": as_int(item.get("routeId")),
            "routeName": item.get("routeName"),
            "shipId": as_int(item.get("shipId")),
            "shipName": item.get("shipName"),
            "shipType": item.get("shipType"),
            "departTime": item.get("departTime"),
            "status": item.get("status"),
            "totalSeats": as_int(item.get("totalSeats")),
            "validTickets": as_int(item.get("validTickets")),
            "occupancyRate": format(money(item.get("occupancyRate")), ".2f"),
            "lowOccupancy": bool(item.get("lowOccupancy")),
        }
        for item in (items or [])
    ]


def canon_time_slots(items):
    return [
        {
            "slot": item.get("slot"),
            "label": item.get("label"),
            "timeRange": item.get("timeRange"),
            "scheduleCount": as_int(item.get("scheduleCount")),
            "totalSeats": as_int(item.get("totalSeats")),
            "validTickets": as_int(item.get("validTickets")),
            "averageOccupancyRate": format(money(item.get("averageOccupancyRate")), ".2f"),
            "lowOccupancyCount": as_int(item.get("lowOccupancyCount")),
        }
        for item in (items or [])
    ]


def canon_revenue_trend(items):
    return [
        {
            "bucket": item.get("bucket"),
            "startDate": item.get("startDate"),
            "endDate": item.get("endDate"),
            "netRevenue": money_text(item.get("netRevenue")),
            "refundLoss": money_text(item.get("refundLoss")),
            "refundedTickets": as_int(item.get("refundedTickets")),
        }
        for item in (items or [])
    ]


def canon_route_revenue(items):
    return [
        {
            "routeId": as_int(item.get("routeId")),
            "routeName": item.get("routeName"),
            "orderCount": as_int(item.get("orderCount")),
            "netRevenue": money_text(item.get("netRevenue")),
            "shareRate": format(money(item.get("shareRate")), ".2f"),
        }
        for item in (items or [])
    ]


def canon_ship_type_revenue(items):
    return [
        {
            "shipType": item.get("shipType"),
            "orderCount": as_int(item.get("orderCount")),
            "netRevenue": money_text(item.get("netRevenue")),
            "shareRate": format(money(item.get("shareRate")), ".2f"),
        }
        for item in (items or [])
    ]


def canon_refund_reasons(items):
    return [
        {
            "reason": item.get("reason"),
            "refundedTickets": as_int(item.get("refundedTickets")),
            "refundLoss": money_text(item.get("refundLoss")),
        }
        for item in (items or [])
    ]


def canon_sellers(items):
    return [
        {
            "sellerId": as_int(item.get("sellerId")),
            "username": item.get("username"),
            "sellerName": item.get("sellerName"),
            "role": item.get("role"),
            "status": item.get("status"),
            "totalOrders": as_int(item.get("totalOrders")),
            "totalTickets": as_int(item.get("totalTickets")),
            "validTickets": as_int(item.get("validTickets")),
            "totalRevenue": money_text(item.get("totalRevenue")),
        }
        for item in (items or [])
    ]


def canon_personal(data):
    all_time = data.get("allTime") or {}
    period = data.get("period") or {}
    daily = []
    for item in data.get("dailyTrend") or []:
        daily.append(
            {
                "date": item.get("date"),
                "paidOrderCount": as_int(item.get("paidOrderCount")),
                "issuedTickets": as_int(item.get("issuedTickets")),
                "validTickets": as_int(item.get("validTickets")),
                "netRevenue": money_text(item.get("netRevenue")),
            }
        )
    return {
        "sellerId": as_int(data.get("sellerId")),
        "username": data.get("username"),
        "sellerName": data.get("sellerName"),
        "role": data.get("role"),
        "status": data.get("status"),
        "filtered": bool(data.get("filtered")),
        "allTime": {
            "totalOrders": as_int(all_time.get("totalOrders")),
            "totalTickets": as_int(all_time.get("totalTickets")),
            "validTickets": as_int(all_time.get("validTickets")),
            "totalRevenue": money_text(all_time.get("totalRevenue")),
        },
        "period": {
            "dateFrom": period.get("dateFrom"),
            "dateTo": period.get("dateTo"),
            "totalOrders": as_int(period.get("totalOrders")),
            "totalTickets": as_int(period.get("totalTickets")),
            "validTickets": as_int(period.get("validTickets")),
            "totalRevenue": money_text(period.get("totalRevenue")),
        },
        "dailyTrend": daily,
    }


def check_export(label, client, params, expected_header):
    status, headers, body = raw_get(client, "/api/admin/reports/export", params)
    check(f"{label} HTTP 200", status, 200)
    content_type = headers.get("content-type", "").lower()
    check_contains(f"{label} Content-Type text/csv", content_type, "text/csv")
    check_contains(f"{label} Content-Type UTF-8", content_type, "utf-8")
    disposition = headers.get("content-disposition", "")
    check_contains(f"{label} attachment filename", disposition, "attachment; filename=\"ferry-report-")
    check(f"{label} UTF-8 BOM", body.startswith(b"\xef\xbb\xbf"), True)
    if not body.startswith(b"\xef\xbb\xbf"):
        return
    text = body[3:].decode("utf-8")
    rest = text.replace("\r\n", "")
    check(f"{label} CRLF-only newlines", "\n" not in rest and "\r" not in rest, True)
    lines = text.split("\r\n")
    check(f"{label} header exact", lines[0], expected_header)
    check(f"{label} data non-empty", len([line for line in lines[1:] if line]) > 0, True)
    response_texts.append(text)


def run_checks(fixture):
    date_from = date.fromisoformat(fixture["dateFrom"])
    date_to = date.fromisoformat(fixture["dateTo"])
    date_params = {"dateFrom": date_from.isoformat(), "dateTo": date_to.isoformat()}
    expected_sellers = expected_seller_all()
    expected_filtered = expected_seller_filtered(date_from, date_to)

    anonymous = Client()
    admin = login(fixture["adminUsername"], fixture["adminPassword"])
    seller = login(fixture["sellerUsername"], fixture["sellerPassword"])
    passenger = login(fixture["passengerUsername"], fixture["passengerPassword"])

    admin_endpoints = [
        ("overview", "/api/admin/reports/overview", date_params),
        ("sales", "/api/admin/reports/sales", {**date_params, "granularity": "day", "page": 1, "size": 20}),
        ("occupancy", "/api/admin/reports/occupancy", {**date_params, "sort": "asc", "onlyLowOccupancy": False, "page": 1, "size": 20}),
        ("revenue", "/api/admin/reports/revenue", {**date_params, "granularity": "day"}),
        ("sellers", "/api/admin/reports/sellers", date_params),
        ("export", "/api/admin/reports/export", {**date_params, "type": "sales"}),
    ]
    seller_performance = ("seller-performance", "/api/seller/performance", date_params)

    for label, path, params in admin_endpoints + [seller_performance]:
        check_status_only(f"anonymous {label} 401", anonymous, path, params, 401)
        check_status_only(f"passenger {label} 403", passenger, path, params, 403)
    for label, path, params in admin_endpoints:
        check_status_only(f"seller {label} 403", seller, path, params, 403)
    for label, path, params in admin_endpoints + [seller_performance]:
        check_status_only(f"admin {label} 200", admin, path, params, 200)

    status, body = api_get(seller, "/api/seller/performance", date_params)
    check("seller performance own HTTP 200", status, 200)
    check("seller performance own sellerId", as_int(data_of(body).get("sellerId")), fixture["sellerUserId"])

    for actor_name, actor in (("seller", seller), ("admin", admin)):
        for query_key, other_value in (("sellerId", fixture["adminUserId"]), ("userId", fixture["sellerUserId"])):
            params = {**date_params, query_key: other_value}
            check_error_validation(
                f"{actor_name} reject performance {query_key}", actor, "/api/seller/performance", params
            )

    admin_personal = get_data("admin personal performance", admin, "/api/seller/performance")
    check(
        "admin personal performance only own allTime",
        canon_personal(admin_personal)["allTime"],
        {
            "totalOrders": 1,
            "totalTickets": 1,
            "validTickets": 1,
            "totalRevenue": "200.00",
        },
    )
    check(
        "admin personal performance only own period",
        canon_personal(admin_personal)["period"],
        {
            "dateFrom": (TODAY - timedelta(days=29)).isoformat(),
            "dateTo": TODAY.isoformat(),
            "totalOrders": 1,
            "totalTickets": 1,
            "validTickets": 1,
            "totalRevenue": "200.00",
        },
    )

    validation_cases = [
        ("dateFrom > dateTo", "/api/admin/reports/overview", {"dateFrom": date_to.isoformat(), "dateTo": date_from.isoformat()}),
        ("overview single dateFrom", "/api/admin/reports/overview", {"dateFrom": date_from.isoformat()}),
        ("sellers single dateFrom", "/api/admin/reports/sellers", {"dateFrom": date_from.isoformat()}),
        ("date range >366", "/api/admin/reports/overview", {"dateFrom": "2025-01-01", "dateTo": "2026-01-03"}),
        ("sales granularity", "/api/admin/reports/sales", {**date_params, "granularity": "year"}),
        ("revenue granularity", "/api/admin/reports/revenue", {**date_params, "granularity": "year"}),
        ("export granularity", "/api/admin/reports/export", {**date_params, "type": "sales", "granularity": "year"}),
        ("occupancy sort", "/api/admin/reports/occupancy", {**date_params, "sort": "invalid"}),
        ("sales page 0", "/api/admin/reports/sales", {**date_params, "page": 0}),
        ("sales size 0", "/api/admin/reports/sales", {**date_params, "size": 0}),
        ("sales size 101", "/api/admin/reports/sales", {**date_params, "size": 101}),
        ("occupancy page 0", "/api/admin/reports/occupancy", {**date_params, "page": 0}),
        ("occupancy size 0", "/api/admin/reports/occupancy", {**date_params, "size": 0}),
        ("occupancy size 101", "/api/admin/reports/occupancy", {**date_params, "size": 101}),
        ("export missing type", "/api/admin/reports/export", dict(date_params)),
        ("export unknown type", "/api/admin/reports/export", {**date_params, "type": "unknown"}),
    ]
    for label, path, params in validation_cases:
        check_error_validation(label, admin, path, params)

    overview_expected = expected_overview(date_from, date_to)
    overview = get_data("overview", admin, "/api/admin/reports/overview", date_params)
    check("overview exact independent SQL", canon_overview(overview), overview_expected)

    status, default_body = api_get(admin, "/api/admin/reports/overview")
    check("overview default HTTP 200", status, 200)
    default_overview = data_of(default_body) or {}
    default_from = date.fromisoformat(default_overview.get("dateFrom"))
    default_to = date.fromisoformat(default_overview.get("dateTo"))
    check("overview default 30 days", (default_to - default_from).days, 29)

    sales_day = get_data(
        "sales day",
        admin,
        "/api/admin/reports/sales",
        {**date_params, "granularity": "day", "page": 1, "size": 100},
    )
    expected_schedule_sales_rows = expected_schedule_sales(date_from, date_to)
    check("sales day trend exact independent SQL", canon_trend(sales_day.get("trend")), expected_sales_trend(date_from, date_to, "day"))
    check("sales byRoute exact independent SQL", canon_route_sales(sales_day.get("byRoute")), expected_route_sales(date_from, date_to))
    actual_sales_page = canon_page_sales(sales_day.get("schedules"))
    check("sales schedules total", actual_sales_page["total"], len(expected_schedule_sales_rows))
    check(
        "sales schedules first 100 exact independent SQL",
        actual_sales_page["items"],
        expected_schedule_sales_rows[: min(100, len(expected_schedule_sales_rows))],
    )
    present_ids = {item["scheduleId"] for item in expected_schedule_sales_rows}
    for key in ("morning", "afternoon", "evening"):
        check(f"sales schedule contains {key}", fixture["scheduleIdByKey"][key] in present_ids, True)
    for key in ("cancelled", "draft", "deleted"):
        check(f"sales schedule excludes {key}", fixture["scheduleIdByKey"][key] in present_ids, False)
    fixture_rows = {item["scheduleId"]: item for item in expected_schedule_sales_rows}
    check("morning valid/occupancy", fixture_rows[fixture["scheduleIdByKey"]["morning"]]["validTickets"], 1)
    check("morning occupancy 25", fixture_rows[fixture["scheduleIdByKey"]["morning"]]["occupancyRate"], "25.00")
    check("afternoon occupancy 50 boundary", fixture_rows[fixture["scheduleIdByKey"]["afternoon"]]["occupancyRate"], "50.00")
    check("evening occupancy 100", fixture_rows[fixture["scheduleIdByKey"]["evening"]]["occupancyRate"], "100.00")

    for granularity in ("week", "month"):
        data = get_data(
            f"sales {granularity}",
            admin,
            "/api/admin/reports/sales",
            {**date_params, "granularity": granularity, "page": 1, "size": 100},
        )
        check(
            f"sales {granularity} trend exact independent SQL",
            canon_trend(data.get("trend")),
            expected_sales_trend(date_from, date_to, granularity),
        )

    page1 = get_data(
        "sales page1", admin, "/api/admin/reports/sales", {**date_params, "page": 1, "size": 1}
    )
    page2 = get_data(
        "sales page2", admin, "/api/admin/reports/sales", {**date_params, "page": 2, "size": 1}
    )
    page9999 = get_data(
        "sales page9999", admin, "/api/admin/reports/sales", {**date_params, "page": 9999, "size": 20}
    )
    page1_ids = [item["scheduleId"] for item in canon_page_sales(page1.get("schedules"))["items"]]
    page2_ids = [item["scheduleId"] for item in canon_page_sales(page2.get("schedules"))["items"]]
    check("sales page1/page2 distinct", bool(page1_ids) and bool(page2_ids) and set(page1_ids).isdisjoint(page2_ids), True)
    check("sales pagination total stable", canon_page_sales(page1.get("schedules"))["total"], canon_page_sales(page2.get("schedules"))["total"])
    check("sales out-of-range items empty", canon_page_sales(page9999.get("schedules"))["items"], [])
    check(
        "sales out-of-range total stable",
        canon_page_sales(page9999.get("schedules"))["total"],
        canon_page_sales(page1.get("schedules"))["total"],
    )

    expected_occ_all = expected_occupancy_aggregate(date_from, date_to, False)
    expected_occ_low = expected_occupancy_aggregate(date_from, date_to, True)
    for only_low, expected_aggregate in ((False, expected_occ_all), (True, expected_occ_low)):
        occupancy = get_data(
            f"occupancy onlyLow={only_low}",
            admin,
            "/api/admin/reports/occupancy",
            {**date_params, "sort": "asc", "onlyLowOccupancy": only_low, "page": 1, "size": 100},
        )
        canonical_aggregate = {
            "scheduleCount": as_int(occupancy.get("scheduleCount")),
            "totalSeats": as_int(occupancy.get("totalSeats")),
            "validTickets": as_int(occupancy.get("validTickets")),
            "averageOccupancyRate": format(money(occupancy.get("averageOccupancyRate")), ".2f"),
            "lowOccupancyCount": as_int(occupancy.get("lowOccupancyCount")),
        }
        check(f"occupancy aggregate onlyLow={only_low}", canonical_aggregate, expected_aggregate)
        check(
            f"occupancy byRoute onlyLow={only_low}",
            canon_route_occupancy(occupancy.get("byRoute")),
            expected_occupancy_by_route(date_from, date_to, only_low),
        )
        check(
            f"occupancy byTimeSlot onlyLow={only_low}",
            canon_time_slots(occupancy.get("byTimeSlot")),
            expected_time_slots(date_from, date_to, only_low),
        )
        actual_page = occupancy.get("schedules") or {}
        expected_occ_rows = expected_occupancy_schedules(date_from, date_to, "asc", only_low)
        check(
            f"occupancy schedules total onlyLow={only_low}",
            as_int(actual_page.get("total")),
            len(expected_occ_rows),
        )
        check(
            f"occupancy schedules onlyLow={only_low}",
            canon_schedule_occupancy(actual_page.get("items")),
            expected_occ_rows[: min(100, len(expected_occ_rows))],
        )
        check(
            f"occupancy low flag onlyLow={only_low}",
            bool(occupancy.get("onlyLowOccupancy")),
            only_low,
        )

    occupancy_desc = get_data(
        "occupancy desc",
        admin,
        "/api/admin/reports/occupancy",
        {**date_params, "sort": "desc", "onlyLowOccupancy": False, "page": 1, "size": 100},
    )
    actual_desc_page = occupancy_desc.get("schedules") or {}
    expected_occ_desc_rows = expected_occupancy_schedules(date_from, date_to, "desc", False)
    check(
        "occupancy desc schedules total",
        as_int(actual_desc_page.get("total")),
        len(expected_occ_desc_rows),
    )
    check(
        "occupancy desc ordering",
        canon_schedule_occupancy(actual_desc_page.get("items")),
        expected_occ_desc_rows[: min(100, len(expected_occ_desc_rows))],
    )
    low_rows = expected_occupancy_schedules(date_from, date_to, "asc", True)
    low_ids = {item["scheduleId"] for item in low_rows}
    check("only-low includes morning", fixture["scheduleIdByKey"]["morning"] in low_ids, True)
    check("only-low excludes 50% boundary", fixture["scheduleIdByKey"]["afternoon"] in low_ids, False)
    check("only-low excludes 100%", fixture["scheduleIdByKey"]["evening"] in low_ids, False)
    for key in ("cancelled", "draft", "deleted"):
        check(f"occupancy excludes {key}", fixture["scheduleIdByKey"][key] in low_ids, False)

    for granularity in ("day", "week", "month"):
        revenue = get_data(
            f"revenue {granularity}",
            admin,
            "/api/admin/reports/revenue",
            {**date_params, "granularity": granularity},
        )
        canonical_totals = {
            "paidOrderCount": as_int(revenue.get("paidOrderCount")),
            "issuedTickets": as_int(revenue.get("issuedTickets")),
            "refundedTickets": as_int(revenue.get("refundedTickets")),
            "netRevenue": money_text(revenue.get("netRevenue")),
            "refundLoss": money_text(revenue.get("refundLoss")),
            "refundRate": format(money(revenue.get("refundRate")), ".2f"),
        }
        check(f"revenue {granularity} totals", canonical_totals, expected_revenue_totals(date_from, date_to))
        check(
            f"revenue {granularity} trend",
            canon_revenue_trend(revenue.get("trend")),
            expected_revenue_trend(date_from, date_to, granularity),
        )
        expected_route_revenue = expected_revenue_by_route(date_from, date_to)
        expected_ship_revenue = expected_revenue_by_ship_type(date_from, date_to)
        check(
            f"revenue {granularity} byRoute",
            canon_route_revenue(revenue.get("byRoute")),
            expected_route_revenue,
        )
        check(
            f"revenue {granularity} byShipType",
            canon_ship_type_revenue(revenue.get("byShipType")),
            expected_ship_revenue,
        )
        expected_reasons = expected_refund_reasons(date_from, date_to)
        check(
            f"revenue {granularity} refundReasons",
            canon_refund_reasons(revenue.get("refundReasons")),
            expected_reasons,
        )
        check(
            f"revenue {granularity} excludes 改签",
            any(item["reason"] == "改签" for item in expected_reasons),
            False,
        )

    sellers_all = get_data("sellers all", admin, "/api/admin/reports/sellers")
    check("sellers all filtered=false", bool(sellers_all.get("filtered")), False)
    check("sellers all exact view", canon_sellers(sellers_all.get("items")), expected_sellers)
    seller_by_id = {item["sellerId"]: item for item in expected_sellers}
    check("sellers all contains active seller", fixture["sellerUserId"] in seller_by_id, True)
    check("sellers all contains zero seller", fixture["zeroSellerUserId"] in seller_by_id, True)
    check("sellers all contains disabled seller", seller_by_id.get(fixture["disabledSellerUserId"], {}).get("status"), "DISABLED")
    check("sellers all contains converted passenger", seller_by_id.get(fixture["convertedSellerUserId"], {}).get("role"), "PASSENGER")
    check("sellers all contains admin", fixture["adminUserId"] in seller_by_id, True)

    sellers_range = get_data("sellers range", admin, "/api/admin/reports/sellers", date_params)
    check("sellers range filtered=true", bool(sellers_range.get("filtered")), True)
    check("sellers range exact dual timeline", canon_sellers(sellers_range.get("items")), expected_filtered)
    range_by_id = {item["sellerId"]: item for item in expected_filtered}
    seller_range_row = range_by_id[fixture["sellerUserId"]]
    check("seller range O1/O6 dual timeline fields", (
        seller_range_row["totalOrders"], seller_range_row["totalTickets"], seller_range_row["validTickets"], seller_range_row["totalRevenue"]
    ), (3, 7, 3, "500.00"))
    o1 = fixture["orderIdByKey"]["O1"]
    o6 = fixture["orderIdByKey"]["O6"]
    check(
        "O1 create outside window",
        int(sql_scalar(
            f"SELECT COUNT(*) FROM orders WHERE id={o1} AND create_time >= '{date_from} 00:00:00' "
            f"AND create_time < '{(date_to + timedelta(days=1))} 00:00:00';"
        )),
        0,
    )
    check(
        "O1 pay inside window",
        int(sql_scalar(
            f"SELECT COUNT(*) FROM orders WHERE id={o1} AND pay_time >= '{date_from} 00:00:00' "
            f"AND pay_time < '{(date_to + timedelta(days=1))} 00:00:00';"
        )),
        1,
    )
    check(
        "O6 pending counts as order only",
        int(sql_scalar(f"SELECT COUNT(*) FROM orders WHERE id={o6} AND pay_time IS NULL;")),
        1,
    )

    for personal_username, personal_id in (
        (fixture["sellerUsername"], fixture["sellerUserId"]),
        (fixture["zeroSellerUsername"], fixture["zeroSellerUserId"]),
        (fixture["adminUsername"], fixture["adminUserId"]),
    ):
        client = login(personal_username, fixture["password"])
        personal = get_data(f"personal {personal_username}", client, "/api/seller/performance", date_params)
        check(
            f"personal {personal_username} exact allTime/period/trend",
            canon_personal(personal),
            expected_personal(personal_id, date_from, date_to),
        )

    check_export("CSV sales", admin, {**date_params, "type": "sales", "granularity": "day"}, SALES_HEADER)
    check_export("CSV occupancy", admin, {**date_params, "type": "occupancy"}, OCCUPANCY_HEADER)
    status, headers, revenue_csv = raw_get(
        admin, "/api/admin/reports/export", {**date_params, "type": "revenue", "granularity": "day"}
    )
    check("CSV revenue HTTP 200", status, 200)
    check("CSV revenue content", headers.get("content-type", "").lower().find("text/csv") >= 0, True)
    if revenue_csv.startswith(b"\xef\xbb\xbf"):
        revenue_text = revenue_csv[3:].decode("utf-8")
        response_texts.append(revenue_text)
        check("CSV revenue formula escaped", "'=公式注入测试" in revenue_text, True)
        check("CSV revenue excludes raw formula", "\n=公式注入测试" in revenue_text or "\r\n=公式注入测试" in revenue_text, False)
        rest = revenue_text.replace("\r\n", "")
        check("CSV revenue CRLF-only newlines", "\n" not in rest and "\r" not in rest, True)
        check("CSV revenue header exact", revenue_text.split("\r\n")[0], REVENUE_HEADER)
    else:
        check("CSV revenue UTF-8 BOM", False, True)
    check_export("CSV sellers range", admin, {**date_params, "type": "sellers"}, SELLERS_HEADER)
    check_export("CSV sellers all", admin, {"type": "sellers"}, SELLERS_HEADER)

    combined = "\n".join(response_texts)
    for index, value in enumerate(fixture.get("sensitivePhones", []), 1):
        check(f"sensitive phone absent #{index}", value in combined, False)
    for index, value in enumerate(fixture.get("sensitiveIdCards", []), 1):
        check(f"sensitive idCard absent #{index}", value in combined, False)
    for index, value in enumerate(fixture.get("sensitiveHashes", []), 1):
        check(f"sensitive hash absent #{index}", value in combined, False)
    check("BCrypt prefix absent", re.search(r"\$2[abxy]\$", combined) is not None, False)
def main():
    fixture = None
    try:
        fixture = build_fixture()
        run_checks(fixture)
    except BaseException as exc:
        failures.append(f"unhandled acceptance error: {exc}")
        print(f"[verify_m5] unhandled acceptance error: {exc}", file=sys.stderr)
    finally:
        if fixture is not None:
            try:
                cleanup_fixture(fixture)
            except BaseException as cleanup_error:
                failures.append(f"cleanup failed: {cleanup_error}")
                print(f"[verify_m5] cleanup failed: {cleanup_error}", file=sys.stderr)

    if failures:
        print(f"M5 API acceptance failed | assertions={assertions} | failures={len(failures)}", file=sys.stderr)
        for failure in failures:
            print(f"  - {failure}", file=sys.stderr)
        raise SystemExit(1)
    print(f"M5 API acceptance passed | assertions={assertions} | cleanup=zero-residual")


if __name__ == "__main__":
    main()
