import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const push = vi.hoisted(() => vi.fn())
const route = vi.hoisted(() => ({ query: {} }))
vi.mock('vue-router', () => ({
    useRoute: () => route,
    useRouter: () => ({ push })
}))

const api = vi.hoisted(() => ({
    schedules: vi.fn(),
    preview: vi.fn(),
    submit: vi.fn(),
    summary: vi.fn()
}))
vi.mock('../../api', () => ({ sellerCheckInApi: api }))

import SellerCheckIn from './SellerCheckIn.vue'

const S1 = {
    id: 1,
    routeName: '广州—海口',
    shipName: '椰香号',
    departTime: '2026-12-12T08:00:00',
    arriveTime: '2026-12-12T12:00:00',
    status: '售票中'
}
const S2 = {
    id: 2,
    routeName: '广州—海口',
    shipName: '椰香号',
    departTime: '2026-12-13T08:00:00',
    arriveTime: '2026-12-13T12:00:00',
    status: '已发船'
}

let wrappers = []

function mountPage() {
    const wrapper = mount(SellerCheckIn, {
        attachTo: document.body,
        global: { plugins: [ElementPlus] }
    })
    wrappers.push(wrapper)
    return wrapper
}

function findButton(wrapper, text) {
    return wrapper.findAll('button').find(button => button.text().includes(text))
}

async function clickText(wrapper, text) {
    const button = findButton(wrapper, text)
    expect(button, `button ${text}`).toBeTruthy()
    await button.trigger('click')
    await flushPromises()
    return button
}

function inputOf(wrapper) {
    return wrapper.find('.checkin-input input')
}

function summaryFor(schedule, totalSold = 10, checkedInCount = 2) {
    return {
        schedule,
        totalSold,
        checkedInCount,
        uncheckedCount: totalSold - checkedInCount
    }
}

function successSubmit() {
    return {
        mode: 'TICKET',
        schedule: S1,
        orderId: 10,
        orderStatus: '已支付',
        successCount: 1,
        failedCount: 0,
        skippedCount: 0,
        seller: { name: '王检票', status: 'ACTIVE' },
        items: [{
            checkInId: 101,
            ticketId: 88,
            orderId: 10,
            scheduleId: 1,
            seatNo: 'A1',
            passengerName: '张三',
            ticketStatus: '已检票',
            outcome: 'SUCCESS',
            failReason: null,
            checkTime: '2026-12-12T08:30:00'
        }]
    }
}

beforeEach(() => {
    route.query = {}
    vi.clearAllMocks()
    api.schedules.mockResolvedValue({ data: [S1, S2] })
    api.summary.mockImplementation(id => Promise.resolve({
        data: summaryFor(id === 1 ? S1 : S2)
    }))
    api.preview.mockResolvedValue({
        data: {
            mode: 'TICKET',
            schedule: S1,
            orderId: 10,
            orderStatus: '已支付',
            totalCount: 1,
            checkableCount: 1,
            uncheckableCount: 0,
            items: [{
                ticketId: 88,
                orderId: 10,
                scheduleId: 1,
                seatNo: 'A1',
                passengerName: '张三',
                ticketStatus: '已支付',
                checkable: true,
                failReason: null
            }]
        }
    })
    api.submit.mockResolvedValue({ data: successSubmit() })
})

afterEach(() => {
    for (const wrapper of wrappers) wrapper.unmount()
    wrappers = []
    document.body.innerHTML = ''
    vi.useRealTimers()
    vi.clearAllTimers()
})

