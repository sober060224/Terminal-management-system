import { describe, it, expect } from 'vitest'
import { orderActions } from './orderActions'
import { orderApi, sellerOrderApi, ticketApi } from './index'

const METHODS = ['cancel', 'list', 'pay', 'rebook', 'refund']

describe('orderActions', () => {
    it('三种角色的方法表都只含订单组件用得到的五个方法', () => {
        for (const actor of ['passenger', 'seller', 'admin']) {
            expect(Object.keys(orderActions(actor)).sort()).toEqual(METHODS)
        }
    })

    it('乘客走订单级 + 票级接口', () => {
        expect(orderActions('passenger').list).toBe(orderApi.mine)
        expect(orderActions('passenger').pay).toBe(orderApi.pay)
        expect(orderActions('passenger').refund).toBe(ticketApi.refund)
        expect(orderActions('passenger').rebook).toBe(ticketApi.rebook)
    })

    it('售票员与管理员共用一套 /api/seller/** 方法表', () => {
        expect(orderActions('seller').refund).toBe(sellerOrderApi.refund)
        expect(orderActions('admin')).toBe(orderActions('seller'))
    })

    it('未知角色直接报错，不返回空表', () => {
        expect(() => orderActions('guest')).toThrow()
        expect(() => orderActions('toString')).toThrow()
    })
})
