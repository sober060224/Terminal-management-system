import { ROLE_NAMES } from '../store/user'
import { formatTicketDateTime } from './ticketDisplay'

export const MAX_REPORT_DAYS = 366

const LOCAL_DATE_PATTERN = /^(\d{4})-(\d{2})-(\d{2})$/

function pad2(value) {
    return String(value).padStart(2, '0')
}

function isEmptyValue(value) {
    return value === null || value === undefined || value === ''
}

function parseDateParts(text) {
    if (typeof text !== 'string') return null
    const normalized = text.trim()
    const match = normalized.match(LOCAL_DATE_PATTERN)
    if (!match) return null
    const year = Number(match[1])
    const month = Number(match[2])
    const day = Number(match[3])
    const date = new Date(year, month - 1, day)
    if (date.getFullYear() !== year
        || date.getMonth() !== month - 1
        || date.getDate() !== day) {
        return null
    }
    return { year, month, day }
}

function utcDayMilliseconds(parts) {
    return Date.UTC(parts.year, parts.month - 1, parts.day)
}

export function formatLocalDate(date) {
    if (!(date instanceof Date) || !Number.isFinite(date.getTime())) return ''
    return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`
}

export function buildPresetRange(preset, today = new Date()) {
    const base = today instanceof Date && Number.isFinite(today.getTime()) ? today : new Date()
    const end = new Date(base.getFullYear(), base.getMonth(), base.getDate())
    const start = new Date(end)
    if (preset === '7d') {
        start.setDate(start.getDate() - 6)
    } else if (preset === '30d') {
        start.setDate(start.getDate() - 29)
    } else if (preset === 'month') {
        start.setDate(1)
    } else {
        return []
    }
    return [formatLocalDate(start), formatLocalDate(end)]
}

/**
 * 校验日期区间输入。
 * 返回 `null` 表示“未选择（省略日期以回落后端默认近 30 天）”或“已选择合法区间”，
 * 不代表 `range` 可直接解构；调用方构造查询参数时应配合 `buildDateParams(range)` 读取。
 *
 * @param {unknown} range 日期选择器绑定值
 * @returns {string | null} 校验错误提示；无错误时返回 `null`
 */
export function validateDateRange(range) {
    if (!range || range.length === 0) return null
    const values = Array.from(range)
    const first = typeof values[0] === 'string' ? values[0].trim() : values[0]
    const second = typeof values[1] === 'string' ? values[1].trim() : values[1]
    const firstEmpty = isEmptyValue(first)
    const secondEmpty = isEmptyValue(second)

    if (firstEmpty && secondEmpty) return null
    if (values.length !== 2 || firstEmpty || secondEmpty) {
        return '开始日期与结束日期必须同时选择'
    }

    const startParts = parseDateParts(first)
    const endParts = parseDateParts(second)
    if (!startParts || !endParts) return '日期格式无效，请重新选择'

    const startMs = utcDayMilliseconds(startParts)
    const endMs = utcDayMilliseconds(endParts)
    if (startMs > endMs) return '开始日期不能晚于结束日期'

    const days = Math.floor((endMs - startMs) / 86400000) + 1
    if (days > MAX_REPORT_DAYS) return '查询区间含首尾最多 366 天'
    return null
}

export function buildDateParams(range) {
    if (!Array.isArray(range) || range.length !== 2) return {}
    const dateFrom = typeof range[0] === 'string' ? range[0].trim() : ''
    const dateTo = typeof range[1] === 'string' ? range[1].trim() : ''
    return dateFrom && dateTo ? { dateFrom, dateTo } : {}
}

export function buildExportFilename(type, range, today = new Date()) {
    const params = buildDateParams(range)
    if (params.dateFrom && params.dateTo) {
        return `ferry-report-${type}-${params.dateFrom}_${params.dateTo}.csv`
    }
    if (type === 'sellers') return 'ferry-report-sellers-all.csv'
    const fallback = buildPresetRange('30d', today)
    return `ferry-report-${type}-${fallback[0]}_${fallback[1]}.csv`
}

export function formatMoney(value) {
    const number = Number(value)
    if (isEmptyValue(value) || !Number.isFinite(number)) return '0.00 元'
    const normalized = Math.abs(number) < 0.005 ? 0 : number
    return normalized < 0 ? `-${Math.abs(normalized).toFixed(2)} 元` : `${normalized.toFixed(2)} 元`
}

export function formatPercent(value) {
    const number = Number(value)
    if (isEmptyValue(value) || !Number.isFinite(number)) return '0.00%'
    return `${number.toFixed(2)}%`
}

export function clampProgressPercent(value) {
    const number = Number(value)
    if (!Number.isFinite(number)) return 0
    return Math.min(100, Math.max(0, number))
}

export function formatCount(value) {
    const number = Number(value)
    if (isEmptyValue(value) || !Number.isFinite(number)) return '0'
    return String(Math.trunc(number))
}

export function isLowOccupancyRow(row) {
    if (typeof row?.lowOccupancy === 'boolean') return row.lowOccupancy
    const seats = Number(row?.totalSeats ?? row?.seats)
    const valid = Number(row?.validTickets ?? row?.valid)
    return Number.isFinite(seats) && Number.isFinite(valid) && seats > 0 && valid * 2 < seats
}

export function formatSellerLabel(row) {
    const base = row?.sellerName?.trim() || (row?.sellerId != null ? `用户#${row.sellerId}` : '未知售票员')
    return row?.status === 'DISABLED' ? `${base}（已停用）` : base
}

export function formatRoleLabel(role) {
    const text = typeof role === 'string' ? role.trim() : ''
    if (!text) return '历史账号'
    return ROLE_NAMES[text] || text
}

