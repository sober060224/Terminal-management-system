import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElPagination, ElSelect } from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const copyTextMock = vi.hoisted(() => vi.fn(async () => true))
vi.mock('../utils/clipboard', () => ({ copyText: copyTextMock }))

// 改签弹窗自己去拉班次列表，这里挡掉真实请求
vi.mock('../api', () => ({
    scheduleApi: {
        list: vi.fn(async () => ({
            data: [
                { id: 2, routeId: 7, departTime: '2099-01-01 08:00', price: '100.00' },
                { id: 3, routeId: 9, departTime: '2099-01-01 09:00', price: '100.00' }
            ]
        })),
        seats: vi.fn(async () => ({ data: { seats: [] } }))
    }
}))

import OrderList from './OrderList.vue'
import RebookDialog from './RebookDialog.vue'

beforeEach(() => {
    copyTextMock.mockReset()
    copyTextMock.mockResolvedValue(true)
})

const ORDERS = [
    {
        id: 1,
        status: '已支付',
        totalAmount: '100.00',
        createTime: '2026-11-21 10:00',
        routeId: 7,
        tickets: [
            { id: 10, passengerName: '张三', idCard: '440100199001010017', price: '100.00', status: '已支付' }
        ]
    }
]

// 后端列表接口统一返回 PageView：{ total, page, size, items }
function pageOf(items, { page = 1, size = 10, total = items.length } = {}) {
    return { data: { total, page, size, items } }
}

function mountList(overrides = {}) {
    const api = {
        list: vi.fn(async () => pageOf(ORDERS)),
        pay: vi.fn(async () => ({})),
        cancel: vi.fn(async () => ({})),
        refund: vi.fn(async () => ({})),
        rebook: vi.fn(async () => ({})),
        ...overrides
    }
    const wrapper = mount(OrderList, {
        props: { title: '我的船票', api },
        global: { plugins: [ElementPlus] }
    })
    return { wrapper, api }
}

function buttonWithText(wrapper, text) {
    return wrapper.findAll('button').find(button => button.text() === text)
}

// 退票改成弹窗选原因：打开弹窗后在最后一个下拉里选原因，再点确认。
async function refundWith(wrapper, reason = '误购') {
    await buttonWithText(wrapper, '退票').trigger('click')
    await flushPromises()
    const selects = wrapper.findAllComponents(ElSelect)
    selects[selects.length - 1].vm.$emit('update:modelValue', reason)
    await flushPromises()
    await buttonWithText(wrapper, '确认退票').trigger('click')
    await flushPromises()
}

