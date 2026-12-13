import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import ElementPlus, { ElDatePicker, ElProgress } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
    overview: vi.fn(),
    sales: vi.fn(),
    occupancy: vi.fn(),
    revenue: vi.fn(),
    sellers: vi.fn(),
    exportCsv: vi.fn()
}))
const download = vi.hoisted(() => vi.fn())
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

vi.mock('../../api', () => ({ adminReportApi: api }))
vi.mock('../../utils/reportRules', async importOriginal => {
    const actual = await importOriginal()
    return { ...actual, triggerCsvDownload: download }
})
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

import AdminReports from './AdminReports.vue'

const overview = {
    dateFrom: '2026-11-14',
    dateTo: '2026-12-13',
    paidOrderCount: 3,
    validTickets: 40,
    issuedTickets: 44,
    refundedTickets: 4,
    netRevenue: 12680,
    refundLoss: 320,
    scheduleCount: 2,
    totalSeats: 100,
    scheduleValidTickets: 40,
    averageOccupancyRate: 80,
    lowOccupancyCount: 1
}

const sales = {
    trend: [
        { bucket: '2026-12-01', startDate: '2026-12-01', endDate: '2026-12-01', validTickets: 8, issuedTickets: 9, refundedTickets: 1, netRevenue: 2400 }
    ],
    byRoute: [
        { routeName: '广州—海口', scheduleCount: 2, totalSeats: 100, validTickets: 40, issuedTickets: 44, refundedTickets: 4, orderNetRevenue: 12680 }
    ],
    schedules: {
        total: 40,
        page: 1,
        size: 20,
        items: [
            { scheduleId: 1, routeName: '低班航线', shipName: '低班号', shipType: '客滚船', departTime: '2026-12-01T08:00:00', status: '已完成', totalSeats: 100, validTickets: 49, issuedTickets: 55, refundedTickets: 6, orderNetRevenue: 6000, occupancyRate: 49, lowOccupancy: true },
            { scheduleId: 2, routeName: '正常班航线', shipName: '正常号', shipType: '客滚船', departTime: '2026-12-02T12:00:00', status: '已完成', totalSeats: 100, validTickets: 50, issuedTickets: 50, refundedTickets: 0, orderNetRevenue: 6680, occupancyRate: 50, lowOccupancy: false }
        ]
    }
}

const occupancy = {
    scheduleCount: 2,
    totalSeats: 100,
    validTickets: 40,
    averageOccupancyRate: 40,
    lowOccupancyCount: 1,
    schedules: {
        total: 40,
        page: 1,
        size: 20,
        items: [
            { scheduleId: 1, routeName: '低班航线', shipName: '低班号', shipType: '客滚船', departTime: '2026-12-01T08:00:00', status: '已完成', totalSeats: 100, validTickets: 49, occupancyRate: 49, lowOccupancy: true },
            { scheduleId: 2, routeName: '正常班航线', shipName: '正常号', shipType: '客滚船', departTime: '2026-12-02T12:00:00', status: '已完成', totalSeats: 100, validTickets: 50, occupancyRate: 50, lowOccupancy: false }
        ]
    },
    byRoute: [
        { routeName: '广州—海口', scheduleCount: 2, totalSeats: 100, validTickets: 40, averageOccupancyRate: 40, lowOccupancyCount: 1 }
    ],
    byTimeSlot: [
        { slot: 'MORNING', label: '早班', timeRange: '00:00-11:59', scheduleCount: 1, totalSeats: 100, validTickets: 49, averageOccupancyRate: 49, lowOccupancyCount: 1 },
        { slot: 'AFTERNOON', label: '午班', timeRange: '12:00-17:59', scheduleCount: 1, totalSeats: 100, validTickets: 50, averageOccupancyRate: 50, lowOccupancyCount: 0 },
        { slot: 'EVENING', label: '晚班', timeRange: '18:00-23:59', scheduleCount: 0, totalSeats: 0, validTickets: 0, averageOccupancyRate: 0, lowOccupancyCount: 0 }
    ]
}

