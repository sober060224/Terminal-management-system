import { describe, it, expect } from 'vitest'
import { rowLabel, seatNumbers } from './seatNumbers'

describe('seatNumbers', () => {
    it('每排 4 座：A1-A4、B1-B4', () => {
        expect(seatNumbers(8)).toEqual(['A1', 'A2', 'A3', 'A4', 'B1', 'B2', 'B3', 'B4'])
    })

    it('末排不足 4 座少几个', () => {
        expect(seatNumbers(6)).toEqual(['A1', 'A2', 'A3', 'A4', 'B1', 'B2'])
    })

    it('第 27 排起用两级字母', () => {
        expect(rowLabel(26)).toBe('Z')
        expect(rowLabel(27)).toBe('AA')
        expect(seatNumbers(108)[104]).toBe('AA1')
    })

    it('座位数非法时返回空数组', () => {
        expect(seatNumbers(0)).toEqual([])
        expect(seatNumbers(-1)).toEqual([])
        expect(seatNumbers(2.5)).toEqual([])
        expect(seatNumbers('x')).toEqual([])
    })

    it('座位号格式始终符合 ^[A-Z]{1,2}[1-4]$', () => {
        for (const seatNo of seatNumbers(500)) {
            expect(seatNo).toMatch(/^[A-Z]{1,2}[1-4]$/)
        }
    })
})
