import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'

// OrderList 内嵌的改签弹窗会拉班次；本测试文件只关心电子票和状态展示。
vi.mock('../api', () => ({
    scheduleApi: {
        list: vi.fn(async () => ({ data: [] })),
        seats: vi.fn(async () => ({ data: { seats: [] } }))
    }
}))

import OrderList from './OrderList.vue'
import TicketQrDialog from './TicketQrDialog.vue'

afterEach(() => {
    document.body.innerHTML = ''
})

const TICKET = {
    id: 901,
    orderId: 501,
    scheduleId: 10,
    seatNo: 'A1',
    passengerName: '张三',
    routeName: '东海航线',
    shipName: '海风号',
    departTime: '2099-01-02T08:30:00',
    status: '已支付',
    price: '100.00'
}

function mountDialog(ticket = TICKET, order = null) {
    return mount(TicketQrDialog, {
        props: { modelValue: true, ticket, order },
        attachTo: document.body,
        global: { plugins: [ElementPlus] }
    })
}

describe('TicketQrDialog', () => {
    it('渲染占位二维码与 8 项安全字段，不展示模拟联系信息', async () => {
        const ticket = {
            ...TICKET,
            phone: '13900001111',
            idCard: '440100199001010019'
        }
        const wrapper = mountDialog(ticket)
        await flushPromises()

        expect(wrapper.find('.ticket-qr-svg').exists()).toBe(true)
        expect(wrapper.findAll('.ticket-qr-svg rect').length).toBeGreaterThan(100)
        const text = wrapper.text()
        expect(text).toContain('901')
        expect(text).toContain('501')
        expect(text).toContain('东海航线')
        expect(text).toContain('海风号')
        expect(text).toContain('A1')
        expect(text).toContain('张三')
        expect(text).toContain('待检票')
        expect(text).not.toContain('13900001111')
        expect(text).not.toContain('440100199001010019')
        wrapper.unmount()
    })

    it('票级缺航线与船舶时回退到订单字段', async () => {
        const wrapper = mountDialog({
            ...TICKET,
            routeName: null,
            shipName: undefined,
            departTime: null
        }, {
            id: 501,
            routeName: '订单航线',
            shipName: '订单船舶',
            departTime: '2099-02-03T09:00:00'
        })
        await flushPromises()

        const text = wrapper.text()
        expect(text).toContain('订单航线')
        expect(text).toContain('订单船舶')
        expect(text).toContain('2099-02-03 09:00:00')
        wrapper.unmount()
    })

    it('班次取消退款显示全额退款提示和实退金额', async () => {
        const wrapper = mountDialog({
            ...TICKET,
            status: '已退票',
            refundReason: '班次取消',
            refundAmount: '100.00'
        })
        await flushPromises()

        expect(wrapper.find('.cancel-refund-alert').exists()).toBe(true)
        expect(wrapper.text()).toContain('班次已取消，已全额退款')
        expect(wrapper.text()).toContain('100.00')
        wrapper.unmount()
    })

    it('普通退票不显示班次取消提示', async () => {
        const wrapper = mountDialog({
            ...TICKET,
            status: '已退票',
            refundReason: '误购',
            refundAmount: '80.00'
        })
        await flushPromises()

        expect(wrapper.find('.cancel-refund-alert').exists()).toBe(false)
        expect(wrapper.text()).not.toContain('班次已取消，已全额退款')
        wrapper.unmount()
    })
})

function pageOf(items) {
    return { data: { total: items.length, page: 1, size: 10, items } }
}

function mountList(orders, detailLoader = null) {
    const api = {
        list: vi.fn(async () => pageOf(orders)),
        pay: vi.fn(async () => ({})),
        cancel: vi.fn(async () => ({})),
        refund: vi.fn(async () => ({})),
        rebook: vi.fn(async () => ({}))
    }
    const wrapper = mount(OrderList, {
        props: { title: '我的船票', api, detailLoader },
        attachTo: document.body,
        global: { plugins: [ElementPlus] }
    })
    return { wrapper, api }
}