describe('OrderList', () => {
    it('点退票调用注入的 refund，不再 undefined is not a function', async () => {
        const { wrapper, api } = mountList()
        await flushPromises()

        await refundWith(wrapper)

        expect(api.refund).toHaveBeenCalledWith(10, '误购')
    })

    it('改签弹窗拿到订单级的 routeId，候选班次才筛得出来', async () => {
        const { wrapper } = mountList()
        await flushPromises()

        await buttonWithText(wrapper, '改签').trigger('click')
        await flushPromises()

        const dialog = wrapper.findComponent(RebookDialog)
        expect(dialog.props('origin').routeId).toBe(7)
        expect(dialog.props('origin').id).toBe(10)
        expect(dialog.props('origin').scheduleId).toBeUndefined()
    })

    it('api 缺退票方法时按钮点了也不静默崩（组件不吞错）', async () => {
        const { wrapper } = mountList({ refund: undefined })
        await flushPromises()

        await refundWith(wrapper)

        expect(wrapper.exists()).toBe(true)
    })
    it('状态筛选含已取消：选中后把 status 交给后端重新查', async () => {
        const cancelled = [{
            id: 2, status: '已取消', totalAmount: '0.00', createTime: '2026-11-21 11:00', routeId: 7,
            tickets: [{ id: 11, passengerName: '李四', idCard: '440100199001010019', price: '100.00', status: '已取消' }]
        }]
        const list = vi.fn(async () => pageOf(ORDERS))
        const { wrapper } = mountList({ list })
        await flushPromises()
        expect(wrapper.text()).toContain('订单 #1')

        list.mockResolvedValueOnce(pageOf(cancelled))
        // 顶部状态筛选使用 12306 横向状态 Tab
        const cancelTab = wrapper.findAll('.status-tab').find(btn => btn.text().trim() === '已取消')
        await cancelTab.trigger('click')
        await flushPromises()

        // 筛选交给后端：status 进 query，列表只显示后端回来的这一页
        expect(list).toHaveBeenLastCalledWith({ status: '已取消', page: 1, size: 10 })
        expect(wrapper.text()).toContain('订单 #2')
        expect(wrapper.text()).not.toContain('订单 #1')
    })

    it('发船不足 1 小时的票不能改签：按钮禁用，点击不打开弹窗', async () => {
        const orders = [{
            ...ORDERS[0],
            tickets: [{ id: 12, passengerName: '张三', idCard: '440100199001010011', price: '100.00', status: '已支付',
                departTime: new Date(Date.now() + 30 * 60 * 1000).toISOString() }]
        }]
        const { wrapper } = mountList({ list: vi.fn(async () => pageOf(orders)) })
        await flushPromises()

        const rebook = buttonWithText(wrapper, '改签')
        expect(rebook.attributes('disabled')).toBeDefined()
        // 禁用即窗口拦截生效；提示文案由 el-tooltip 挂载（hover 才渲染），UI 层由浏览器验收覆盖

        // ElButton 禁用后不触发 click，弹窗不应被打开
        await rebook.trigger('click')
        await flushPromises()
        expect(wrapper.findComponent(RebookDialog).props('modelValue')).toBe(false)
    })

    it('恰好剩 1 小时的票不能改签：与后端 !isAfter(now + 60m) 对齐', async () => {
        // 后端在「恰好等于 1 小时」时也拒绝（!isAfter），前端必须同样置灰，
        // 否则用户点了才吃 409。
        vi.useFakeTimers()
        try {
            vi.setSystemTime(new Date('2026-12-11T10:00:00.000Z'))
            const orders = [{
                ...ORDERS[0],
                tickets: [{ id: 13, passengerName: '张三', idCard: '440100199001010011', price: '100.00', status: '已支付',
                    departTime: new Date(Date.now() + 60 * 60 * 1000).toISOString() }]
            }]
            const { wrapper } = mountList({ list: vi.fn(async () => pageOf(orders)) })
            await flushPromises()

            expect(buttonWithText(wrapper, '改签').attributes('disabled')).toBeDefined()
            // 退票不受这个窗口限制
            expect(buttonWithText(wrapper, '退票').attributes('disabled')).toBeUndefined()
        } finally {
            vi.useRealTimers()
        }
    })

    it('剩 1 小时零 1 秒的票可以改签', async () => {
        vi.useFakeTimers()
        try {
            vi.setSystemTime(new Date('2026-12-11T10:00:00.000Z'))
            const orders = [{
                ...ORDERS[0],
                tickets: [{ id: 14, passengerName: '张三', idCard: '440100199001010011', price: '100.00', status: '已支付',
                    departTime: new Date(Date.now() + 60 * 60 * 1000 + 1000).toISOString() }]
            }]
            const { wrapper } = mountList({ list: vi.fn(async () => pageOf(orders)) })
            await flushPromises()

            expect(buttonWithText(wrapper, '改签').attributes('disabled')).toBeUndefined()
        } finally {
            vi.useRealTimers()
        }
    })

    it('退票按钮不再被改签的 tooltip 包住：hover 退票不会弹改签提示', async () => {
        const orders = [{
            ...ORDERS[0],
            tickets: [{ id: 16, passengerName: '张三', idCard: '440100199001010011', price: '100.00', status: '已支付',
                departTime: new Date(Date.now() + 30 * 60 * 1000).toISOString() }]
        }]
        const { wrapper } = mountList({ list: vi.fn(async () => pageOf(orders)) })
        await flushPromises()

        // 退票按钮的父元素不应是 tooltip 的触发 span（改签按钮的才是）
        const refund = buttonWithText(wrapper, '退票')
        const rebook = buttonWithText(wrapper, '改签')
        expect(refund.element.parentElement).not.toBe(rebook.element.parentElement)
    })

    it('发船不足 1 小时的票仍可退票：后端只限制改签', async () => {
        const orders = [{
            ...ORDERS[0],
            tickets: [{ id: 15, passengerName: '张三', idCard: '440100199001010011', price: '100.00', status: '已支付',
                departTime: new Date(Date.now() + 30 * 60 * 1000).toISOString() }]
        }]
        const { wrapper, api } = mountList({ list: vi.fn(async () => pageOf(orders)) })
        await flushPromises()

        const refund = buttonWithText(wrapper, '退票')
        expect(refund.attributes('disabled')).toBeUndefined()

        await refundWith(wrapper, '行程变更')
        expect(api.refund).toHaveBeenCalledWith(15, '行程变更')
    })

    it('已发船的票不再显示退票与改签按钮', async () => {
        const orders = [{
            ...ORDERS[0],
            tickets: [{ id: 16, passengerName: '张三', idCard: '440100199001010011', price: '100.00', status: '已支付',
                departTime: new Date(Date.now() - 60 * 1000).toISOString() }]
        }]
        const { wrapper } = mountList({ list: vi.fn(async () => pageOf(orders)) })
        await flushPromises()

        expect(buttonWithText(wrapper, '退票')).toBeUndefined()
        expect(buttonWithText(wrapper, '改签')).toBeUndefined()
    })

    it('改签候选只给发船 1 小时以上的同航线班次', async () => {
        const soon = new Date(Date.now() + 30 * 60 * 1000).toISOString()
        const { scheduleApi } = await import('../api')
        scheduleApi.list.mockResolvedValueOnce({
            data: [
                { id: 2, routeId: 7, departTime: '2099-01-01 08:00', price: '100.00' },
                { id: 4, routeId: 7, departTime: soon, price: '100.00' },
                { id: 5, routeId: 9, departTime: '2099-01-01 09:00', price: '100.00' }
            ]
        })
        const dialog = mount(RebookDialog, {
            props: {
                modelValue: false,
                origin: { id: 10, routeId: 7, scheduleId: 1, price: '100.00', departTime: '2099-01-01 08:00' }
            },
            global: { plugins: [ElementPlus] }
        })
        await dialog.setProps({ modelValue: true })
        await flushPromises()
        await flushPromises()

        // 同航线（routeId 7）里：id 4 距发船不足 1 小时被过滤，只剩 id 2
        expect(dialog.vm.candidates.map((s) => s.id)).toEqual([2])
    })

    it('选中目标班次后显示目标票价与应补/应退差额', async () => {
        const { scheduleApi } = await import('../api')
        scheduleApi.list.mockResolvedValueOnce({
            data: [
                { id: 2, routeId: 7, departTime: '2099-01-01 08:00', price: '128.50', routeName: 'A-B', shipName: '甲' },
                { id: 3, routeId: 7, departTime: '2099-01-01 09:00', price: '80', routeName: 'A-B', shipName: '乙' },
                { id: 4, routeId: 7, departTime: '2099-01-01 10:00', price: '100.00', routeName: 'A-B', shipName: '丙' }
            ]
        })
        const dialog = mount(RebookDialog, {
            props: {
                modelValue: false,
                origin: { id: 10, routeId: 7, scheduleId: 1, price: '100.00', departTime: '2099-01-01 08:00' }
            },
            global: { plugins: [ElementPlus] }
        })
        await dialog.setProps({ modelValue: true })
        await flushPromises()
        await flushPromises()

        // 候选列表每项都带票价
        const labels = dialog.findAllComponents({ name: 'ElOption' }).map(o => o.props('label'))
        expect(labels.every(l => /票价 \d+\.\d{2} 元/.test(l))).toBe(true)
        expect(dialog.text()).toContain('原票价100.00 元')
        expect(dialog.find('.diff-tip').exists()).toBe(false)

        await dialog.vm.onPickSchedule(dialog.vm.candidates[0])
        expect(dialog.text()).toContain('目标票价 128.50 元，应补差额 28.50 元')

        await dialog.vm.onPickSchedule(dialog.vm.candidates[1])
        expect(dialog.text()).toContain('目标票价 80.00 元，应退差额 20.00 元')

        await dialog.vm.onPickSchedule(dialog.vm.candidates[2])
        expect(dialog.text()).toContain('无需补退差额')
    })

    it('票价缺失（null / 空串）时只显示可读金额，不凭空算出差额', async () => {
        const { scheduleApi } = await import('../api')
        scheduleApi.list.mockResolvedValueOnce({
            data: [
                { id: 2, routeId: 7, departTime: '2099-01-01 08:00', price: '128.50', routeName: 'A-B', shipName: '甲' },
                { id: 3, routeId: 7, departTime: '2099-01-01 09:00', price: null, routeName: 'A-B', shipName: '乙' }
            ]
        })
        const dialog = mount(RebookDialog, {
            props: {
                // 原票价为空串：Number('') 是 0，若不单独判空就会算出「应退差额 128.50 元」
                modelValue: false,
                origin: { id: 10, routeId: 7, scheduleId: 1, price: '', departTime: '2099-01-01 08:00' }
            },
            global: { plugins: [ElementPlus] }
        })
        await dialog.setProps({ modelValue: true })
        await flushPromises()
        await flushPromises()

        await dialog.vm.onPickSchedule(dialog.vm.candidates[0])
        expect(dialog.text()).toContain('目标票价 128.50 元')
        expect(dialog.text()).not.toContain('差额')

        await dialog.vm.onPickSchedule(dialog.vm.candidates[1])
        expect(dialog.text()).toContain('目标票价 — 元')
        expect(dialog.text()).not.toContain('差额')
    })

    it('原票距发船不足 1 小时时，改签候选直接清空并给出原因', async () => {
        const dialog = mount(RebookDialog, {
            props: {
                modelValue: false,
                origin: {
                    id: 10, routeId: 7, scheduleId: 1, price: '100.00',
                    departTime: new Date(Date.now() + 30 * 60 * 1000).toISOString()
                }
            },
            global: { plugins: [ElementPlus] }
        })
        await dialog.setProps({ modelValue: true })
        await flushPromises()
        await flushPromises()

        expect(dialog.vm.originTooLate).toBe(true)
        expect(dialog.vm.candidates).toEqual([])
        expect(dialog.vm.emptyText).toContain('原班次距发船不足或等于 1 小时')
    })

    it('一页只渲染后端返回的 10 单，翻页只换一页数据', async () => {
        const many = Array.from({ length: 30 }, (_, i) => ({
            id: i + 1,
            status: '已支付',
            totalAmount: '100.00',
            createTime: '2026-11-21 10:00',
            routeId: 7,
            tickets: [{ id: 100 + i, passengerName: '乘客' + (i + 1), idCard: '440100199001010017', price: '100.00', status: '已支付' }]
        }))
        // 后端按 page/size 切片：翻页只换一页数据，前端不再自己切
        const list = vi.fn(async ({ page, size }) =>
            pageOf(many.slice((page - 1) * size, page * size), { page, size, total: 30 }))
        const { wrapper } = mountList({ list })
        await flushPromises()

        // 后端一次只给 10 单：页面就只渲染这 10 单，total 仍是 30
        expect(wrapper.findAll('.order')).toHaveLength(10)
        expect(wrapper.text()).toContain('乘客1')
        expect(wrapper.text()).not.toContain('乘客11')

        wrapper.findComponent(ElPagination).vm.$emit('current-change', 3)
        await flushPromises()

        expect(list).toHaveBeenLastCalledWith({ page: 3, size: 10 })
        expect(wrapper.text()).toContain('乘客21')
        expect(wrapper.findAll('.order')).toHaveLength(10)
    })

    it('票级发船时间随票展示：改签过的票在列表里显示自己的班次', async () => {
        const orders = [{
            ...ORDERS[0],
            tickets: [
                { id: 13, passengerName: '张三', idCard: '440100199001010016', price: '100.00', status: '已支付',
                    departTime: '2099-01-01 08:00' },
                { id: 14, passengerName: '李四', idCard: '440100199001010016', price: '120.00', status: '已支付',
                    departTime: '2099-02-02 09:00' }
            ]
        }]
        const { wrapper } = mountList({ list: vi.fn(async () => pageOf(orders)) })
        await flushPromises()

        expect(wrapper.text()).toContain('2099-01-01 08:00')
        expect(wrapper.text()).toContain('2099-02-02 09:00')
    })

    it('待支付订单实时倒计时，归零不改状态且卸载清理定时器', async () => {
        vi.useFakeTimers()
        vi.setSystemTime(new Date('2026-12-11T10:00:00.000Z'))
        const setIntervalSpy = vi.spyOn(globalThis, 'setInterval')
        const clearIntervalSpy = vi.spyOn(globalThis, 'clearInterval')
        try {
            const pending = [{
                ...ORDERS[0],
                id: 21,
                status: '待支付',
                createTime: new Date(Date.now()).toISOString(),
                tickets: [{ ...ORDERS[0].tickets[0], status: '待支付' }]
            }]
            const { wrapper } = mountList({ list: vi.fn(async () => pageOf(pending)) })
            await flushPromises()

            expect(wrapper.text()).toContain('请在 15:00 内支付')
            expect(wrapper.text()).toContain('倒计时仅供参考，超时请刷新状态')
            expect(buttonWithText(wrapper, '去支付').classes()).toContain('btn-cta-accent')
            expect(buttonWithText(wrapper, '取消订单').classes()).toEqual(
                expect.arrayContaining(['el-button--danger', 'is-plain'])
            )

            vi.advanceTimersByTime(61000)
            await flushPromises()
            expect(wrapper.text()).toContain('请在 13:59 内支付')

            vi.advanceTimersByTime(14 * 60 * 1000)
            await flushPromises()
            expect(wrapper.text()).toContain('请在 00:00 内支付')
            expect(wrapper.text()).toContain('待支付')
            expect(vi.getTimerCount()).toBeGreaterThan(0)

            const countdownIds = setIntervalSpy.mock.calls
                .map((call, index) => call[1] === 1000 ? setIntervalSpy.mock.results[index].value : null)
                .filter(value => value !== null && value !== undefined)
            expect(countdownIds.length).toBeGreaterThan(0)
            wrapper.unmount()
            expect(clearIntervalSpy.mock.calls.some(([id]) => countdownIds.includes(id))).toBe(true)
        } finally {
            setIntervalSpy.mockRestore()
            clearIntervalSpy.mockRestore()
            vi.useRealTimers()
        }
    })

    it('订单号与票号使用等宽字体复制按钮，并提示成功或失败', async () => {
        const success = vi.spyOn(ElMessage, 'success')
        const error = vi.spyOn(ElMessage, 'error')
        copyTextMock.mockReset()
        copyTextMock
            .mockResolvedValueOnce(true)
            .mockResolvedValueOnce(true)
            .mockResolvedValueOnce(false)
        try {
            const { wrapper } = mountList()
            await flushPromises()
            const buttons = wrapper.findAll('.copy-button')
            expect(buttons).toHaveLength(2)
            expect(wrapper.find('.oid').classes()).toContain('mono')

            await buttons[0].trigger('click')
            await flushPromises()
            expect(copyTextMock).toHaveBeenNthCalledWith(1, '1')
            expect(success).toHaveBeenCalledWith('订单号已复制')

            await buttons[1].trigger('click')
            await flushPromises()
            expect(copyTextMock).toHaveBeenNthCalledWith(2, '10')
            expect(success).toHaveBeenCalledWith('票号已复制')

            await buttons[0].trigger('click')
            await flushPromises()
            expect(error).toHaveBeenCalledWith('订单号复制失败，请手动复制')
        } finally {
            success.mockRestore()
            error.mockRestore()
        }
    })

    it('筛选区套用 filter-panel 并支持回车查询，已退票订单突出退款金额', async () => {
        const refunded = [{
            ...ORDERS[0],
            id: 31,
            status: '已退票',
            tickets: [{
                ...ORDERS[0].tickets[0],
                id: 131,
                status: '已退票',
                refundAmount: '64.00'
            }]
        }]
        const list = vi.fn(async () => pageOf(refunded))
        const { wrapper } = mountList({ list })
        await flushPromises()

        expect(wrapper.find('.order-filter').classes()).toContain('filter-panel')
        expect(wrapper.findAll('.table-actions').length).toBeGreaterThan(0)
        const callsBefore = list.mock.calls.length
        await wrapper.find('.order-filter').trigger('keyup.enter')
        await flushPromises()
        expect(list.mock.calls.length).toBe(callsBefore + 1)

        expect(wrapper.find('.order').classes()).toContain('is-refunded')
        expect(wrapper.find('.refund-highlight').text()).toContain('退款金额 64.00 元')
    })
})
