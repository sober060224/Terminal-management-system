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
    records: vi.fn(),
    summary: vi.fn()
}))
vi.mock('../../api', () => ({ sellerCheckInApi: api }))

import SellerCheckInRecords from './SellerCheckInRecords.vue'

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

const record = {
    id: 1,
    ticketId: 88,
    orderId: 10,
    scheduleId: 1,
    seatNo: 'A1',
    passengerName: '张三',
    status: '成功',
    failReason: '',
    checkTime: '2026-12-12T08:30:00',
    seller: { name: '王检票', username: 'seller01', status: 'DISABLED' },
    phone: '13800138000',
    idCard: '110101199001011234'
}

let wrappers = []

function mountPage() {
    const wrapper = mount(SellerCheckInRecords, {
        attachTo: document.body,
        global: { plugins: [ElementPlus] }
    })
    wrappers.push(wrapper)
    return wrapper
}

function summaryFor(schedule, totalSold, checkedInCount) {
    return { schedule, totalSold, checkedInCount, uncheckedCount: totalSold - checkedInCount }
}

beforeEach(() => {
    route.query = {}
    vi.clearAllMocks()
    api.schedules.mockResolvedValue({ data: [S1, S2] })
    api.summary.mockImplementation(id => Promise.resolve({
        data: summaryFor(id === 1 ? S1 : S2, id === 1 ? 20 : 40, id === 1 ? 7 : 9)
    }))
    api.records.mockResolvedValue({
        data: { items: [record], total: 1, page: 1, size: 10 }
    })
})

afterEach(() => {
    for (const wrapper of wrappers) wrapper.unmount()
    wrappers = []
    document.body.innerHTML = ''
})

describe('SellerCheckInRecords 检票记录页', () => {
    it('挂载时加载默认班次汇总与第 1 页记录，展示允许字段且不渲染隐私字段', async () => {
        const wrapper = mountPage()
        await flushPromises()

        expect(api.schedules).toHaveBeenCalledTimes(1)
        expect(api.summary).toHaveBeenCalledWith(1)
        expect(api.records).toHaveBeenLastCalledWith({ scheduleId: 1, page: 1, size: 10 })
        expect(wrapper.text()).toContain('总有效票数')
        expect(wrapper.text()).toContain('20')
        expect(wrapper.text()).toContain('王检票（已停用）')
        expect(wrapper.text()).toContain('A1')
        expect(wrapper.text()).toContain('张三')
        expect(wrapper.text()).toContain('成功')
        expect(wrapper.text()).toContain('非本次班')
        expect(wrapper.text()).not.toContain('13800138000')
        expect(wrapper.text()).not.toContain('110101199001011234')
        expect(wrapper.text()).not.toContain('手机号')
        expect(wrapper.text()).not.toContain('身份证号')
    })

    it('第 2 页后切换失败筛选会回到第 1 页并带上状态', async () => {
        const wrapper = mountPage()
        await flushPromises()
        const pagination = wrapper.findComponent({ name: 'ElPagination' })
        expect(pagination.exists()).toBe(true)
        pagination.vm.$emit('current-change', 2)
        await flushPromises()
        expect(api.records).toHaveBeenLastCalledWith({ scheduleId: 1, page: 2, size: 10 })

        const statusGroup = wrapper.findComponent({ name: 'ElRadioGroup' })
        statusGroup.vm.$emit('update:modelValue', '失败')
        await flushPromises()
        expect(api.records).toHaveBeenLastCalledWith({
            scheduleId: 1,
            status: '失败',
            page: 1,
            size: 10
        })
    })

    it('切班次同步刷新汇总与第 1 页记录', async () => {
        const wrapper = mountPage()
        await flushPromises()
        const select = wrapper.findComponent({ name: 'ElSelect' })
        select.vm.$emit('update:modelValue', 2)
        await flushPromises()

        expect(api.summary).toHaveBeenCalledWith(2)
        expect(api.records).toHaveBeenLastCalledWith({ scheduleId: 2, page: 1, size: 10 })
        expect(wrapper.text()).toContain('40')
    })

    it('旧班次 summary 的慢响应不会覆盖新班次计数', async () => {
        let resolveOldSummary
        api.summary.mockImplementation(id => {
            if (id === 1 && !resolveOldSummary) {
                return new Promise(resolve => { resolveOldSummary = resolve })
            }
            return Promise.resolve({ data: summaryFor(S2, 40, 9) })
        })
        const wrapper = mountPage()
        await flushPromises()

        const select = wrapper.findComponent({ name: 'ElSelect' })
        select.vm.$emit('update:modelValue', 2)
        await flushPromises()

        resolveOldSummary({ data: summaryFor(S1, 999, 1) })
        await flushPromises()

        expect(wrapper.text()).not.toContain('999')
        expect(wrapper.text()).toContain('40')
    })

    it('F2 跳转代售开票，F3 跳转检票核验', async () => {
        const wrapper = mountPage()
        await flushPromises()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
        await flushPromises()
        expect(push).toHaveBeenCalledWith('/seller/sell')

        push.mockClear()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F3' }))
        await flushPromises()
        expect(push).toHaveBeenCalledWith({
            path: '/seller/check-in',
            query: { scheduleId: '1' }
        })
    })

    it('班次请求挂起期间卸载不会补发汇总/记录或泄漏 keydown 监听', async () => {
        let resolveSchedules
        api.schedules.mockImplementationOnce(() => new Promise(resolve => { resolveSchedules = resolve }))
        const wrapper = mountPage()
        await flushPromises()
        expect(resolveSchedules).toBeTypeOf('function')

        wrapper.unmount()
        wrappers = wrappers.filter(item => item !== wrapper)
        resolveSchedules({ data: [S1, S2] })
        await flushPromises()

        expect(api.summary).not.toHaveBeenCalled()
        expect(api.records).not.toHaveBeenCalled()
        push.mockClear()
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
        await flushPromises()
        expect(push).not.toHaveBeenCalled()
    })

    it('管理端布局下返回检票核验留在 /admin，F2 不跳售票台', async () => {
        route.path = '/admin/check-ins'
        try {
            const wrapper = mountPage()
            await flushPromises()

            push.mockClear()
            await wrapper.findAll('button').find(b => b.text().includes('返回检票核验')).trigger('click')
            await flushPromises()
            expect(push).toHaveBeenCalledWith({ path: '/admin/check-in', query: { scheduleId: '1' } })

            push.mockClear()
            window.dispatchEvent(new KeyboardEvent('keydown', { key: 'F2' }))
            await flushPromises()
            expect(push).not.toHaveBeenCalled()
        } finally {
            route.path = '/seller/check-ins'
        }
    })
})
