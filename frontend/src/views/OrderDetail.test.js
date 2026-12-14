import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ detail: vi.fn() }))

vi.mock('vue-router', () => ({
    useRoute: () => ({ params: { id: '9' } }),
    useRouter: () => ({ back: vi.fn() })
}))

vi.mock('../api', () => ({
    orderApi: api
}))

import OrderDetail from './OrderDetail.vue'

let wrapper = null

async function mountWithOrder(orderData) {
    api.detail.mockResolvedValueOnce({ data: orderData })
    wrapper = mount(OrderDetail, {
        global: { plugins: [ElementPlus] }
    })
    await flushPromises()
    return wrapper
}

beforeEach(() => {
    api.detail.mockReset()
})

afterEach(() => {
    if (wrapper) {
        wrapper.unmount()
        wrapper = null
    }
})

describe('AUD-A3-003 / AUD-A4-002 OrderDetail 格式化与退票列按需渲染', () => {
    it('无退票记录时隐藏退票 3 列并格式化日期与金额', async () => {
        const w = await mountWithOrder({
            id: 9,
            routeName: '湛江—海口',
            shipName: '粤海一号',
            status: '待支付',
            totalAmount: 120,
            createTime: '2026-05-01T08:30:00',
            payTime: null,
            tickets: [
                {
                    id: 91,
                    seatNo: 'A1',
                    passengerName: '张三',
                    idCard: '440100199001011018',
                    phone: '13800138001',
                    price: 120,
                    routeName: '湛江—海口',
                    shipName: '粤海一号',
                    departTime: '2026-05-02T09:00:00',
                    status: '待支付'
                }
            ]
        })

        const labels = w.findAllComponents({ name: 'ElTableColumn' }).map(c => c.props('label'))
        expect(labels).not.toContain('退票金额')
        expect(labels).not.toContain('退票原因')
        expect(labels).not.toContain('退票时间')
        expect(labels).toContain('操作')

        const text = w.text()
        expect(text).toContain('2026-05-01 08:30:00')
        expect(text).toContain('2026-05-02 09:00:00')
        expect(text).not.toContain('2026-05-01T')
        expect(text).not.toContain('2026-05-02T')
        expect(text).toContain('120.00 元')
        expect(text).toContain('未支付')
    })

    it('存在已退票船票时展开退票 3 列并展示格式化金额与时间', async () => {
        const w = await mountWithOrder({
            id: 10,
            routeName: '湛江—海口',
            shipName: '粤海一号',
            status: '已退票',
            totalAmount: 0,
            createTime: '2026-05-01T08:30:00',
            payTime: '2026-05-01T08:35:00',
            tickets: [
                {
                    id: 92,
                    seatNo: 'A2',
                    passengerName: '李四',
                    idCard: '440300199502142033',
                    phone: '13900139002',
                    price: 80,
                    routeName: '湛江—海口',
                    shipName: '粤海一号',
                    departTime: '2026-05-02T09:00:00',
                    status: '已退票',
                    refundAmount: 64,
                    refundReason: '误购',
                    refundTime: '2026-05-01T09:15:00'
                }
            ]
        })

        const labels = w.findAllComponents({ name: 'ElTableColumn' }).map(c => c.props('label'))
        expect(labels).toContain('退票金额')
        expect(labels).toContain('退票原因')
        expect(labels).toContain('退票时间')

        const text = w.text()
        expect(text).toContain('64.00 元')
        expect(text).toContain('误购')
        expect(text).toContain('2026-05-01 09:15:00')
    })
})
