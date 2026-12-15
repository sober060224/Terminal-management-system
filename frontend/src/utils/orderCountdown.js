import { parseDepartTimestamp } from './ticketDisplay'

export const PAYMENT_TIMEOUT_MS = 15 * 60 * 1000

/** 基于订单创建时间返回待支付剩余毫秒；非法输入返回 0，早于创建时间按 15 分钟封顶。 */
export function paymentRemainingMs(createTime, nowMs = Date.now()) {
    const created = parseDepartTimestamp(createTime)
    const now = Number(nowMs)
    if (created === null || !Number.isFinite(now)) return 0
    return Math.min(PAYMENT_TIMEOUT_MS, Math.max(0, created + PAYMENT_TIMEOUT_MS - now))
}

/** 将剩余毫秒格式化为两位 MM:SS；不足一秒按一秒显示，归零及负值返回 00:00。 */
export function formatPaymentCountdown(remainingMs) {
    const value = Number(remainingMs)
    if (!Number.isFinite(value) || value <= 0) return '00:00'
    const totalSeconds = Math.ceil(value / 1000)
    const minutes = Math.floor(totalSeconds / 60)
    const seconds = totalSeconds % 60
    return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}