function qrButtons(wrapper) {
    return wrapper.findAll('button').filter((button) => button.text() === '电子票')
}

describe('OrderList 电子票入口', () => {
    it('首列显示票号，票级状态显示待检票/已过期/已检票/已退票', async () => {
        const orders = [{
            id: 1,
            status: '已支付',
            totalAmount: '400.00',
            createTime: '2026-12-12 10:00',
            routeId: 7,
            tickets: [
                { id: 101, orderId: 1, scheduleId: 1, status: '已支付', departTime: '2099-01-01 08:00' },
                { id: 102, orderId: 1, scheduleId: 1, status: '已支付', departTime: '2000-01-01 08:00' },
                { id: 103, orderId: 1, scheduleId: 1, status: '已检票' },
                { id: 104, orderId: 1, scheduleId: 1, status: '已退票' }
            ]
        }]
        const { wrapper } = mountList(orders)
        await flushPromises()

        expect(wrapper.text()).toContain('票号')
        for (const id of [101, 102, 103, 104]) expect(wrapper.text()).toContain(String(id))
        for (const label of ['待检票', '已过期', '已检票', '已退票']) {
            expect(wrapper.text()).toContain(label)
        }
        expect(qrButtons(wrapper)).toHaveLength(4)
        wrapper.unmount()
    })

    it('连续打开 A/B 两票时，A 的迟到响应不会覆盖 B，关闭后的响应也不报错', async () => {
        const orders = [
            {
                id: 1,
                status: '已支付',
                totalAmount: '100.00',
                createTime: '2026-12-12 10:00',
                routeId: 7,
                tickets: [{ id: 101, orderId: 1, scheduleId: 1, status: '已支付', departTime: '2099-01-01 08:00' }]
            },
            {
                id: 2,
                status: '已支付',
                totalAmount: '100.00',
                createTime: '2026-12-12 10:01',
                routeId: 7,
                tickets: [{ id: 202, orderId: 2, scheduleId: 2, status: '已支付', departTime: '2099-01-02 08:00' }]
            }
        ]
        let resolveA
        let resolveB
        const detailLoader = vi.fn((orderId) => new Promise((resolve) => {
            if (orderId === 1) resolveA = resolve
            else resolveB = resolve
        }))
        const { wrapper } = mountList(orders, detailLoader)
        await flushPromises()

        const buttons = qrButtons(wrapper)
        await buttons[0].trigger('click')
        await buttons[1].trigger('click')
        expect(detailLoader).toHaveBeenNthCalledWith(1, 1)
        expect(detailLoader).toHaveBeenNthCalledWith(2, 2)

        resolveB({
            data: {
                id: 2,
                routeName: 'B 航线',
                shipName: 'B 船舶',
                departTime: '2099-01-02 08:00',
                tickets: [{ id: 202, orderId: 2, scheduleId: 2, seatNo: 'B2', status: '已支付' }]
            }
        })
        await flushPromises()

        const dialog = wrapper.findComponent(TicketQrDialog)
        expect(dialog.props('ticket').id).toBe(202)
        expect(dialog.props('ticket').seatNo).toBe('B2')
        expect(dialog.props('order').routeName).toBe('B 航线')

        dialog.vm.$emit('update:modelValue', false)
        await flushPromises()
        resolveA({
            data: {
                id: 1,
                routeName: 'A 航线',
                shipName: 'A 船舶',
                tickets: [{ id: 101, orderId: 1, scheduleId: 1, seatNo: 'A1', status: '已支付' }]
            }
        })
        await flushPromises()

        expect(dialog.props('ticket').id).toBe(202)
        expect(dialog.props('order').routeName).toBe('B 航线')
        expect(wrapper.exists()).toBe(true)
        wrapper.unmount()
    })
})
