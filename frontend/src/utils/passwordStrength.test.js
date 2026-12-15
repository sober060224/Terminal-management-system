import { describe, expect, it } from 'vitest'
import { evaluatePasswordStrength } from './passwordStrength'

describe('evaluatePasswordStrength', () => {
    it('空值与非法输入返回 empty', () => {
        for (const value of ['', null, undefined, 12345678, {}, []]) {
            expect(evaluatePasswordStrength(value)).toEqual({
                level: 0,
                key: 'empty',
                label: ''
            })
        }
    })

    it('不足六位或单一字符类不足十位返回 weak', () => {
        expect(evaluatePasswordStrength('Ab1!')).toEqual({
            level: 1,
            key: 'weak',
            label: '弱'
        })
        expect(evaluatePasswordStrength('abcdefgh')).toEqual({
            level: 1,
            key: 'weak',
            label: '弱'
        })
    })

    it('达到中等长度但未满足强弱阈值返回 medium', () => {
        expect(evaluatePasswordStrength('abcdefghij')).toEqual({
            level: 2,
            key: 'medium',
            label: '中'
        })
        expect(evaluatePasswordStrength('abcdef1234')).toEqual({
            level: 2,
            key: 'medium',
            label: '中'
        })
        expect(evaluatePasswordStrength('abcdefghij1')).toEqual({
            level: 2,
            key: 'medium',
            label: '中'
        })
    })

    it('十位三类或十二位两类返回 strong', () => {
        expect(evaluatePasswordStrength('Abcdef12!x')).toEqual({
            level: 3,
            key: 'strong',
            label: '强'
        })
        expect(evaluatePasswordStrength('abcdefghij12')).toEqual({
            level: 3,
            key: 'strong',
            label: '强'
        })
    })
})
