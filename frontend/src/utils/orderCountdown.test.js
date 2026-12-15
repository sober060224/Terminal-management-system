import { describe, expect, it } from 'vitest'
import {
    formatPaymentCountdown,
    PAYMENT_TIMEOUT_MS,
    paymentRemainingMs
} from './orderCountdown'

describe('utils/orderCountdown 待支付倒计时', () => {
    it('固定 15 分钟窗口并返回未过期剩余毫秒', () => {
        const created = '2026-12-11T10:00:00'
        const now = new Date(2026, 11, 11, 10, 0, 0).getTime()
        expect(PAYMENT_TIMEOUT_MS).toBe(900000)
        expect(paymentRemainingMs(created, now)).toBe(900000)
        expect(paymentRemainingMs(created, now + 61000)).toBe(839000)
        expect(paymentRemainingMs(created, now + 900000)).toBe(0)
        expect(paymentRemainingMs(created, now + 900001)).toBe(0)
    })

    it('非法时间或时钟早于创建时间时安全处理', () => {
        const now = new Date(2026, 11, 11, 10, 0, 0).getTime()
        expect(paymentRemainingMs('', now)).toBe(0)
        expect(paymentRemainingMs('not-a-time', now)).toBe(0)
        expect(paymentRemainingMs('2026-12-11T10:00:00', now - 5000)).toBe(900000)
        expect(paymentRemainingMs('2026-12-11T10:00:00', Number.NaN)).toBe(0)
    })

    it('格式化 MM:SS 并处理不足一秒、整分钟和归零', () => {
        expect(formatPaymentCountdown(900000)).toBe('15:00')
        expect(formatPaymentCountdown(839000)).toBe('13:59')
        expect(formatPaymentCountdown(1000)).toBe('00:01')
        expect(formatPaymentCountdown(1)).toBe('00:01')
        expect(formatPaymentCountdown(0)).toBe('00:00')
        expect(formatPaymentCountdown(-100)).toBe('00:00')
        expect(formatPaymentCountdown(Number.NaN)).toBe('00:00')
    })
})
