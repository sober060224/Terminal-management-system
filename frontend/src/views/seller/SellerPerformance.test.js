import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import ElementPlus, { ElDatePicker } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
    mine: vi.fn()
}))
const userState = vi.hoisted(() => ({
    isAdmin: false
}))
const push = vi.hoisted(() => vi.fn())
const echarts = vi.hoisted(() => {
    const chart = {
        setOption: vi.fn(),
        resize: vi.fn(),
        dispose: vi.fn()
    }
    return {
        chart,
        init: vi.fn(() => chart),
        use: vi.fn()
    }
})

vi.mock('../../api', () => ({ sellerPerformanceApi: api }))
vi.mock('../../store/user', () => ({
    useUserStore: () => ({ isAdmin: userState.isAdmin }),
    ROLE_NAMES: {
        ADMIN: '系统管理员',
        SELLER: '售票员',
        PASSENGER: '乘客'
    }
}))
vi.mock('vue-router', () => ({
    useRouter: () => ({ push })
}))
vi.mock('echarts/core', () => ({
    init: echarts.init,
    use: echarts.use
}))
vi.mock('echarts/charts', () => ({
    LineChart: {},
    BarChart: {},
    PieChart: {}
}))
vi.mock('echarts/components', () => ({
    TooltipComponent: {},
    LegendComponent: {},
    GridComponent: {}
}))
vi.mock('echarts/renderers', () => ({
    CanvasRenderer: {}
}))

import SellerPerformance from './SellerPerformance.vue'

const performance = {
    sellerId: 9,
    username: 'seller09',
    sellerName: '李售票',
    role: 'SELLER',
    status: 'ACTIVE',
    filtered: true,
    allTime: {
        totalOrders: 12,
        totalTickets: 30,
        validTickets: 27,
        totalRevenue: 8800
    },
    period: {
        dateFrom: '2026-11-14',
        dateTo: '2026-12-13',
        totalOrders: 4,
        totalTickets: 10,
        validTickets: 9,
        totalRevenue: 3200
    },
    dailyTrend: [{
        date: '2026-12-01',
        paidOrderCount: 2,
        issuedTickets: 5,
        validTickets: 4,
        netRevenue: 1600
    }],
    phone: '13800138000',
    idCard: '110101199001011234',
    password: 'secret-value',
    passwordHash: 'hash-value'
}

let wrappers = []

function mountPage() {
    const wrapper = mount(SellerPerformance, {
        attachTo: document.body,
        global: { plugins: [ElementPlus] }
    })
    wrappers.push(wrapper)
    return wrapper
}

function findButton(wrapper, text) {
    return wrapper.findAll('button').find(button => button.text().includes(text))
}

beforeEach(() => {
    vi.clearAllMocks()
    userState.isAdmin = false
    api.mine.mockResolvedValue({ data: performance })
})

afterEach(() => {
    for (const wrapper of wrappers) wrapper.unmount()
    wrappers = []
    document.body.innerHTML = ''
})

describe('SellerPerformance 个人业绩页', () => {
    it('只以登录态和日期区间请求当前用户业绩，不发送身份查询参数', async () => {
        mountPage()
        await flushPromises()

        expect(api.mine).toHaveBeenCalledTimes(1)
        const params = api.mine.mock.calls[0][0]
        expect(params).toEqual(expect.objectContaining({
            dateFrom: expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
            dateTo: expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/)
        }))
        expect(params).not.toHaveProperty('sellerId')
        expect(params).not.toHaveProperty('userId')
    })

    it('渲染账号安全信息、累计与区间卡片及按日明细', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        const text = wrapper.text()
        expect(text).toContain('李售票')
        expect(text).toContain('seller09')
        expect(text).toContain('售票员')
        expect(text).toContain('正常')
        expect(text).toContain('累计订单数')
        expect(text).toContain('12')
        expect(text).toContain('区间订单数')
        expect(text).toContain('4')
        expect(text).toContain('3200.00 元')
        expect(text).toContain('2026-12-01')
        expect(text).toContain('1600.00')
    })

    it('零业绩用户仍显示 0 与空态提示', async () => {
        api.mine.mockResolvedValue({
            data: {
                ...performance,
                allTime: { totalOrders: 0, totalTickets: 0, validTickets: 0, totalRevenue: 0 },
                period: { ...performance.period, totalOrders: 0, totalTickets: 0, validTickets: 0, totalRevenue: 0 },
                dailyTrend: []
            }
        })
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        const text = wrapper.text()
        expect(text).toContain('区间订单数')
        expect(text).toContain('0.00 元')
        expect(text).toContain('当前筛选区间暂无个人代售业绩记录')
        expect(text).not.toContain('个人业绩加载失败')
    })

    it('ADMIN 显示本人代售说明并可跳转统计报表，SELLER 不显示', async () => {
        userState.isAdmin = true
        const adminWrapper = mountPage()
        await flushPromises()
        expect(adminWrapper.text()).toContain('当前页面仅统计您本人账号的代售业绩')
        const link = findButton(adminWrapper, '前往统计报表')
        expect(link).toBeTruthy()
        await link.trigger('click')
        expect(push).toHaveBeenCalledWith('/admin/reports')

        adminWrapper.unmount()
        wrappers = wrappers.filter(item => item !== adminWrapper)
        userState.isAdmin = false

        const sellerWrapper = mountPage()
        await flushPromises()
        expect(sellerWrapper.text()).not.toContain('当前页面仅统计您本人账号的代售业绩')
    })

    it('不渲染接口夹带的隐私字段', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        const text = wrapper.text()
        expect(text).not.toContain('13800138000')
        expect(text).not.toContain('110101199001011234')
        expect(text).not.toContain('secret-value')
        expect(text).not.toContain('hash-value')
        expect(text).not.toContain('手机号')
        expect(text).not.toContain('身份证号')
        expect(text).not.toContain('密码')
    })

    it('清空日期选择器后点击查询不抛错并回落默认区间且不带身份参数', async () => {
        const wrapper = mountPage()
        await flushPromises()
        api.mine.mockResolvedValueOnce({
            data: {
                ...performance,
                filtered: false,
                period: { ...performance.period, dateFrom: null, dateTo: null }
            }
        })

        wrapper.findComponent(ElDatePicker).vm.$emit('update:modelValue', null)
        await nextTick()
        const queryButton = findButton(wrapper, '查询')
        expect(queryButton).toBeTruthy()
        await queryButton.trigger('click')
        await flushPromises()
        await nextTick()

        expect(api.mine).toHaveBeenLastCalledWith({})
        const lastParams = api.mine.mock.calls.at(-1)[0]
        expect(lastParams).not.toHaveProperty('sellerId')
        expect(lastParams).not.toHaveProperty('userId')
        expect(wrapper.text()).toContain('默认近 30 天')
    })
})
