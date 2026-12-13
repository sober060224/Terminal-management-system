import { afterEach, describe, expect, it, vi } from 'vitest'
import {
    MAX_REPORT_DAYS,
    buildDateParams,
    buildExportFilename,
    buildPresetRange,
    buildRevenueShareOption,
    buildRevenueTrendOption,
    buildRouteSalesOption,
    buildSalesTrendOption,
    buildSellerDailyTrendOption,
    buildTimeSlotOccupancyOption,
    clampProgressPercent,
    formatAccountStatus,
    formatCount,
    formatLocalDate,
    formatMoney,
    formatPercent,
    formatRoleLabel,
    formatSellerLabel,
    hasNonEmptyChartData,
    isLowOccupancyRow,
    triggerCsvDownload,
    validateDateRange
} from './reportRules'

const TODAY = new Date(2026, 11, 13, 18, 30)

describe('reportRules 日期与参数', () => {
    it('按本地日历格式化，不受时区 ISO 偏移影响', () => {
        expect(formatLocalDate(TODAY)).toBe('2026-12-13')
        expect(formatLocalDate(new Date(2026, 0, 2))).toBe('2026-01-02')
        expect(formatLocalDate(new Date('invalid'))).toBe('')
        expect(formatLocalDate(null)).toBe('')
    })

    it('生成 7 天、30 天和本月快捷区间', () => {
        expect(buildPresetRange('7d', TODAY)).toEqual(['2026-12-07', '2026-12-13'])
        expect(buildPresetRange('30d', TODAY)).toEqual(['2026-11-14', '2026-12-13'])
        expect(buildPresetRange('month', TODAY)).toEqual(['2026-12-01', '2026-12-13'])
        expect(buildPresetRange('unknown', TODAY)).toEqual([])
    })

    it('校验空值、半边、非法日历日、倒置区间和 366/367 天边界', () => {
        expect(validateDateRange(null)).toBeNull()
        expect(validateDateRange([])).toBeNull()
        expect(validateDateRange(['2026-01-01'])).toBe('开始日期与结束日期必须同时选择')
        expect(validateDateRange(['2026-01-01', ''])).toBe('开始日期与结束日期必须同时选择')
        expect(validateDateRange(['', '2026-01-01'])).toBe('开始日期与结束日期必须同时选择')
        expect(validateDateRange(['2026-02-30', '2026-03-01'])).toBe('日期格式无效，请重新选择')
        expect(validateDateRange(['2026/01/01', '2026-01-02'])).toBe('日期格式无效，请重新选择')
        expect(validateDateRange(['2026-02-02', '2026-02-01'])).toBe('开始日期不能晚于结束日期')
        expect(validateDateRange(['2024-01-01', '2024-12-31'])).toBeNull()
        expect(validateDateRange(['2024-01-01', '2025-01-01'])).toBe('查询区间含首尾最多 366 天')
        expect(MAX_REPORT_DAYS).toBe(366)
    })

    it('构造日期参数与导出文件名', () => {
        expect(buildDateParams(['2026-01-01', '2026-01-31'])).toEqual({
            dateFrom: '2026-01-01',
            dateTo: '2026-01-31'
        })
        expect(buildDateParams(null)).toEqual({})
        expect(buildDateParams([null, null])).toEqual({})
        expect(buildDateParams([])).toEqual({})
        expect(buildDateParams(['2026-01-01'])).toEqual({})
        expect(buildExportFilename('sales', ['2026-01-01', '2026-01-31']))
            .toBe('ferry-report-sales-2026-01-01_2026-01-31.csv')
        expect(buildExportFilename('sellers', [])).toBe('ferry-report-sellers-all.csv')
        expect(buildExportFilename('revenue', [], TODAY))
            .toBe('ferry-report-revenue-2026-11-14_2026-12-13.csv')
    })
})

