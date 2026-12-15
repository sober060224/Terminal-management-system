import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ detail: vi.fn() }))
const copyTextMock = vi.hoisted(() => vi.fn(async () => true))

vi.mock('vue-router', () => ({
    useRoute: () => ({ params: { id: '9' } }),
    useRouter: () => ({ back: vi.fn() })
}))

vi.mock('../api', () => ({
    orderApi: api
}))
vi.mock('../utils/clipboard', () => ({ copyText: copyTextMock }))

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
    copyTextMock.mockReset()
    copyTextMock.mockResolvedValue(true)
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
        expect(w.find('.refund-amount').text()).toBe('64.00 元')
    })

    it('待支付详情实时倒计时，归零不改订单状态并在卸载时清理定时器', async () => {
        vi.useFakeTimers()
        vi.setSystemTime(new Date('2026-12-11T10:00:00.000Z'))
        const setIntervalSpy = vi.spyOn(globalThis, 'setInterval')
        const clearIntervalSpy = vi.spyOn(globalThis, 'clearInterval')
        try {
            const w = await mountWithOrder({
                id: 19,
                routeName: '湛江—海口',
                shipName: '粤海一号',
                status: '待支付',
                totalAmount: 120,
                createTime: new Date(Date.now()).toISOString(),
                payTime: null,
                tickets: []
            })
            expect(w.find('.payment-countdown').text()).toContain('请在 15:00 内支付')
            expect(w.find('.payment-countdown').text()).toContain('倒计时仅供参考，超时请刷新状态')

            vi.advanceTimersByTime(61000)
            await flushPromises()
            expect(w.find('.payment-countdown').text()).toContain('请在 13:59 内支付')

            vi.advanceTimersByTime(14 * 60 * 1000)
            await flushPromises()
            expect(w.find('.payment-countdown').text()).toContain('请在 00:00 内支付')
            expect(w.text()).toContain('待支付')
            expect(vi.getTimerCount()).toBeGreaterThan(0)

            const countdownIds = setIntervalSpy.mock.calls
                .map((call, index) => call[1] === 1000 ? setIntervalSpy.mock.results[index].value : null)
                .filter(value => value !== null && value !== undefined)
            expect(countdownIds.length).toBeGreaterThan(0)
            w.unmount()
            wrapper = null
            expect(clearIntervalSpy.mock.calls.some(([id]) => countdownIds.includes(id))).toBe(true)
        } finally {
            setIntervalSpy.mockRestore()
            clearIntervalSpy.mockRestore()
            vi.useRealTimers()
        }
    })

    it('订单号与票号使用等宽字体复制按钮并反馈复制结果', async () => {
        const success = vi.spyOn(ElMessage, 'success')
        const error = vi.spyOn(ElMessage, 'error')
        copyTextMock.mockReset()
        copyTextMock
            .mockResolvedValueOnce(true)
            .mockResolvedValueOnce(false)
        try {
            const w = await mountWithOrder({
                id: 9,
                routeName: '湛江—海口',
                shipName: '粤海一号',
                status: '已支付',
                totalAmount: 120,
                createTime: '2026-05-01T08:30:00',
                payTime: '2026-05-01T08:35:00',
                tickets: [{
                    id: 91,
                    seatNo: 'A1',
                    passengerName: '张三',
                    idCard: '440100199001011018',
                    phone: '13800138001',
                    price: 120,
                    routeName: '湛江—海口',
                    shipName: '粤海一号',
                    departTime: '2026-05-02T09:00:00',
                    status: '已支付'
                }]
            })
            const buttons = w.findAll('.copy-button')
            expect(buttons).toHaveLength(2)
            expect(w.findAll('.mono')).toHaveLength(2)

            await buttons[0].trigger('click')
            await flushPromises()
            expect(copyTextMock).toHaveBeenNthCalledWith(1, '9')
            expect(success).toHaveBeenCalledWith('订单号已复制')

            await buttons[1].trigger('click')
            await flushPromises()
            expect(copyTextMock).toHaveBeenNthCalledWith(2, '91')
            expect(error).toHaveBeenCalledWith('票号复制失败，请手动复制')
        } finally {
            success.mockRestore()
            error.mockRestore()
        }
    })
})
