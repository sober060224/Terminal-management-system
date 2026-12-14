import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const push = vi.hoisted(() => vi.fn())
const route = vi.hoisted(() => ({ path: '/seller/orders' }))
vi.mock('vue-router', () => ({
    useRoute: () => route,
    useRouter: () => ({ push })
}))

const orderApi = vi.hoisted(() => ({ detail: vi.fn() }))
const list = vi.hoisted(() => vi.fn())
vi.mock('../../api', () => ({ orderApi }))
vi.mock('../../api/orderActions', () => ({ orderActions: () => ({ list }) }))

import SellerOrders from './SellerOrders.vue'

const ORDER = {
    id: 42,
    scheduleId: 1,
    routeName: '广州—海口',
    shipName: '椰香号',
    departTime: '2026-12-20T08:00:00',
    status: '已支付',
    totalAmount: '100.00',
    createTime: '2026-12-14T10:00:00'
}

let wrappers = []

function mountPage() {
    const wrapper = mount(SellerOrders, {
        attachTo: document.body,
        global: { plugins: [ElementPlus] }
    })
    wrappers.push(wrapper)
    return wrapper
}

beforeEach(() => {
    route.path = '/seller/orders'
    vi.clearAllMocks()
    list.mockResolvedValue({ data: { items: [ORDER], total: 1, page: 1, size: 10 } })
})

afterEach(() => {
    for (const wrapper of wrappers) wrapper.unmount()
    wrappers = []
    document.body.innerHTML = ''
})

describe('SellerOrders 代售订单页', () => {
    it('售票端布局下详情跳 /seller/orders/:id', async () => {
        const wrapper = mountPage()
        await flushPromises()
        const detail = wrapper.findAll('button').find(b => b.text().includes('详情'))
        expect(detail).toBeTruthy()
        await detail.trigger('click')
        await flushPromises()
        expect(push).toHaveBeenCalledWith('/seller/orders/42')
    })

    it('管理端布局下详情留在 /admin/orders/:id，不切回售票员布局', async () => {
        route.path = '/admin/agent-orders'
        const wrapper = mountPage()
        await flushPromises()
        const detail = wrapper.findAll('button').find(b => b.text().includes('详情'))
        expect(detail).toBeTruthy()
        await detail.trigger('click')
        await flushPromises()
        expect(push).toHaveBeenCalledWith('/admin/orders/42')
    })
})