describe('reportRules 格式化与业务判定', () => {
    it('格式化金额、百分比和整数计数', () => {
        expect(formatMoney(12680)).toBe('12680.00 元')
        expect(formatMoney(-50)).toBe('-50.00 元')
        expect(formatMoney(-0.001)).toBe('0.00 元')
        expect(formatMoney(0)).toBe('0.00 元')
        expect(formatMoney('')).toBe('0.00 元')
        expect(formatMoney('abc')).toBe('0.00 元')
        expect(formatPercent(125.678)).toBe('125.68%')
        expect(formatPercent(null)).toBe('0.00%')
        expect(formatPercent(Number.POSITIVE_INFINITY)).toBe('0.00%')
        expect(formatCount(12.9)).toBe('12')
        expect(formatCount(-3.9)).toBe('-3')
        expect(formatCount(undefined)).toBe('0')
    })

    it('钳制进度百分比', () => {
        expect(clampProgressPercent(-10)).toBe(0)
        expect(clampProgressPercent(45.5)).toBe(45.5)
        expect(clampProgressPercent(150)).toBe(100)
        expect(clampProgressPercent('bad')).toBe(0)
    })

    it('低上座率优先使用服务端布尔值并保留精确整数边界', () => {
        expect(isLowOccupancyRow({ lowOccupancy: false, totalSeats: 1, validTickets: 100 })).toBe(false)
        expect(isLowOccupancyRow({ lowOccupancy: true, totalSeats: 100, validTickets: 99 })).toBe(true)
        expect(isLowOccupancyRow({ totalSeats: 100, validTickets: 49 })).toBe(true)
        expect(isLowOccupancyRow({ totalSeats: 100, validTickets: 50 })).toBe(false)
        expect(isLowOccupancyRow({ totalSeats: 0, validTickets: 0 })).toBe(false)
        expect(isLowOccupancyRow({ totalSeats: 20000, validTickets: 9999 })).toBe(true)
    })

    it('格式化人员、角色与账号状态', () => {
        expect(formatSellerLabel({ sellerName: '王售票', sellerId: 8, status: 'ACTIVE' })).toBe('王售票')
        expect(formatSellerLabel({ sellerName: '  ', sellerId: 8, status: 'DISABLED' })).toBe('用户#8（已停用）')
        expect(formatSellerLabel({})).toBe('未知售票员')
        expect(formatRoleLabel('ADMIN')).toBe('系统管理员')
        expect(formatRoleLabel('CUSTOM')).toBe('CUSTOM')
        expect(formatRoleLabel(null)).toBe('历史账号')
        expect(formatAccountStatus('ACTIVE')).toBe('正常')
        expect(formatAccountStatus('DISABLED')).toBe('已停用')
        expect(formatAccountStatus('OTHER')).toBe('未知')
    })

    it('空态判定支持数组与谓词', () => {
        expect(hasNonEmptyChartData([])).toBe(false)
        expect(hasNonEmptyChartData(null)).toBe(false)
        expect(hasNonEmptyChartData([{ value: 0 }])).toBe(true)
        expect(hasNonEmptyChartData([{ value: 0 }, { value: 2 }], item => item.value > 0)).toBe(true)
        expect(hasNonEmptyChartData([{ value: 0 }], item => item.value > 0)).toBe(false)
    })
})

