import { describe, expect, it } from 'vitest'
import { formatDateTime, formatMoney, formatMoneyNumber, parseMoney } from './format'

describe('utils/format 统一日期与金额格式化', () => {
    it('formatDateTime 只做字符串替换与空白裁剪，不做时区偏移', () => {
        expect(formatDateTime('2026-03-04T05:06:07')).toBe('2026-03-04 05:06:07')
        expect(formatDateTime(' 2026-12-12T08:30:00 ')).toBe('2026-12-12 08:30:00')
        expect(formatDateTime('2026-11-21 10:00')).toBe('2026-11-21 10:00')
        expect(formatDateTime('')).toBe('—')
        expect(formatDateTime('   ')).toBe('—')
        expect(formatDateTime(null)).toBe('—')
        expect(formatDateTime(123)).toBe('—')
    })

    it('parseMoney 将空值、纯空白串与非有限数解析为 null', () => {
        expect(parseMoney(0)).toBe(0)
        expect(parseMoney('0')).toBe(0)
        expect(parseMoney('128.50')).toBe(128.5)
        expect(parseMoney(' 80 ')).toBe(80)
        expect(parseMoney(null)).toBeNull()
        expect(parseMoney(undefined)).toBeNull()
        expect(parseMoney('')).toBeNull()
        expect(parseMoney('   ')).toBeNull()
        expect(parseMoney('abc')).toBeNull()
        expect(parseMoney(Infinity)).toBeNull()
    })

    it('formatMoneyNumber 与 formatMoney 统一两位小数、归零极小负数并区分缺失回退', () => {
        expect(formatMoneyNumber(128.5)).toBe('128.50')
        expect(formatMoneyNumber(-0.004)).toBe('0.00')
        expect(formatMoneyNumber(-50)).toBe('-50.00')
        expect(formatMoneyNumber('   ')).toBe('—')
        expect(formatMoney(100)).toBe('100.00 元')
        expect(formatMoney(null)).toBe('—')
        expect(formatMoney('   ')).toBe('—')
        expect(formatMoney('', '0.00 元')).toBe('0.00 元')
        expect(formatMoney('abc', '0.00 元')).toBe('0.00 元')
    })
})