describe('SellerCheckIn 检票核验台', () => {
    it('挂载时加载班次、默认选中售票中班次并自动聚焦主输入框', async () => {
        const wrapper = mountPage()
        await flushPromises()

        expect(api.schedules).toHaveBeenCalledTimes(1)
        expect(api.summary).toHaveBeenCalledWith(1)
        expect(wrapper.text()).toContain('广州—海口')
        expect(inputOf(wrapper).exists()).toBe(true)
        expect(document.activeElement).toBe(inputOf(wrapper).element)
    })

    it('按票号预览与提交只发送互斥的票号参数', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await inputOf(wrapper).setValue(' 88 ')
        await clickText(wrapper, '查询预览')
        expect(api.preview).toHaveBeenLastCalledWith({ scheduleId: 1, ticketId: 88 })
        const previewPayload = api.preview.mock.calls.at(-1)[0]
        expect(previewPayload).not.toHaveProperty('orderId')
        expect(previewPayload).not.toHaveProperty('sellerId')
        expect(previewPayload).not.toHaveProperty('userId')

        api.submit.mockResolvedValueOnce({ data: successSubmit() })
        await clickText(wrapper, '确认检票')
        expect(api.submit).toHaveBeenLastCalledWith({ scheduleId: 1, ticketId: 88 })
        expect(api.submit.mock.calls.at(-1)[0]).not.toHaveProperty('orderId')
    })

    it('切换到按订单号后只发送互斥的订单号参数', async () => {
        const wrapper = mountPage()
        await flushPromises()
        const radioGroup = wrapper.findComponent({ name: 'ElRadioGroup' })
        radioGroup.vm.$emit('update:modelValue', 'order')
        await flushPromises()
        await inputOf(wrapper).setValue('77')
        await clickText(wrapper, '查询预览')
        expect(api.preview).toHaveBeenLastCalledWith({ scheduleId: 1, orderId: 77 })
        const payload = api.preview.mock.calls.at(-1)[0]
        expect(payload).not.toHaveProperty('ticketId')
        expect(payload).not.toHaveProperty('sellerId')
        expect(payload).not.toHaveProperty('userId')
    })

    it('全成功显示绿色提示，2 秒后收起但保留结果表并刷新汇总', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await inputOf(wrapper).setValue('88')
        const summaryCallsBefore = api.summary.mock.calls.length
        vi.useFakeTimers()
        await clickText(wrapper, '确认检票')
        await flushPromises()

        expect(wrapper.find('.checkin-feedback').text()).toContain('检票成功（共 1 张）')
        expect(wrapper.find('.checkin-feedback').classes()).toContain('is-success')
        expect(wrapper.text()).toContain('最近一次检票结果')
        expect(api.summary.mock.calls.length).toBeGreaterThan(summaryCallsBefore)

        vi.advanceTimersByTime(2000)
        await flushPromises()
        expect(wrapper.find('.checkin-feedback').exists()).toBe(false)
        expect(wrapper.text()).toContain('A1')
    })

    it('核验结束后清空并重新聚焦输入框，会话快显仅保留最近 5 条并区分绿红状态', async () => {
        vi.useFakeTimers()
        vi.setSystemTime(new Date('2026-12-12T08:30:00.000Z'))
        const wrapper = mountPage()
        await flushPromises()
        const input = inputOf(wrapper)
        const base = successSubmit()

        for (let index = 1; index <= 6; index += 1) {
            const succeeded = index % 2 === 0
            api.submit.mockResolvedValueOnce({
                data: {
                    ...base,
                    successCount: succeeded ? 1 : 0,
                    failedCount: succeeded ? 0 : 1,
                    skippedCount: 0,
                    items: [{
                        ...base.items[0],
                        ticketId: 100 + index,
                        outcome: succeeded ? 'SUCCESS' : 'FAILED',
                        failReason: succeeded ? null : `第${index}次失败`,
                        checkTime: '2026-12-12T08:30:00'
                    }]
                }
            })
            await input.setValue(String(100 + index))
            await clickText(wrapper, '确认检票')
            await flushPromises()

            expect(input.element.value).toBe('')
            expect(document.activeElement).toBe(input.element)
        }

        const items = wrapper.findAll('.recent-item')
        expect(items).toHaveLength(5)
        expect(wrapper.findAll('.recent-item.is-success')).toHaveLength(3)
        expect(wrapper.findAll('.recent-item.is-failure')).toHaveLength(2)
        expect(items[0].text()).toContain('检票成功')
        expect(items[0].text()).toContain('核验通过')
        expect(items[0].text()).toContain('2026-12-12 08:30:00')
        expect(items[1].text()).toContain('检票失败')
        expect(items[1].text()).toContain('第5次失败')
        expect(wrapper.find('.recent-results').text()).not.toContain('第1次失败')
    })

    it('整单部分成功展示成功、跳过与失败明细，警告横幅不自动收起', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await inputOf(wrapper).setValue('88')
        api.submit.mockResolvedValueOnce({
            data: {
                mode: 'ORDER',
                schedule: S1,
                orderId: 10,
                orderStatus: '已支付',
                successCount: 1,
                failedCount: 1,
                skippedCount: 1,
                seller: { name: '王检票', status: 'DISABLED' },
                items: [
                    { ticketId: 88, orderId: 10, scheduleId: 1, seatNo: 'A1', passengerName: '张三', ticketStatus: '已检票', outcome: 'SUCCESS', failReason: null, checkInId: 1 },
                    { ticketId: 89, orderId: 10, scheduleId: 2, seatNo: 'B2', passengerName: '李四', ticketStatus: '已支付', outcome: 'SKIPPED', failReason: '非本次班', checkInId: null },
                    { ticketId: 90, orderId: 10, scheduleId: 1, seatNo: 'C3', passengerName: '王五', ticketStatus: '已退票', outcome: 'FAILED', failReason: '已退票', checkInId: 2 }
                ]
            }
        })
        await clickText(wrapper, '确认检票')
        await flushPromises()

        expect(wrapper.find('.checkin-feedback').classes()).toContain('is-partial')
        expect(wrapper.text()).toContain('部分检票成功')
        expect(wrapper.text()).toContain('非本次班')
        expect(wrapper.text()).toContain('已退票')
        expect(wrapper.text()).toContain('已跳过')
        expect(wrapper.text()).toContain('王检票（已停用）')
    })

    it('后端返回误导性 message 时仍按计数与明细显示红色失败反馈', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await inputOf(wrapper).setValue('88')
        api.submit.mockResolvedValueOnce({
            success: true,
            message: '检票成功',
            data: {
                mode: 'TICKET',
                schedule: S1,
                orderId: 10,
                orderStatus: '已支付',
                successCount: 0,
                failedCount: 1,
                skippedCount: 0,
                seller: { name: '王检票' },
                items: [{ ticketId: 88, orderId: 10, scheduleId: 1, seatNo: 'A1', passengerName: '张三', ticketStatus: '已检票', outcome: 'FAILED', failReason: '已检票', checkInId: 3 }]
            }
        })
        await clickText(wrapper, '确认检票')
        await flushPromises()

        expect(wrapper.find('.checkin-feedback').classes()).toContain('is-failure')
        expect(wrapper.text()).toContain('检票未通过：失败 1 张')
        expect(wrapper.text()).not.toContain('检票成功（共')
        expect(wrapper.text()).toContain('已检票')
    })

    it('主输入框 Enter 两段式提交且 F2 / F3 可用，按钮和遮罩会拦截快捷键', async () => {
        const wrapper = mountPage()
        await flushPromises()
        const input = inputOf(wrapper).element
        await inputOf(wrapper).setValue('88')
        const enter = () => input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }))

        enter()
        await flushPromises()
        expect(api.preview).toHaveBeenCalledTimes(1)
        expect(api.submit).not.toHaveBeenCalled()

        enter()
        await flushPromises()
        expect(api.submit).toHaveBeenCalledTimes(1)

        push.mockClear()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
        await flushPromises()
        expect(push).toHaveBeenCalledWith('/seller/sell')

        input.blur()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F3' }))
        await flushPromises()
        expect(document.activeElement).toBe(input)

        const button = wrapper.find('.submit-button').element
        const previewCalls = api.preview.mock.calls.length
        const submitCalls = api.submit.mock.calls.length
        push.mockClear()
        button.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
        await flushPromises()
        expect(api.preview).toHaveBeenCalledTimes(previewCalls)
        expect(api.submit).toHaveBeenCalledTimes(submitCalls)

        button.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2', bubbles: true }))
        await flushPromises()
        expect(push).toHaveBeenCalledWith('/seller/sell')

        push.mockClear()
        input.blur()
        button.dispatchEvent(new KeyboardEvent('keydown', { key: 'F3', bubbles: true }))
        await flushPromises()
        expect(document.activeElement).toBe(input)

        const overlay = document.createElement('div')
        overlay.className = 'el-overlay'
        overlay.innerHTML = '<div class="el-overlay-dialog"></div>'
        document.body.appendChild(overlay)
        push.mockClear()
        const overlayPreviewCalls = api.preview.mock.calls.length
        const overlaySubmitCalls = api.submit.mock.calls.length
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F3' }))
        input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
        await flushPromises()
        expect(push).not.toHaveBeenCalled()
        expect(api.preview).toHaveBeenCalledTimes(overlayPreviewCalls)
        expect(api.submit).toHaveBeenCalledTimes(overlaySubmitCalls)
        overlay.remove()
    })

    it('切班次后旧 preview 与旧 summary 的晚响应不会覆盖新班次', async () => {
        let resolveOldSummary
        let resolveOldPreview
        api.schedules.mockResolvedValueOnce({ data: [S1, S2] })
        api.summary.mockImplementation(id => {
            if (id === 1 && !resolveOldSummary) {
                return new Promise(resolve => { resolveOldSummary = resolve })
            }
            return Promise.resolve({ data: summaryFor(S2, 30, 5) })
        })
        api.preview.mockImplementationOnce(() => new Promise(resolve => { resolveOldPreview = resolve }))

        const wrapper = mountPage()
        await flushPromises()
        await inputOf(wrapper).setValue('88')
        await clickText(wrapper, '查询预览')
        expect(resolveOldPreview).toBeTypeOf('function')

        const select = wrapper.findComponent({ name: 'ElSelect' })
        select.vm.$emit('update:modelValue', 2)
        await flushPromises()
        expect(api.summary).toHaveBeenCalledWith(2)

        resolveOldSummary({ data: summaryFor(S1, 999, 1) })
        resolveOldPreview({
            data: {
                mode: 'TICKET',
                schedule: S1,
                orderId: 999,
                orderStatus: '已支付',
                totalCount: 1,
                checkableCount: 1,
                uncheckableCount: 0,
                items: [{ ticketId: 999, orderId: 999, seatNo: 'Z9' }]
            }
        })
        await flushPromises()

        expect(wrapper.text()).not.toContain('999')
        expect(wrapper.text()).not.toContain('Z9')
        expect(wrapper.text()).not.toContain('待确认预览')
        expect(wrapper.text()).toContain('30')
    })

    it('班次请求挂起期间卸载会移除全局 keydown 监听', async () => {
        let resolveSchedules
        api.schedules.mockImplementationOnce(() => new Promise(resolve => { resolveSchedules = resolve }))
        const wrapper = mountPage()
        await flushPromises()
        expect(resolveSchedules).toBeTypeOf('function')

        wrapper.unmount()
        wrappers = wrappers.filter(item => item !== wrapper)
        resolveSchedules({ data: [S1, S2] })
        await flushPromises()

        push.mockClear()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
        await flushPromises()
        expect(push).not.toHaveBeenCalled()
    })

    it('切班次后旧提交的晚响应不会覆盖新班次或锁定确认按钮', async () => {
        let resolveSubmit
        api.submit.mockImplementationOnce(() => new Promise(resolve => { resolveSubmit = resolve }))
        const wrapper = mountPage()
        await flushPromises()
        await inputOf(wrapper).setValue('88')
        await clickText(wrapper, '确认检票')
        expect(resolveSubmit).toBeTypeOf('function')
        expect(wrapper.find('.submit-button').element.disabled).toBe(true)

        const select = wrapper.findComponent({ name: 'ElSelect' })
        select.vm.$emit('update:modelValue', 2)
        await flushPromises()
        expect(wrapper.find('.submit-button').element.disabled).toBe(false)

        resolveSubmit({ data: successSubmit() })
        await flushPromises()
        expect(wrapper.find('.checkin-feedback').exists()).toBe(false)
        expect(wrapper.text()).not.toContain('最近一次检票结果')
        expect(wrapper.find('.submit-button').element.disabled).toBe(false)

        await inputOf(wrapper).setValue('99')
        await clickText(wrapper, '确认检票')
        expect(api.submit).toHaveBeenLastCalledWith({ scheduleId: 2, ticketId: 99 })
    })
})

    it('管理端布局下「查看本班次记录」留在 /admin，F2 不跳售票台', async () => {
        route.path = '/admin/check-in'
        try {
            const wrapper = mountPage()
            await flushPromises()

            push.mockClear()
            await clickText(wrapper, '查看本班次记录')
            expect(push).toHaveBeenCalledWith({ path: '/admin/check-ins', query: { scheduleId: '1' } })

            // 管理端没有代售开票页：F2 不能把人切回售票员布局
            push.mockClear()
            window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
            await flushPromises()
            expect(push).not.toHaveBeenCalled()
            expect(wrapper.find('.shortcut-tip').text()).not.toContain('F2')
        } finally {
            route.path = '/seller/check-in'
        }
    })

    it('售票端布局下同一按钮仍去 /seller，F2 仍跳代售开票', async () => {
        route.path = '/seller/check-in'
        const wrapper = mountPage()
        await flushPromises()

        push.mockClear()
        await clickText(wrapper, '查看本班次记录')
        expect(push).toHaveBeenCalledWith({ path: '/seller/check-ins', query: { scheduleId: '1' } })

        push.mockClear()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
        await flushPromises()
        expect(push).toHaveBeenCalledWith('/seller/sell')
        expect(wrapper.find('.shortcut-tip').text()).toContain('F2')
    })