describe('reportRules 图表配置', () => {
    it('构建售票趋势折线图', () => {
        const option = buildSalesTrendOption([
            { bucket: '2026-12-01', validTickets: 8, issuedTickets: 10, refundedTickets: 2 }
        ])
        expect(option.tooltip).toEqual({ trigger: 'axis' })
        expect(option.xAxis.data).toEqual(['2026-12-01'])
        expect(option.series.map(item => item.name)).toEqual(['有效票数', '历史开票数', '退票数'])
        expect(option.series.map(item => item.data[0])).toEqual([8, 10, 2])
    })

    it('构建航线售票双轴柱状图', () => {
        const option = buildRouteSalesOption([
            { routeName: '广州—海口', validTickets: 12, orderNetRevenue: 3600 }
        ])
        expect(option.yAxis).toHaveLength(2)
        expect(option.yAxis[1].name).toBe('金额（元）')
        expect(option.series[1].yAxisIndex).toBe(1)
        expect(option.series[1].data).toEqual([3600])
        expect(option.xAxis.axisLabel).toEqual(expect.objectContaining({
            interval: 0,
            rotate: 0,
            overflow: 'truncate'
        }))

        const manyOption = buildRouteSalesOption([1, 2, 3, 4, 5].map(i => ({
            routeName: `超长示例航线名称编号${i}`,
            validTickets: i,
            orderNetRevenue: i * 100
        })))
        expect(manyOption.xAxis.axisLabel.rotate).toBe(25)
        expect(manyOption.grid.bottom).toBe(72)
    })

    it('构建时段上座率图并按低上座率设置红色柱', () => {
        const option = buildTimeSlotOccupancyOption([
            { label: '早班', timeRange: '00:00-11:59', scheduleCount: 1, totalSeats: 100, validTickets: 49, averageOccupancyRate: 49 },
            { label: '午班', timeRange: '12:00-17:59', scheduleCount: 1, totalSeats: 100, validTickets: 50, averageOccupancyRate: 50 },
            { label: '晚班', timeRange: '18:00-23:59', scheduleCount: 0, totalSeats: 0, validTickets: 0, averageOccupancyRate: 0 }
        ])
        expect(option.xAxis.data[0]).toBe('早班\n00:00-11:59')
        expect(option.yAxis.max).toBe(100)
        expect(option.series[0].data[0].itemStyle.color).toBe('#f56c6c')
        expect(option.series[0].data[1].itemStyle.color).toBe('#409eff')
        expect(option.series[0].data[2].itemStyle.color).toBe('#409eff')

        const overflowOption = buildTimeSlotOccupancyOption([
            { label: '早班', timeRange: '00:00-11:59', scheduleCount: 1, totalSeats: 100, validTickets: 124, averageOccupancyRate: 124 }
        ])
        expect(overflowOption.yAxis.max).toBe(130)
    })

    it('构建收入趋势、环形构成和售票员日趋势图', () => {
        const revenueTrend = buildRevenueTrendOption([
            { bucket: '2026-12-01', netRevenue: 200, refundLoss: 20 }
        ])
        expect(revenueTrend.series.map(item => item.name)).toEqual(['净收入', '退票损失'])

        const share = buildRevenueShareOption([
            { routeName: '广州—海口', shipType: '客滚船', netRevenue: 200 }
        ], 'shipType')
        expect(share.series[0].radius).toEqual(['42%', '68%'])
        expect(share.series[0].data[0]).toEqual({ name: '客滚船', value: 200 })

        const sellerTrend = buildSellerDailyTrendOption([
            { date: '2026-12-01', validTickets: 3, issuedTickets: 4, netRevenue: 900 }
        ])
        expect(sellerTrend.yAxis.map(item => item.name)).toEqual(['票数', '实收净额（元）'])
        expect(sellerTrend.series[2].yAxisIndex).toBe(1)
        expect(sellerTrend.series[2].data).toEqual([900])
    })
})

describe('reportRules CSV 下载', () => {
    afterEach(() => {
        vi.unstubAllGlobals()
        vi.restoreAllMocks()
        document.body.innerHTML = ''
    })

    it('创建临时下载链接并在点击后清理资源', () => {
        const createObjectURL = vi.fn(() => 'blob:report')
        const revokeObjectURL = vi.fn()
        vi.stubGlobal('URL', { createObjectURL, revokeObjectURL })
        const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
        const blob = new Blob(['a,b'], { type: 'text/csv' })

        triggerCsvDownload(blob, 'report.csv')

        expect(createObjectURL).toHaveBeenCalledWith(blob)
        expect(click).toHaveBeenCalledTimes(1)
        expect(revokeObjectURL).toHaveBeenCalledWith('blob:report')
        expect(document.querySelector('a[download="report.csv"]')).toBeNull()
    })

    it('空 Blob 不创建链接', () => {
        const createObjectURL = vi.fn()
        vi.stubGlobal('URL', { createObjectURL, revokeObjectURL: vi.fn() })
        triggerCsvDownload(null, 'report.csv')
        expect(createObjectURL).not.toHaveBeenCalled()
    })
})
