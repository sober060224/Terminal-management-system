export const CANCEL_REFUND_REASON = '班次取消'
export const QR_MATRIX_SIZE = 21

/**
 * 解析票级发船时间。无时区后缀的 ISO 本地时间按浏览器本地时区解析，
 * 带 Z/偏移量的时间交给 Date.parse，避免列表接口的时间被重复偏移。
 */
export function parseDepartTimestamp(value) {
    if (typeof value !== 'string') return null
    const text = value.trim()
    if (!text) return null

    if (/[Zz]|[+-]\d{2}:\d{2}$/.test(text)) {
        const ts = Date.parse(text)
        return Number.isFinite(ts) ? ts : null
    }

    const match = text.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,3}))?)?$/)
    if (!match) return null

    const year = Number(match[1])
    const month = Number(match[2])
    const day = Number(match[3])
    const hour = Number(match[4])
    const minute = Number(match[5])
    const second = Number(match[6] || 0)
    const millisecond = Number((match[7] || '').padEnd(3, '0') || 0)
    const date = new Date(year, month - 1, day, hour, minute, second, millisecond)

    // Date 构造函数会把 2026-02-30、25:00 这类输入滚到下一天，反查一次再放行。
    if (date.getFullYear() !== year
        || date.getMonth() !== month - 1
        || date.getDate() !== day
        || date.getHours() !== hour
        || date.getMinutes() !== minute
        || date.getSeconds() !== second
        || date.getMilliseconds() !== millisecond) {
        return null
    }
    return date.getTime()
}

export function isTicketDeparted(ticket, nowMs = Date.now()) {
    const ts = parseDepartTimestamp(ticket?.departTime)
    return ts !== null && ts <= nowMs
}

export function ticketDisplayStatus(ticket, nowMs = Date.now()) {
    switch (ticket?.status) {
    case '已支付':
        if (isTicketDeparted(ticket, nowMs)) {
            return { label: '已过期', type: 'info', code: 'EXPIRED' }
        }
        return { label: '待检票', type: 'primary', code: 'PENDING_CHECKIN' }
    case '已检票':
    case '已完成':
        return { label: '已检票', type: 'success', code: 'CHECKED_IN' }
    case '已退票':
        return { label: '已退票', type: 'danger', code: 'REFUNDED' }
    case '待支付':
        return { label: '待支付', type: 'warning', code: 'UNPAID' }
    case '已取消':
        return { label: '已取消', type: 'info', code: 'CANCELLED' }
    default:
        return { label: ticket?.status || '未知', type: 'info', code: 'UNKNOWN' }
    }
}

export function orderStatusTagType(status) {
    return {
        '待支付': 'warning',
        '已支付': 'success',
        '已检票': 'success',
        '已完成': 'info',
        '已取消': 'info',
        '已退票': 'danger'
    }[status] || 'info'
}

export function isScheduleCancelledRefund(ticket) {
    return Boolean(ticket && ticket.status === '已退票' && ticket.refundReason === CANCEL_REFUND_REASON)
}

export function formatTicketDateTime(value) {
    if (typeof value !== 'string') return '—'
    const text = value.trim().replace('T', ' ')
    return text || '—'
}

export function buildTicketQrPayload(ticket, order = null) {
    return `FERRY|T:${ticket?.id ?? ''}|O:${ticket?.orderId ?? order?.id ?? ''}`
        + `|S:${ticket?.scheduleId ?? order?.scheduleId ?? ''}|SEAT:${ticket?.seatNo ?? ''}`
}

function drawFinder(matrix, reserved, top, left) {
    for (let row = 0; row < 7; row += 1) {
        for (let col = 0; col < 7; col += 1) {
            const y = top + row
            const x = left + col
            const dark = row === 0 || row === 6 || col === 0 || col === 6
                || (row >= 2 && row <= 4 && col >= 2 && col <= 4)
            matrix[y][x] = dark
            reserved[y][x] = true
        }
    }

    // 定位符外围保留 1 格白色隔离带，后续时序图案和随机数据都不能占用。
    for (let y = top - 1; y <= top + 7; y += 1) {
        for (let x = left - 1; x <= left + 7; x += 1) {
            if (y >= 0 && y < matrix.length && x >= 0 && x < matrix.length) {
                reserved[y][x] = true
            }
        }
    }
}

function hashSeed(text) {
    let hash = 0x811c9dc5
    for (let index = 0; index < text.length; index += 1) {
        hash ^= text.charCodeAt(index)
        hash = Math.imul(hash, 0x01000193) >>> 0
    }
    return hash || 0x9e3779b9
}

function xorshift32(value) {
    let state = value >>> 0
    state ^= state << 13
    state >>>= 0
    state ^= state >>> 17
    state ^= state << 5
    return state >>> 0
}

/**
 * 生成纯前端占位二维码矩阵：三个标准定位符 + 时序线 + 确定性伪随机数据。
 * 这不是可解码二维码，仅用于电子票详情演示，检票仍以票号/订单号为准。
 */
export function generateQrMatrix(seed, size = QR_MATRIX_SIZE) {
    const actualSize = Number.isInteger(size) && size >= 17 ? size : QR_MATRIX_SIZE
    const matrix = Array.from({ length: actualSize }, () => Array(actualSize).fill(false))
    const reserved = Array.from({ length: actualSize }, () => Array(actualSize).fill(false))

    drawFinder(matrix, reserved, 0, 0)
    drawFinder(matrix, reserved, 0, actualSize - 7)
    drawFinder(matrix, reserved, actualSize - 7, 0)

    for (let col = 0; col < actualSize; col += 1) {
        if (!reserved[6][col]) {
            matrix[6][col] = col % 2 === 0
            reserved[6][col] = true
        }
    }
    for (let row = 0; row < actualSize; row += 1) {
        if (!reserved[row][6]) {
            matrix[row][6] = row % 2 === 0
            reserved[row][6] = true
        }
    }

    let state = hashSeed(String(seed ?? ''))
    for (let row = 0; row < actualSize; row += 1) {
        for (let col = 0; col < actualSize; col += 1) {
            if (reserved[row][col]) continue
            state = xorshift32(state)
            matrix[row][col] = (state & 1) === 1
        }
    }
    return matrix
}
