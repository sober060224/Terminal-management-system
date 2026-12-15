import { describe, expect, it } from 'vitest'
import {
    computeDurationMin,
    dayDiffLabel,
    formatClock,
    formatDuration,
    formatMonthDay,
    formatPortShort,
    formatRouteParts,
    formatRouteTitle
} from './format'

describe('format 醒目航线与时刻工具', () => {
    it('formatPortShort 去除常规港口末尾「港」并保留短名', () => {
        expect(formatPortShort('广州港')).toBe('广州')
        expect(formatPortShort(' 香港港 ')).toBe('香港')
        expect(formatPortShort('深圳')).toBe('深圳')
        expect(formatPortShort('港')).toBe('港')
        expect(formatPortShort(null)).toBe('')
    })

    it('formatRouteTitle / formatRouteParts 统一输出「广州 → 香港」', () => {
        expect(formatRouteTitle('广州港', '香港港', '广州-香港')).toBe('广州 → 香港')
        expect(formatRouteTitle('', '', '深圳-珠海')).toBe('深圳 → 珠海')
        expect(formatRouteParts('澳门港', '广州港', '')).toEqual({ from: '澳门', to: '广州' })
        expect(formatRouteTitle('', '', '')).toBe('—')
    })

    it('formatClock / formatMonthDay / dayDiffLabel 正确解析时刻与跨日', () => {
        expect(formatClock('2026-12-15T08:05:00')).toBe('08:05')
        expect(formatMonthDay('2026-12-15T08:05:00')).toBe('12-15')
        expect(dayDiffLabel('2026-12-15T22:30:00', '2026-12-16T00:30:00')).toBe('+1天')
        expect(dayDiffLabel('2026-12-15T08:00:00', '2026-12-15T10:00:00')).toBe('')
    })

    it('computeDurationMin 与 formatDuration 正确格式化航程', () => {
        expect(computeDurationMin(120, null, null)).toBe(120)
        expect(computeDurationMin(null, '2026-12-15T08:00:00', '2026-12-15T09:30:00')).toBe(90)
        expect(formatDuration(120)).toBe('2小时')
        expect(formatDuration(90)).toBe('1小时30分')
        expect(formatDuration(50)).toBe('50分钟')
        expect(formatDuration(0)).toBe('—')
    })
})