const revenue = {
    paidOrderCount: 3,
    issuedTickets: 44,
    refundedTickets: 4,
    netRevenue: 12680,
    refundLoss: 320,
    refundRate: 125.5,
    trend: [
        { bucket: '2026-12-01', startDate: '2026-12-01', endDate: '2026-12-01', netRevenue: 2400, refundLoss: 120, refundedTickets: 2 }
    ],
    byRoute: [
        { routeName: '广州—海口', orderCount: 3, netRevenue: 12680, shareRate: 100 }
    ],
    byShipType: [
        { shipType: '客滚船', orderCount: 3, netRevenue: 12680, shareRate: 100 }
    ],
    refundReasons: [
        { reason: '行程变更', refundedTickets: 3, refundLoss: 220 }
    ]
}

const sellers = {
    filtered: true,
    items: [{
        sellerId: 8,
        username: 'seller08',
        sellerName: '王售票',
        role: 'SELLER',
        status: 'DISABLED',
        totalOrders: 3,
        totalTickets: 9,
        validTickets: 8,
        totalRevenue: 2400,
        phone: '13800138000',
        idCard: '110101199001011234',
        password: 'secret-value',
        passwordHash: 'hash-value'
    }]
}

let wrappers = []

function mountPage() {
    const wrapper = mount(AdminReports, {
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

beforeEach(() => {
    vi.clearAllMocks()
    api.overview.mockResolvedValue({ data: overview })
    api.sales.mockResolvedValue({ data: sales })
    api.occupancy.mockResolvedValue({ data: occupancy })
    api.revenue.mockResolvedValue({ data: revenue })
    api.sellers.mockResolvedValue({ data: sellers })
    api.exportCsv.mockResolvedValue(new Blob(['a,b'], { type: 'text/csv' }))
})

afterEach(() => {
    for (const wrapper of wrappers) wrapper.unmount()
    wrappers = []
    document.body.innerHTML = ''
})

describe('AdminReports 管理端统计报表', () => {
    it('首屏并发加载 5 个接口并渲染 7 项概览指标', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        expect(api.overview).toHaveBeenCalledTimes(1)
        expect(api.sales).toHaveBeenCalledTimes(1)
        expect(api.occupancy).toHaveBeenCalledTimes(1)
        expect(api.revenue).toHaveBeenCalledTimes(1)
        expect(api.sellers).toHaveBeenCalledTimes(1)
        expect(api.sales.mock.calls[0][0]).toEqual(expect.objectContaining({
            granularity: 'day',
            page: 1,
            size: 20
        }))
        expect(api.occupancy.mock.calls[0][0]).toEqual(expect.objectContaining({
            sort: 'asc',
            onlyLowOccupancy: false,
            page: 1,
            size: 20
        }))

        const text = wrapper.text()
        expect(text).toContain('有效票数')
        expect(text).toContain('退票数')
        expect(text).toContain('净收入')
        expect(text).toContain('退票损失')
        expect(text).toContain('活跃班次数')
        expect(text).toContain('平均上座率')
        expect(text).toContain('低上座率预警班次')
        expect(text).toContain('12680.00 元')
        expect(text).toContain('80.00%')
        expect(wrapper.find('.kpi-warning').exists()).toBe(true)
    })

    it('低于 50% 的班次标红预警，50% 班次不误标', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        const rows = wrapper.findAll('tbody tr')
        const lowRow = rows.find(row => row.text().includes('低班航线'))
        const normalRow = rows.find(row => row.text().includes('正常班航线'))
        expect(lowRow).toBeTruthy()
        expect(lowRow.classes()).toContain('low-occupancy-row')
        expect(normalRow).toBeTruthy()
        expect(normalRow.classes()).not.toContain('low-occupancy-row')
        expect(wrapper.text()).toContain('低上座率预警')
        expect(wrapper.text()).toContain('49.00%')
        expect(wrapper.text()).toContain('50.00%')
    })

    it('切换粒度、分页、排序与低上座率筛选时按指定接口和页码刷新', async () => {
        const wrapper = mountPage()
        await flushPromises()

        const granularity = wrapper.findComponent('.granularity-switch')
        granularity.vm.$emit('update:modelValue', 'week')
        granularity.vm.$emit('change', 'week')
        await flushPromises()
        expect(api.sales).toHaveBeenCalledTimes(2)
        expect(api.sales.mock.calls.at(-1)[0].granularity).toBe('week')
        expect(api.revenue.mock.calls.at(-1)[0].granularity).toBe('week')

        const salesPagination = wrapper.findComponent('.sales-pagination')
        salesPagination.vm.$emit('current-change', 2)
        await flushPromises()
        expect(api.sales.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({ page: 2, size: 20 }))
        const salesCalls = api.sales.mock.calls.length

        const occupancyPagination = wrapper.findComponent('.occupancy-pagination')
        occupancyPagination.vm.$emit('current-change', 2)
        await flushPromises()
        expect(api.occupancy.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({ page: 2 }))

        const sort = wrapper.findComponent('.occupancy-sort')
        sort.vm.$emit('update:modelValue', 'desc')
        sort.vm.$emit('change', 'desc')
        await flushPromises()
        expect(api.occupancy.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({ page: 1, sort: 'desc' }))

        const lowOnly = wrapper.findComponent('.low-only-switch')
        lowOnly.vm.$emit('update:modelValue', true)
        lowOnly.vm.$emit('change', true)
        await flushPromises()
        expect(api.occupancy.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({
            page: 1,
            onlyLowOccupancy: true
        }))
        expect(api.sales).toHaveBeenCalledTimes(salesCalls)
    })

    it('切换收入维度与售票员全量口径不会混用日期参数', async () => {
        const wrapper = mountPage()
        await flushPromises()

        const dimension = wrapper.findComponent('.revenue-dimension')
        dimension.vm.$emit('update:modelValue', 'shipType')
        await nextTick()
        expect(wrapper.text()).toContain('客滚船')

        const sellerRange = wrapper.findComponent('.seller-range')
        sellerRange.vm.$emit('update:modelValue', 'all')
        sellerRange.vm.$emit('change', 'all')
        await flushPromises()
        expect(api.sellers).toHaveBeenLastCalledWith({})
    })

    it('导出时传递当前区间与粒度，全量售票员导出不携带日期', async () => {
        const wrapper = mountPage()
        await flushPromises()

        await clickText(wrapper, '导出售票')
        expect(api.exportCsv).toHaveBeenLastCalledWith({
            type: 'sales',
            dateFrom: expect.any(String),
            dateTo: expect.any(String),
            granularity: 'day'
        })
        expect(download).toHaveBeenLastCalledWith(expect.any(Blob), expect.stringMatching(/^ferry-report-sales-\d{4}-\d{2}-\d{2}_\d{4}-\d{2}-\d{2}\.csv$/))

        const sellerRange = wrapper.findComponent('.seller-range')
        sellerRange.vm.$emit('update:modelValue', 'all')
        sellerRange.vm.$emit('change', 'all')
        await flushPromises()
        await clickText(wrapper, '导出售票员')
        expect(api.exportCsv).toHaveBeenLastCalledWith({ type: 'sellers', granularity: 'day' })
        expect(download).toHaveBeenLastCalledWith(expect.any(Blob), 'ferry-report-sellers-all.csv')
    })

    it('不渲染售票员隐私字段，历史禁用账号带有停用标记', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        const text = wrapper.text()
        expect(text).toContain('王售票（已停用）')
        expect(text).toContain('seller08')
        expect(text).not.toContain('13800138000')
        expect(text).not.toContain('110101199001011234')
        expect(text).not.toContain('secret-value')
        expect(text).not.toContain('hash-value')
        expect(text).not.toContain('手机号')
        expect(text).not.toContain('身份证号')
        expect(text).not.toContain('密码')
    })

    it('空数据不抛错并展示各区块空态', async () => {
        api.overview.mockResolvedValue({ data: { validTickets: 0, issuedTickets: 0, refundedTickets: 0, netRevenue: 0, refundLoss: 0, scheduleCount: 0, totalSeats: 0, averageOccupancyRate: 0, lowOccupancyCount: 0 } })
        api.sales.mockResolvedValue({ data: { trend: [], byRoute: [], schedules: { total: 0, page: 1, size: 20, items: [] } } })
        api.occupancy.mockResolvedValue({ data: { schedules: { total: 0, page: 1, size: 20, items: [] }, byRoute: [], byTimeSlot: [] } })
        api.revenue.mockResolvedValue({ data: { trend: [], byRoute: [], byShipType: [], refundReasons: [] } })
        api.sellers.mockResolvedValue({ data: { items: [] } })

        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        expect(wrapper.text()).toContain('暂无统计数据')
        expect(wrapper.text()).toContain('暂无售票趋势')
        expect(wrapper.text()).toContain('暂无班次明细')
        expect(wrapper.find('.el-alert--error').exists()).toBe(false)
    })

    it('清空日期选择器后点击查询不抛错并回落默认区间与全量售票员标注', async () => {
        const wrapper = mountPage()
        await flushPromises()
        api.overview.mockResolvedValueOnce({ data: { ...overview, dateFrom: null, dateTo: null } })
        api.sales.mockResolvedValueOnce({ data: { ...sales, dateFrom: null, dateTo: null } })
        api.sellers.mockResolvedValueOnce({ data: { ...sellers, filtered: false, dateFrom: null, dateTo: null } })

        wrapper.findComponent(ElDatePicker).vm.$emit('update:modelValue', null)
        await nextTick()
        await clickText(wrapper, '查询')
        await nextTick()

        expect(api.overview).toHaveBeenLastCalledWith({})
        expect(api.sellers).toHaveBeenLastCalledWith({})
        expect(wrapper.text()).toContain('默认近 30 天')
        expect(wrapper.find('.seller-scope-label').text()).toBe('累计全量')
        expect(wrapper.findComponent('.seller-range').props('modelValue')).toBe('all')
        expect(wrapper.find('.seller-range input[value="range"]').attributes('disabled')).toBeDefined()
    })

    it('班次翻页请求未返回时触发全量查询，不会让局部加载遮罩卡死', async () => {
        let resolveStaleSales
        const wrapper = mountPage()
        await flushPromises()

        api.sales.mockImplementationOnce(() => new Promise(resolve => {
            resolveStaleSales = resolve
        }))
        wrapper.findComponent('.sales-pagination').vm.$emit('current-change', 2)
        await nextTick()
        expect(wrapper.find('.schedule-table .el-loading-mask').exists()).toBe(true)

        await clickText(wrapper, '查询')
        await nextTick()
        resolveStaleSales({ data: sales })
        await flushPromises()
        await nextTick()

        const mask = wrapper.find('.schedule-table .el-loading-mask')
        expect(!mask.exists() || !mask.isVisible()).toBe(true)
    })

    it('切换粒度仅按已生效区间刷新售票与收入，不被未提交的非法日期阻塞', async () => {
        const wrapper = mountPage()
        await flushPromises()
        wrapper.findComponent('.occupancy-pagination').vm.$emit('current-change', 2)
        await flushPromises()

        const overviewCalls = api.overview.mock.calls.length
        const occupancyCalls = api.occupancy.mock.calls.length
        const sellersCalls = api.sellers.mock.calls.length

        wrapper.findComponent(ElDatePicker).vm.$emit('update:modelValue', ['2024-01-01', '2025-01-01'])
        await nextTick()

        const granularity = wrapper.findComponent('.granularity-switch')
        granularity.vm.$emit('update:modelValue', 'month')
        granularity.vm.$emit('change', 'month')
        await flushPromises()

        expect(api.sales.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({
            granularity: 'month',
            page: 1
        }))
        expect(api.revenue.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({
            granularity: 'month'
        }))
        expect(api.sales.mock.calls.at(-1)[0].dateFrom).not.toBe('2024-01-01')
        expect(api.overview).toHaveBeenCalledTimes(overviewCalls)
        expect(api.occupancy).toHaveBeenCalledTimes(occupancyCalls)
        expect(api.sellers).toHaveBeenCalledTimes(sellersCalls)
        expect(wrapper.findComponent('.occupancy-pagination').props('currentPage')).toBe(2)
    })

    it('进度条关闭重复文案，售票班次展示完整字段、空退票原因显示未填写原因且同页分页去重', async () => {
        api.revenue.mockResolvedValueOnce({
            data: {
                ...revenue,
                refundReasons: [{ reason: '', refundedTickets: 1, refundLoss: 100 }]
            }
        })
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        const progresses = wrapper.findAllComponents(ElProgress)
        expect(progresses.length).toBeGreaterThan(0)
        for (const progress of progresses) {
            expect(progress.props('showText')).toBe(false)
        }

        const salesTableText = wrapper.find('.schedule-table').text()
        expect(salesTableText).toContain('历史开票')
        expect(salesTableText).toContain('退票数')
        expect(salesTableText).toContain('订单净收入')
        expect(salesTableText).toContain('6000.00 元')
        expect(wrapper.text()).toContain('未填写原因')

        const salesCalls = api.sales.mock.calls.length
        wrapper.findComponent('.sales-pagination').vm.$emit('current-change', 1)
        await flushPromises()
        expect(api.sales).toHaveBeenCalledTimes(salesCalls)
    })

    it('导出请求未返回前卸载组件，不再触发下载', async () => {
        let resolveBlob
        api.exportCsv.mockImplementationOnce(() => new Promise(resolve => {
            resolveBlob = resolve
        }))
        const wrapper = mountPage()
        await flushPromises()

        const button = findButton(wrapper, '导出售票')
        expect(button).toBeTruthy()
        await button.trigger('click')
        wrapper.unmount()
        wrappers = wrappers.filter(item => item !== wrapper)
        resolveBlob(new Blob(['a,b'], { type: 'text/csv' }))
        await flushPromises()

        expect(download).not.toHaveBeenCalled()
    })

    it('清空日期后导出非售票员报表优先使用服务端返回区间命名', async () => {
        const wrapper = mountPage()
        await flushPromises()
        api.overview.mockResolvedValueOnce({ data: { ...overview, dateFrom: '2026-10-01', dateTo: '2026-10-30' } })
        api.sales.mockResolvedValueOnce({ data: { ...sales, dateFrom: '2026-10-02', dateTo: '2026-10-31' } })
        api.occupancy.mockResolvedValueOnce({ data: { ...occupancy, dateFrom: null, dateTo: null } })
        api.sellers.mockResolvedValueOnce({ data: { ...sellers, filtered: false, dateFrom: null, dateTo: null } })

        wrapper.findComponent(ElDatePicker).vm.$emit('update:modelValue', null)
        await nextTick()
        await clickText(wrapper, '查询')
        await nextTick()

        await clickText(wrapper, '导出售票')
        expect(api.exportCsv).toHaveBeenLastCalledWith({ type: 'sales', granularity: 'day' })
        expect(download).toHaveBeenLastCalledWith(expect.any(Blob), 'ferry-report-sales-2026-10-02_2026-10-31.csv')

        await clickText(wrapper, '导出上座率')
        expect(api.exportCsv).toHaveBeenLastCalledWith({ type: 'occupancy', granularity: 'day' })
        expect(download).toHaveBeenLastCalledWith(expect.any(Blob), 'ferry-report-occupancy-2026-10-01_2026-10-30.csv')
    })

    it('展示双时间口径 KPI 副文案与上座率导出范围提示', async () => {
        const wrapper = mountPage()
        await flushPromises()
        await nextTick()

        expect(wrapper.text()).toContain('按支付时间 · 历史开票')
        expect(wrapper.text()).toContain('按发船时间 · 班次有效票数')
        expect(wrapper.find('.occupancy-export-note').text()).toContain('不受下方排序与低上座率开关限制')
        expect(findButton(wrapper, '导出上座率').attributes('title')).toContain('不受排序与低上座率开关限制')
    })
})