export function formatAccountStatus(status) {
    if (status === 'ACTIVE') return '正常'
    if (status === 'DISABLED') return '已停用'
    return '未知'
}

export function hasNonEmptyChartData(list, predicate) {
    return Array.isArray(list)
        && list.length > 0
        && (typeof predicate === 'function' ? list.some(predicate) : true)
}

export function buildSalesTrendOption(trend) {
    const rows = Array.isArray(trend) ? trend : []
    return {
        tooltip: { trigger: 'axis' },
        legend: { data: ['有效票数', '历史开票数', '退票数'] },
        grid: { left: 52, right: 22, top: 46, bottom: 28 },
        xAxis: { type: 'category', data: rows.map(item => item.bucket) },
        yAxis: { type: 'value', name: '票数' },
        series: [
            { name: '有效票数', type: 'line', smooth: true, data: rows.map(item => Number(item.validTickets) || 0) },
            { name: '历史开票数', type: 'line', smooth: true, data: rows.map(item => Number(item.issuedTickets) || 0) },
            { name: '退票数', type: 'line', smooth: true, data: rows.map(item => Number(item.refundedTickets) || 0) }
        ]
    }
}

export function buildRouteSalesOption(byRoute) {
    const rows = Array.isArray(byRoute) ? byRoute : []
    const rotate = rows.length > 4 ? 25 : 0
    return {
        tooltip: { trigger: 'axis' },
        legend: { data: ['有效票数', '金额（元）'] },
        grid: { left: 56, right: 64, top: 46, bottom: rotate ? 72 : 48 },
        xAxis: {
            type: 'category',
            data: rows.map(item => item.routeName),
            axisLabel: {
                interval: 0,
                rotate,
                width: 110,
                overflow: 'truncate'
            }
        },
        yAxis: [
            { type: 'value', name: '票数' },
            { type: 'value', name: '金额（元）' }
        ],
        series: [
            { name: '有效票数', type: 'bar', data: rows.map(item => Number(item.validTickets) || 0) },
            { name: '金额（元）', type: 'bar', yAxisIndex: 1, data: rows.map(item => Number(item.orderNetRevenue) || 0) }
        ]
    }
}

export function buildTimeSlotOccupancyOption(byTimeSlot) {
    const rows = Array.isArray(byTimeSlot) ? byTimeSlot : []
    const peak = rows.reduce((acc, item) => Math.max(acc, Number(item.averageOccupancyRate) || 0), 0)
    const yMax = peak > 100 ? Math.ceil(peak / 10) * 10 : 100
    return {
        tooltip: { trigger: 'axis' },
        grid: { left: 52, right: 22, top: 32, bottom: 58 },
        xAxis: {
            type: 'category',
            data: rows.map(item => `${item.label}\n${item.timeRange}`)
        },
        yAxis: {
            type: 'value',
            name: '上座率',
            min: 0,
            max: yMax,
            axisLabel: { formatter: '{value}%' }
        },
        series: [{
            name: '平均上座率',
            type: 'bar',
            data: rows.map(item => ({
                value: Number(item.averageOccupancyRate) || 0,
                itemStyle: {
                    color: item.scheduleCount > 0 && isLowOccupancyRow(item) ? '#f56c6c' : '#409eff'
                }
            }))
        }]
    }
}

export function buildRevenueTrendOption(trend) {
    const rows = Array.isArray(trend) ? trend : []
    return {
        tooltip: { trigger: 'axis' },
        legend: { data: ['净收入', '退票损失'] },
        grid: { left: 62, right: 24, top: 46, bottom: 28 },
        xAxis: { type: 'category', data: rows.map(item => item.bucket) },
        yAxis: { type: 'value', name: '金额（元）' },
        series: [
            { name: '净收入', type: 'line', smooth: true, data: rows.map(item => Number(item.netRevenue) || 0) },
            { name: '退票损失', type: 'line', smooth: true, data: rows.map(item => Number(item.refundLoss) || 0) }
        ]
    }
}

export function buildRevenueShareOption(rows, dimension) {
    const list = Array.isArray(rows) ? rows : []
    return {
        tooltip: { trigger: 'item' },
        legend: { bottom: 0 },
        series: [{
            name: dimension === 'shipType' ? '按船型' : '按航线',
            type: 'pie',
            radius: ['42%', '68%'],
            center: ['50%', '46%'],
            data: list.map(item => ({
                name: dimension === 'shipType' ? item.shipType : item.routeName,
                value: Number(item.netRevenue) || 0
            }))
        }]
    }
}

export function buildSellerDailyTrendOption(dailyTrend) {
    const rows = Array.isArray(dailyTrend) ? dailyTrend : []
    return {
        tooltip: { trigger: 'axis' },
        legend: { data: ['有效票数', '历史开票数', '实收净额（元）'] },
        grid: { left: 54, right: 74, top: 46, bottom: 28 },
        xAxis: { type: 'category', data: rows.map(item => item.date) },
        yAxis: [
            { type: 'value', name: '票数' },
            { type: 'value', name: '实收净额（元）' }
        ],
        series: [
            { name: '有效票数', type: 'bar', data: rows.map(item => Number(item.validTickets) || 0) },
            { name: '历史开票数', type: 'line', smooth: true, data: rows.map(item => Number(item.issuedTickets) || 0) },
            { name: '实收净额（元）', type: 'line', yAxisIndex: 1, smooth: true, data: rows.map(item => Number(item.netRevenue) || 0) }
        ]
    }
}

export function triggerCsvDownload(blob, filename) {
    if (typeof window === 'undefined' || !blob) return
    const url = window.URL.createObjectURL(blob)
    const anchor = window.document.createElement('a')
    anchor.href = url
    anchor.download = filename
    window.document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    window.URL.revokeObjectURL(url)
}

export { formatTicketDateTime }
