import { describe, expect, it } from 'vitest'
import {
    CANCEL_REFUND_REASON,
    QR_MATRIX_SIZE,
    buildTicketQrPayload,
    formatTicketDateTime,
    generateQrMatrix,
    isScheduleCancelledRefund,
    isTicketDeparted,
    orderStatusTagType,
    parseDepartTimestamp,
    ticketDisplayStatus
} from './ticketDisplay'

describe('ticketDisplay', () => {
    it('解析本地无时区时间且不发生时区偏移', () => {
        expect(parseDepartTimestamp('2026-03-04T05:06:07')).toBe(
            new Date(2026, 2, 4, 5, 6, 7, 0).getTime()
        )
        expect(parseDepartTimestamp('2026-03-04 05:06')).toBe(
            new Date(2026, 2, 4, 5, 6, 0, 0).getTime()
        )
    })

    it('带 Z 后缀的时间交给 Date.parse', () => {
        expect(parseDepartTimestamp('2026-03-04T05:06:07Z')).toBe(
            Date.parse('2026-03-04T05:06:07Z')
        )
    })

    it('拒绝溢出日期、空值和非字符串', () => {
        expect(parseDepartTimestamp('2026-02-30 08:00')).toBeNull()
        expect(parseDepartTimestamp('')).toBeNull()
        expect(parseDepartTimestamp(null)).toBeNull()
        expect(parseDepartTimestamp(1234567890)).toBeNull()
    })

    it('票级状态按发船时间映射，且 type 均为非空合法值', () => {
        const now = new Date(2026, 11, 12, 10, 0, 0).getTime()
        const cases = [
            [{ status: '已支付', departTime: '2026-12-12 10:00:01' }, '待检票', 'PENDING_CHECKIN'],
            [{ status: '已支付', departTime: '2026-12-12 10:00:00' }, '已过期', 'EXPIRED'],
            [{ status: '已支付', departTime: '2026-12-12 09:59:59' }, '已过期', 'EXPIRED'],
            [{ status: '已检票' }, '已检票', 'CHECKED_IN'],
            [{ status: '已完成' }, '已检票', 'CHECKED_IN'],
            [{ status: '已退票' }, '已退票', 'REFUNDED'],
            [{ status: '待支付' }, '待支付', 'UNPAID'],
            [{ status: '已取消' }, '已取消', 'CANCELLED']
        ]
        for (const [ticket, label, code] of cases) {
            const result = ticketDisplayStatus(ticket, now)
            expect(result.label).toBe(label)
            expect(result.code).toBe(code)
            expect(typeof result.type).toBe('string')
            expect(result.type.length).toBeGreaterThan(0)
        }
        expect(ticketDisplayStatus({ status: '自定义' }, now)).toEqual({
            label: '自定义', type: 'info', code: 'UNKNOWN'
        })
        expect(orderStatusTagType('已完成')).toBe('info')
        expect(orderStatusTagType('未知')).toBe('info')
    })

    it('发船判断在时间点相等时即为已发船', () => {
        const now = new Date(2026, 11, 12, 10, 0, 0).getTime()
        expect(isTicketDeparted({ departTime: '2026-12-12 10:00:00' }, now)).toBe(true)
        expect(isTicketDeparted({ departTime: '2026-12-12 10:00:01' }, now)).toBe(false)
    })

    it('班次取消退款只认已退票 + 班次取消原因', () => {
        expect(isScheduleCancelledRefund({
            status: '已退票', refundReason: CANCEL_REFUND_REASON
        })).toBe(true)
        expect(isScheduleCancelledRefund({
            status: '已退票', refundReason: '误购'
        })).toBe(false)
        expect(isScheduleCancelledRefund({ status: '已支付' })).toBe(false)
    })

    it('时间只做字符串展示，不随浏览器时区偏移', () => {
        expect(formatTicketDateTime('2026-03-04T05:06:07')).toBe('2026-03-04 05:06:07')
        expect(formatTicketDateTime('  ')).toBe('—')
        expect(formatTicketDateTime(null)).toBe('—')
    })

    it('电子票负载包含票号、订单号、班次与座位号', () => {
        expect(buildTicketQrPayload({
            id: 12, orderId: 8, scheduleId: 3, seatNo: 'A1'
        })).toBe('FERRY|T:12|O:8|S:3|SEAT:A1')
        expect(buildTicketQrPayload({ id: 12 }, { id: 8, scheduleId: 3 }))
            .toBe('FERRY|T:12|O:8|S:3|SEAT:')
    })

    it('生成 21×21 确定性矩阵并保留三个定位符', () => {
        const first = generateQrMatrix('T-1001')
        const second = generateQrMatrix('T-1001')
        const other = generateQrMatrix('T-1002')
        expect(first).toHaveLength(QR_MATRIX_SIZE)
        expect(first.every((row) => row.length === QR_MATRIX_SIZE)).toBe(true)
        expect(first[0][0]).toBe(true)
        expect(first[0][20]).toBe(true)
        expect(first[20][0]).toBe(true)
        expect(first[3][3]).toBe(true)
        expect(first[3][17]).toBe(true)
        expect(first[17][3]).toBe(true)
        expect(first).toEqual(second)
        expect(first).not.toEqual(other)
        expect(generateQrMatrix('small', 16)).toHaveLength(QR_MATRIX_SIZE)
    })
})
