<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adminReportApi } from '../../api'
import ReportChart from '../../components/ReportChart.vue'
import {
    buildDateParams,
    buildExportFilename,
    buildPresetRange,
    buildRevenueShareOption,
    buildRevenueTrendOption,
    buildRouteSalesOption,
    buildSalesTrendOption,
    buildTimeSlotOccupancyOption,
    clampProgressPercent,
    formatAccountStatus,
    formatCount,
    formatMoney,
    formatPercent,
    formatRoleLabel,
    formatSellerLabel,
    hasNonEmptyChartData,
    isLowOccupancyRow,
    triggerCsvDownload,
    validateDateRange
} from '../../utils/reportRules'
import { formatDateTime } from '../../utils/format'

const initialRange = buildPresetRange('30d')
const dateRange = ref([...initialRange])
const appliedRange = ref([...initialRange])
const granularity = ref('day')
const salesPage = ref(1)
const salesSize = ref(20)
const occupancyPage = ref(1)
const occupancySize = ref(20)
const occupancySort = ref('asc')
const onlyLowOccupancy = ref(false)
const revenueDimension = ref('route')
const sellerScope = ref('range')
const overview = ref(null)
const sales = ref(null)
const occupancy = ref(null)
const revenue = ref(null)
const sellers = ref(null)
const loading = ref(false)
const salesLoading = ref(false)
const occupancyLoading = ref(false)
const revenueLoading = ref(false)
const sellersLoading = ref(false)
const exportingType = ref('')
const errors = ref({
    overview: '',
    sales: '',
    occupancy: '',
    revenue: '',
    sellers: ''
})
let requestSequence = 0
let salesSequence = 0
let occupancySequence = 0
let revenueSequence = 0
let sellersSequence = 0
let mounted = true

const errorLabels = {
    overview: '数据概览',
    sales: '售票统计',
    occupancy: '上座率统计',
    revenue: '收入统计',
    sellers: '售票员业绩'
}

const salesRangeLabel = computed(() => {
    if (sales.value?.dateFrom && sales.value?.dateTo) {
        return `${sales.value.dateFrom} 至 ${sales.value.dateTo}`
    }
    return appliedRange.value.length === 2
        ? `${appliedRange.value[0]} 至 ${appliedRange.value[1]}`
        : '默认近 30 天'
})

const sellerRangeLabel = computed(() => {
    if (sellers.value) {
        return sellers.value.filtered && sellers.value.dateFrom && sellers.value.dateTo
            ? `${sellers.value.dateFrom} 至 ${sellers.value.dateTo}`
            : '累计全量'
    }
    if (sellerScope.value === 'all' || appliedRange.value.length !== 2) return '累计全量'
    return `${appliedRange.value[0]} 至 ${appliedRange.value[1]}`
})

const topErrors = computed(() => Object.entries(errors.value)
    .filter(([, message]) => message)
    .map(([key, message]) => `${errorLabels[key]}：${message}`))

const salesTrendEmpty = computed(() => !hasNonEmptyChartData(
    sales.value?.trend,
    item => Number(item.validTickets) > 0
        || Number(item.issuedTickets) > 0
        || Number(item.refundedTickets) > 0
))

const salesTrendOption = computed(() => buildSalesTrendOption(sales.value?.trend))
const routeSalesOption = computed(() => buildRouteSalesOption(sales.value?.byRoute))
const routeSalesEmpty = computed(() => !hasNonEmptyChartData(sales.value?.byRoute))
const timeSlotOption = computed(() => buildTimeSlotOccupancyOption(occupancy.value?.byTimeSlot))
const timeSlotEmpty = computed(() => !hasNonEmptyChartData(
    occupancy.value?.byTimeSlot,
    item => Number(item.scheduleCount) > 0
))
const revenueTrendOption = computed(() => buildRevenueTrendOption(revenue.value?.trend))
const revenueTrendEmpty = computed(() => !hasNonEmptyChartData(
    revenue.value?.trend,
    item => Number(item.netRevenue) !== 0 || Number(item.refundLoss) !== 0
))
const revenueShareRows = computed(() => revenueDimension.value === 'shipType'
    ? revenue.value?.byShipType
    : revenue.value?.byRoute)
const revenueShareOption = computed(() => buildRevenueShareOption(revenueShareRows.value, revenueDimension.value))
const revenueShareEmpty = computed(() => !hasNonEmptyChartData(
    revenueShareRows.value,
    item => Number(item.netRevenue) !== 0
))

function scheduleStatusTagType(status) {
    const mapping = {
        售票中: 'success',
        待发布: 'info',
        已发船: 'warning',
        已完成: 'primary',
        已取消: 'danger'
    }
    return mapping[status] || 'info'
}

function sellerStatusTagType(status) {
    if (status === 'ACTIVE') return 'success'
    if (status === 'DISABLED') return 'danger'
    return 'info'
}

function rowClass({ row }) {
    return isLowOccupancyRow(row) ? 'low-occupancy-row' : ''
}

function queryCurrentRange() {
    const message = validateDateRange(dateRange.value)
    if (message) {
        ElMessage.warning(message)
        return
    }
    const params = buildDateParams(dateRange.value)
    appliedRange.value = params.dateFrom ? [params.dateFrom, params.dateTo] : []
    if (appliedRange.value.length !== 2) {
        sellerScope.value = 'all'
    }
    salesPage.value = 1
    occupancyPage.value = 1
    loadAllReports()
}

function printPreview() {
    window.print()
}

function applyPreset(preset) {
    dateRange.value = buildPresetRange(preset)
    queryCurrentRange()
}

function resetFilters() {
    dateRange.value = buildPresetRange('30d')
    appliedRange.value = [...dateRange.value]
    granularity.value = 'day'
    salesPage.value = 1
    occupancyPage.value = 1
    occupancySort.value = 'asc'
    onlyLowOccupancy.value = false
    revenueDimension.value = 'route'
    sellerScope.value = 'range'
    loadAllReports()
}

function salesParams() {
    return {
        ...buildDateParams(appliedRange.value),
        granularity: granularity.value,
        page: salesPage.value,
        size: salesSize.value
    }
}

function occupancyParams() {
    return {
        ...buildDateParams(appliedRange.value),
        sort: occupancySort.value,
        onlyLowOccupancy: onlyLowOccupancy.value,
        page: occupancyPage.value,
        size: occupancySize.value
    }
}

function revenueParams() {
    return {
        ...buildDateParams(appliedRange.value),
        granularity: granularity.value
    }
}

function sellersParams() {
    return sellerScope.value === 'all' ? {} : buildDateParams(appliedRange.value)
}

async function loadAllReports() {
    const sequence = ++requestSequence
    const blockSequences = {
        sales: ++salesSequence,
        occupancy: ++occupancySequence,
        revenue: ++revenueSequence,
        sellers: ++sellersSequence
    }
    loading.value = true
    salesLoading.value = false
    occupancyLoading.value = false
    revenueLoading.value = false
    sellersLoading.value = false
    errors.value = { overview: '', sales: '', occupancy: '', revenue: '', sellers: '' }

    const requests = [
        adminReportApi.overview(buildDateParams(appliedRange.value)),
        adminReportApi.sales(salesParams()),
        adminReportApi.occupancy(occupancyParams()),
        adminReportApi.revenue(revenueParams()),
        adminReportApi.sellers(sellersParams())
    ]
    const results = await Promise.allSettled(requests)
    if (!mounted || sequence !== requestSequence) return

    const keys = ['overview', 'sales', 'occupancy', 'revenue', 'sellers']
    results.forEach((result, index) => {
        const key = keys[index]
        const blockIsCurrent = !blockSequences[key]
            || blockSequences[key] === {
                sales: salesSequence,
                occupancy: occupancySequence,
                revenue: revenueSequence,
                sellers: sellersSequence
            }[key]
        if (!blockIsCurrent) return
        if (result.status === 'fulfilled') {
            assignReportData(key, result.value?.data ?? null)
        } else {
            errors.value[key] = result.reason?.message || '加载失败'
        }
    })
    loading.value = false
}

function assignReportData(key, data) {
    if (key === 'overview') overview.value = data
    if (key === 'sales') sales.value = data
    if (key === 'occupancy') occupancy.value = data
    if (key === 'revenue') revenue.value = data
    if (key === 'sellers') sellers.value = data
}

async function refreshSales() {
    const sequence = ++salesSequence
    salesLoading.value = true
    errors.value.sales = ''
    try {
        const response = await adminReportApi.sales(salesParams())
        if (mounted && sequence === salesSequence) sales.value = response?.data ?? null
    } catch (error) {
        if (mounted && sequence === salesSequence) {
            errors.value.sales = error?.message || '加载失败'
        }
    } finally {
        if (mounted && sequence === salesSequence) salesLoading.value = false
    }
}

async function refreshOccupancy() {
    const sequence = ++occupancySequence
    occupancyLoading.value = true
    errors.value.occupancy = ''
    try {
        const response = await adminReportApi.occupancy(occupancyParams())
        if (mounted && sequence === occupancySequence) occupancy.value = response?.data ?? null
    } catch (error) {
        if (mounted && sequence === occupancySequence) {
            errors.value.occupancy = error?.message || '加载失败'
        }
    } finally {
        if (mounted && sequence === occupancySequence) occupancyLoading.value = false
    }
}

async function refreshRevenue() {
    const sequence = ++revenueSequence
    revenueLoading.value = true
    errors.value.revenue = ''
    try {
        const response = await adminReportApi.revenue(revenueParams())
        if (mounted && sequence === revenueSequence) revenue.value = response?.data ?? null
    } catch (error) {
        if (mounted && sequence === revenueSequence) {
            errors.value.revenue = error?.message || '加载失败'
        }
    } finally {
        if (mounted && sequence === revenueSequence) revenueLoading.value = false
    }
}

function onGranularityChange() {
    salesPage.value = 1
    refreshSales()
    refreshRevenue()
}

async function refreshSellers() {
    const sequence = ++sellersSequence
    sellersLoading.value = true
    errors.value.sellers = ''
    try {
        const response = await adminReportApi.sellers(sellersParams())
        if (mounted && sequence === sellersSequence) sellers.value = response?.data ?? null
    } catch (error) {
        if (mounted && sequence === sellersSequence) {
            errors.value.sellers = error?.message || '加载失败'
        }
    } finally {
        if (mounted && sequence === sellersSequence) sellersLoading.value = false
    }
}

function onSalesPageChange(page) {
    if (page === salesPage.value) return
    salesPage.value = page
    refreshSales()
}

function onSalesSizeChange(size) {
    salesPage.value = 1
    salesSize.value = size
    refreshSales()
}

function onOccupancyPageChange(page) {
    if (page === occupancyPage.value) return
    occupancyPage.value = page
    refreshOccupancy()
}

function onOccupancySizeChange(size) {
    occupancyPage.value = 1
    occupancySize.value = size
    refreshOccupancy()
}

function onOccupancySortChange() {
    occupancyPage.value = 1
    refreshOccupancy()
}

function onOnlyLowChange() {
    occupancyPage.value = 1
    refreshOccupancy()
}

function onSellerScopeChange() {
    if (sellerScope.value === 'range' && appliedRange.value.length !== 2) {
        sellerScope.value = 'all'
        return
    }
    refreshSellers()
}

function resolveExportRange(type) {
    if (type === 'sellers') {
        return sellerScope.value === 'all' ? [] : [...appliedRange.value]
    }
    if (appliedRange.value.length === 2) {
        return [...appliedRange.value]
    }
    const source = { sales: sales.value, occupancy: occupancy.value, revenue: revenue.value }[type]
    if (source?.dateFrom && source?.dateTo) {
        return [source.dateFrom, source.dateTo]
    }
    if (overview.value?.dateFrom && overview.value?.dateTo) {
        return [overview.value.dateFrom, overview.value.dateTo]
    }
    return []
}

async function exportReport(type) {
    if (exportingType.value) return
    exportingType.value = type
    try {
        const range = type === 'sellers' && sellerScope.value === 'all' ? [] : [...appliedRange.value]
        const filenameRange = resolveExportRange(type)
        const params = {
            type,
            ...buildDateParams(range),
            granularity: granularity.value
        }
        const blob = await adminReportApi.exportCsv(params)
        if (!mounted) return
        triggerCsvDownload(blob, buildExportFilename(type, filenameRange))
    } catch (error) {
        if (mounted) ElMessage.error(error?.message || '导出失败')
    } finally {
        exportingType.value = ''
    }
}

onMounted(loadAllReports)

onBeforeUnmount(() => {
    mounted = false
    requestSequence += 1
    salesSequence += 1
    occupancySequence += 1
    revenueSequence += 1
    sellersSequence += 1
})
</script>
<template>
    <div class="reports-page">
        <div class="page-heading no-print">
            <div>
                <h2 class="page-title">统计报表</h2>
                <p class="muted heading-tip">售票、上座率、收入与售票员业绩统一看板</p>
            </div>
            <div class="toolbar export-toolbar">
                <el-button @click="printPreview">打印预览</el-button>
                <el-button :disabled="!!exportingType" :loading="exportingType === 'sales'" @click="exportReport('sales')">导出售票</el-button>
                <el-button :disabled="!!exportingType" :loading="exportingType === 'occupancy'" title="导出当前日期区间内全部活跃班次，不受排序与低上座率开关限制" @click="exportReport('occupancy')">导出上座率</el-button>
                <el-button :disabled="!!exportingType" :loading="exportingType === 'revenue'" @click="exportReport('revenue')">导出收入</el-button>
                <el-button :disabled="!!exportingType" :loading="exportingType === 'sellers'" @click="exportReport('sellers')">导出售票员</el-button>
            </div>
        </div>

        <div class="card filter-card no-print">
            <div class="toolbar filter-toolbar">
                <el-date-picker
                    v-model="dateRange"
                    type="daterange"
                    value-format="YYYY-MM-DD"
                    range-separator="至"
                    start-placeholder="开始日期"
                    end-placeholder="结束日期"
                    unlink-panels
                />
                <el-button-group>
                    <el-button @click="applyPreset('7d')">近 7 天</el-button>
                    <el-button @click="applyPreset('30d')">近 30 天</el-button>
                    <el-button @click="applyPreset('month')">本月</el-button>
                </el-button-group>
                <el-radio-group v-model="granularity" class="granularity-switch" @change="onGranularityChange">
                    <el-radio-button value="day">按日</el-radio-button>
                    <el-radio-button value="week">按周</el-radio-button>
                    <el-radio-button value="month">按月</el-radio-button>
                </el-radio-group>
                <el-button type="primary" :loading="loading" @click="queryCurrentRange">查询</el-button>
                <el-button @click="resetFilters">重置</el-button>
            </div>
        </div>

        <el-alert
            v-if="topErrors.length"
            type="error"
            :closable="false"
            :title="topErrors.join('；')"
        />

        <section class="kpi-grid" v-loading="loading">
            <div class="card kpi-card kpi-card--primary">
                <span>有效票数</span>
                <strong>{{ overview ? formatCount(overview.validTickets) : '—' }}</strong>
                <small>按支付时间 · 历史开票 {{ overview ? formatCount(overview.issuedTickets) : '—' }}</small>
            </div>
            <div class="card kpi-card kpi-card--warning">
                <span>退票数</span>
                <strong>{{ overview ? formatCount(overview.refundedTickets) : '—' }}</strong>
                <small>区间退票张数</small>
            </div>
            <div class="card kpi-card kpi-card--success">
                <span>净收入</span>
                <strong>{{ overview ? formatMoney(overview.netRevenue) : '—' }}</strong>
                <small>已支付订单净额</small>
            </div>
            <div class="card kpi-card kpi-card--danger">
                <span>退票损失</span>
                <strong>{{ overview ? formatMoney(overview.refundLoss) : '—' }}</strong>
                <small>退票金额合计</small>
            </div>
            <div class="card kpi-card kpi-card--primary">
                <span>活跃班次数</span>
                <strong>{{ overview ? formatCount(overview.scheduleCount) : '—' }}</strong>
                <small>总座位数 {{ overview ? formatCount(overview.totalSeats) : '—' }}</small>
            </div>
            <div class="card kpi-card kpi-card--success">
                <span>平均上座率</span>
                <strong>{{ overview ? formatPercent(overview.averageOccupancyRate) : '—' }}</strong>
                <small>按发船时间 · 班次有效票数 {{ overview ? formatCount(overview.scheduleValidTickets) : '—' }}</small>
            </div>
            <div
                class="card kpi-card"
                :class="Number(overview?.lowOccupancyCount) > 0
                    ? 'kpi-card--danger kpi-warning'
                    : 'kpi-card--primary'"
            >
                <span>低上座率预警班次</span>
                <strong>{{ overview ? formatCount(overview.lowOccupancyCount) : '—' }}</strong>
                <small>低于 50% 的班次</small>
            </div>
        </section>

        <section class="card report-section">
            <div class="section-heading">
                <h3>售票趋势</h3>
                <span class="muted">{{ salesRangeLabel }}</span>
            </div>
            <ReportChart
                :option="salesTrendOption"
                :empty="salesTrendEmpty"
                height="320px"
            />
            <el-table :data="sales?.trend || []" border size="small" empty-text="暂无售票趋势">
                <el-table-column prop="bucket" label="时间桶" min-width="120" />
                <el-table-column prop="startDate" label="开始日期" min-width="110" />
                <el-table-column prop="endDate" label="结束日期" min-width="110" />
                <el-table-column label="有效票数" min-width="90">
                    <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                </el-table-column>
                <el-table-column label="历史开票" min-width="90">
                    <template #default="{ row }">{{ formatCount(row.issuedTickets) }}</template>
                </el-table-column>
                <el-table-column label="退票数" min-width="80">
                    <template #default="{ row }">{{ formatCount(row.refundedTickets) }}</template>
                </el-table-column>
                <el-table-column label="净收入" min-width="120">
                    <template #default="{ row }">{{ formatMoney(row.netRevenue) }}</template>
                </el-table-column>
            </el-table>
        </section>

        <section class="card report-section">
            <div class="section-heading">
                <h3>航线售票对比与班次明细</h3>
            </div>
            <ReportChart
                :option="routeSalesOption"
                :empty="routeSalesEmpty"
                height="320px"
            />
            <el-table :data="sales?.byRoute || []" border size="small" empty-text="暂无航线数据">
                <el-table-column prop="routeName" label="航线" min-width="150" />
                <el-table-column label="班次数" min-width="80">
                    <template #default="{ row }">{{ formatCount(row.scheduleCount) }}</template>
                </el-table-column>
                <el-table-column label="总座位" min-width="90">
                    <template #default="{ row }">{{ formatCount(row.totalSeats) }}</template>
                </el-table-column>
                <el-table-column label="有效票数" min-width="90">
                    <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                </el-table-column>
                <el-table-column label="历史开票" min-width="90">
                    <template #default="{ row }">{{ formatCount(row.issuedTickets) }}</template>
                </el-table-column>
                <el-table-column label="退票数" min-width="80">
                    <template #default="{ row }">{{ formatCount(row.refundedTickets) }}</template>
                </el-table-column>
                <el-table-column label="订单净收入" min-width="120">
                    <template #default="{ row }">{{ formatMoney(row.orderNetRevenue) }}</template>
                </el-table-column>
            </el-table>

            <el-table
                v-loading="salesLoading"
                :data="sales?.schedules?.items || []"
                :row-class-name="rowClass"
                border
                size="small"
                empty-text="暂无班次明细"
                class="schedule-table"
            >
                <el-table-column prop="routeName" label="航线" min-width="100" show-overflow-tooltip />
                <el-table-column prop="shipName" label="船舶" min-width="76" show-overflow-tooltip />
                <el-table-column prop="shipType" label="船型" min-width="62" show-overflow-tooltip />
                <el-table-column label="发船时间" min-width="126" show-overflow-tooltip>
                    <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                </el-table-column>
                <el-table-column label="状态" min-width="68">
                    <template #default="{ row }">
                        <el-tag size="small" :type="scheduleStatusTagType(row.status)">{{ row.status || '未知' }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="总座位" min-width="60">
                    <template #default="{ row }">{{ formatCount(row.totalSeats) }}</template>
                </el-table-column>
                <el-table-column label="有效票数" min-width="68">
                    <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                </el-table-column>
                <el-table-column label="历史开票" min-width="68">
                    <template #default="{ row }">{{ formatCount(row.issuedTickets) }}</template>
                </el-table-column>
                <el-table-column label="退票数" min-width="58">
                    <template #default="{ row }">{{ formatCount(row.refundedTickets) }}</template>
                </el-table-column>
                <el-table-column label="订单净收入" min-width="86">
                    <template #default="{ row }">{{ formatMoney(row.orderNetRevenue) }}</template>
                </el-table-column>
                <el-table-column label="上座率" min-width="66">
                    <template #default="{ row }">{{ formatPercent(row.occupancyRate) }}</template>
                </el-table-column>
                <el-table-column label="预警" min-width="104">
                    <template #default="{ row }">
                        <el-tag v-if="isLowOccupancyRow(row)" size="small" type="danger">低上座率预警</el-tag>
                        <el-tag v-else size="small" type="success">正常</el-tag>
                    </template>
                </el-table-column>
            </el-table>
            <el-pagination
                v-if="Number(sales?.schedules?.total) > 0"
                class="sales-pagination"
                :current-page="salesPage"
                :page-size="salesSize"
                :page-sizes="[10, 20, 50]"
                :total="Number(sales?.schedules?.total) || 0"
                layout="total, sizes, prev, pager, next"
                @current-change="onSalesPageChange"
                @size-change="onSalesSizeChange"
            />
        </section>
        <section class="card report-section">
            <div class="section-heading">
                <h3>上座率排名与时段分析</h3>
                <div class="toolbar section-tools no-print">
                    <el-radio-group v-model="occupancySort" class="occupancy-sort" @change="onOccupancySortChange">
                        <el-radio-button value="asc">低上座率优先</el-radio-button>
                        <el-radio-button value="desc">高上座率优先</el-radio-button>
                    </el-radio-group>
                    <el-switch
                        v-model="onlyLowOccupancy"
                        class="low-only-switch"
                        active-text="仅看低上座率（<50%）"
                        @change="onOnlyLowChange"
                    />
                </div>
            </div>

            <p class="muted occupancy-export-note no-print">注：「导出上座率」包含当前日期区间内全部活跃班次，不受下方排序与低上座率开关限制。</p>
            <el-table
                v-loading="occupancyLoading"
                :data="occupancy?.schedules?.items || []"
                :row-class-name="rowClass"
                border
                size="small"
                empty-text="暂无班次上座率"
                class="occupancy-table"
            >
                <el-table-column prop="routeName" label="航线" min-width="115" show-overflow-tooltip />
                <el-table-column prop="shipName" label="船舶" min-width="90" show-overflow-tooltip />
                <el-table-column prop="shipType" label="船型" min-width="76" show-overflow-tooltip />
                <el-table-column label="发船时间" min-width="135">
                    <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                </el-table-column>
                <el-table-column label="总座位" min-width="68">
                    <template #default="{ row }">{{ formatCount(row.totalSeats) }}</template>
                </el-table-column>
                <el-table-column label="有效票数" min-width="74">
                    <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                </el-table-column>
                <el-table-column label="上座率" min-width="136">
                    <template #default="{ row }">
                        <div class="occupancy-progress">
                            <el-progress
                                :percentage="clampProgressPercent(row.occupancyRate)"
                                :status="isLowOccupancyRow(row) ? 'exception' : undefined"
                                :show-text="false"
                            />
                            <span>{{ formatPercent(row.occupancyRate) }}</span>
                        </div>
                    </template>
                </el-table-column>
                <el-table-column label="预警状态" min-width="104">
                    <template #default="{ row }">
                        <el-tag v-if="isLowOccupancyRow(row)" size="small" type="danger">低上座率预警</el-tag>
                        <el-tag v-else size="small" type="success">正常</el-tag>
                    </template>
                </el-table-column>
            </el-table>
            <el-pagination
                v-if="Number(occupancy?.schedules?.total) > 0"
                class="occupancy-pagination"
                :current-page="occupancyPage"
                :page-size="occupancySize"
                :page-sizes="[10, 20, 50]"
                :total="Number(occupancy?.schedules?.total) || 0"
                layout="total, sizes, prev, pager, next"
                @current-change="onOccupancyPageChange"
                @size-change="onOccupancySizeChange"
            />

            <div class="split-grid">
                <div>
                    <h4>航线上座率</h4>
                    <el-table :data="occupancy?.byRoute || []" border size="small" empty-text="暂无航线数据">
                        <el-table-column prop="routeName" label="航线" min-width="110" show-overflow-tooltip />
                        <el-table-column label="班次数" min-width="62">
                            <template #default="{ row }">{{ formatCount(row.scheduleCount) }}</template>
                        </el-table-column>
                        <el-table-column label="总座位" min-width="62">
                            <template #default="{ row }">{{ formatCount(row.totalSeats) }}</template>
                        </el-table-column>
                        <el-table-column label="有效票数" min-width="70">
                            <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                        </el-table-column>
                        <el-table-column label="平均上座率" min-width="80">
                            <template #default="{ row }">{{ formatPercent(row.averageOccupancyRate) }}</template>
                        </el-table-column>
                        <el-table-column label="低上座率班次" min-width="90">
                            <template #default="{ row }">{{ formatCount(row.lowOccupancyCount) }}</template>
                        </el-table-column>
                    </el-table>
                </div>
                <div>
                    <h4>时段上座率分析</h4>
                    <ReportChart
                        :option="timeSlotOption"
                        :empty="timeSlotEmpty"
                        height="250px"
                    />
                    <el-table :data="occupancy?.byTimeSlot || []" border size="small" empty-text="暂无时段数据">
                        <el-table-column label="时段" min-width="102" show-overflow-tooltip>
                            <template #default="{ row }">{{ row.label }} {{ row.timeRange }}</template>
                        </el-table-column>
                        <el-table-column label="班次数" min-width="60">
                            <template #default="{ row }">{{ formatCount(row.scheduleCount) }}</template>
                        </el-table-column>
                        <el-table-column label="总座位" min-width="60">
                            <template #default="{ row }">{{ formatCount(row.totalSeats) }}</template>
                        </el-table-column>
                        <el-table-column label="有效票数" min-width="68">
                            <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                        </el-table-column>
                        <el-table-column label="平均上座率" min-width="78">
                            <template #default="{ row }">{{ formatPercent(row.averageOccupancyRate) }}</template>
                        </el-table-column>
                        <el-table-column label="低上座率班次" min-width="86">
                            <template #default="{ row }">{{ formatCount(row.lowOccupancyCount) }}</template>
                        </el-table-column>
                    </el-table>
                </div>
            </div>
        </section>

        <section class="card report-section" v-loading="revenueLoading">
            <div class="section-heading">
                <h3>收入统计与构成</h3>
            </div>
            <div class="revenue-summary">
                <span>已支付订单数 <strong>{{ revenue ? formatCount(revenue.paidOrderCount) : '—' }}</strong></span>
                <span>净收入 <strong>{{ revenue ? formatMoney(revenue.netRevenue) : '—' }}</strong></span>
                <span>退票数 <strong>{{ revenue ? formatCount(revenue.refundedTickets) : '—' }}</strong></span>
                <span>退票损失 <strong>{{ revenue ? formatMoney(revenue.refundLoss) : '—' }}</strong></span>
                <span>退票率 <strong>{{ revenue ? formatPercent(revenue.refundRate) : '—' }}</strong></span>
            </div>
            <p class="muted revenue-note">注：净收入按支付时间归属、退票按退票时间归属，窄查询区间内退票率可能高于 100.00%。</p>
            <ReportChart
                :option="revenueTrendOption"
                :empty="revenueTrendEmpty"
                height="300px"
            />

            <div class="toolbar section-tools no-print">
                <el-radio-group v-model="revenueDimension" class="revenue-dimension">
                    <el-radio-button value="route">按航线</el-radio-button>
                    <el-radio-button value="shipType">按船型</el-radio-button>
                </el-radio-group>
            </div>
            <div class="split-grid revenue-share-grid">
                <ReportChart
                    :option="revenueShareOption"
                    :empty="revenueShareEmpty"
                    height="300px"
                />
                <el-table :data="revenueShareRows || []" border size="small" empty-text="暂无收入构成">
                    <el-table-column :label="revenueDimension === 'shipType' ? '船型' : '航线'" min-width="140">
                        <template #default="{ row }">{{ revenueDimension === 'shipType' ? row.shipType : row.routeName }}</template>
                    </el-table-column>
                    <el-table-column label="订单数" min-width="85">
                        <template #default="{ row }">{{ formatCount(row.orderCount) }}</template>
                    </el-table-column>
                    <el-table-column label="净收入" min-width="120">
                        <template #default="{ row }">{{ formatMoney(row.netRevenue) }}</template>
                    </el-table-column>
                    <el-table-column label="占比" min-width="85">
                        <template #default="{ row }">{{ formatPercent(row.shareRate) }}</template>
                    </el-table-column>
                </el-table>
            </div>

            <h4>退票原因分布</h4>
            <el-table :data="revenue?.refundReasons || []" border size="small" empty-text="暂无退票记录">
                <el-table-column label="退票原因" min-width="180">
                    <template #default="{ row }">{{ row.reason || '未填写原因' }}</template>
                </el-table-column>
                <el-table-column label="退票数" min-width="100">
                    <template #default="{ row }">{{ formatCount(row.refundedTickets) }}</template>
                </el-table-column>
                <el-table-column label="退票损失" min-width="120">
                    <template #default="{ row }">{{ formatMoney(row.refundLoss) }}</template>
                </el-table-column>
            </el-table>
        </section>

        <section class="card report-section">
            <div class="section-heading">
                <div class="seller-title-group">
                    <h3>售票员业绩排行</h3>
                    <span class="muted seller-scope-label">{{ sellerRangeLabel }}</span>
                </div>
                <div class="toolbar section-tools no-print">
                    <el-radio-group v-model="sellerScope" class="seller-range" @change="onSellerScopeChange">
                        <el-radio-button value="range" :disabled="appliedRange.length !== 2">按所选区间</el-radio-button>
                        <el-radio-button value="all">累计全量</el-radio-button>
                    </el-radio-group>
                </div>
            </div>
            <el-table
                v-loading="sellersLoading"
                :data="sellers?.items || []"
                border
                size="small"
                empty-text="暂无售票员业绩"
                class="seller-ranking"
            >
                <el-table-column label="排名" width="70">
                    <template #default="{ $index }">{{ $index + 1 }}</template>
                </el-table-column>
                <el-table-column label="姓名" min-width="130">
                    <template #default="{ row }">{{ formatSellerLabel(row) }}</template>
                </el-table-column>
                <el-table-column label="用户名" min-width="120">
                    <template #default="{ row }">{{ row.username || '—' }}</template>
                </el-table-column>
                <el-table-column label="角色" min-width="100">
                    <template #default="{ row }">{{ formatRoleLabel(row.role) }}</template>
                </el-table-column>
                <el-table-column label="状态" min-width="90">
                    <template #default="{ row }">
                        <el-tag :type="sellerStatusTagType(row.status)">{{ formatAccountStatus(row.status) }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="订单数" min-width="85">
                    <template #default="{ row }">{{ formatCount(row.totalOrders) }}</template>
                </el-table-column>
                <el-table-column label="历史开票数" min-width="105">
                    <template #default="{ row }">{{ formatCount(row.totalTickets) }}</template>
                </el-table-column>
                <el-table-column label="有效票数" min-width="90">
                    <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                </el-table-column>
                <el-table-column label="实收净额" min-width="120">
                    <template #default="{ row }">{{ formatMoney(row.totalRevenue) }}</template>
                </el-table-column>
            </el-table>
        </section>
    </div>
</template>
<style scoped>
.reports-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.page-heading {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 16px;
}

.heading-tip {
    margin: -4px 0 0;
}

.export-toolbar {
    justify-content: flex-end;
    margin-bottom: 0;
}

.filter-card {
    padding-bottom: 4px;
}

.filter-toolbar {
    align-items: center;
}

.kpi-grid {
    display: grid;
    grid-template-columns: repeat(7, minmax(120px, 1fr));
    gap: 12px;
}

.kpi-card {
    --kpi-accent: var(--ferry-primary);
    position: relative;
    display: flex;
    flex-direction: column;
    gap: 8px;
    min-height: 118px;
    overflow: hidden;
    padding-left: 19px;
}

.kpi-card::before {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
    width: 4px;
    background: var(--kpi-accent);
    content: '';
}

.kpi-card::after {
    position: absolute;
    top: 0;
    right: 0;
    left: 0;
    height: 3px;
    background: linear-gradient(90deg, var(--kpi-accent), transparent 82%);
    content: '';
    opacity: 0.8;
}

.kpi-card--primary {
    --kpi-accent: var(--ferry-primary);
}

.kpi-card--success {
    --kpi-accent: var(--ferry-success);
}

.kpi-card--warning {
    --kpi-accent: var(--ferry-warning);
}

.kpi-card--danger {
    --kpi-accent: var(--ferry-danger);
}

.kpi-card span {
    color: var(--ferry-text-muted);
    font-size: 13px;
    font-weight: 600;
}

.kpi-card strong {
    color: var(--ferry-text-primary);
    font-size: 24px;
    font-weight: 800;
    line-height: 1.1;
    word-break: break-word;
}

.kpi-card small {
    color: var(--ferry-text-muted);
    font-size: 12px;
}

.kpi-warning strong {
    color: var(--ferry-danger);
}

.report-section {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.section-heading {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    flex-wrap: wrap;
}

.section-heading h3,
.report-section h4 {
    margin: 0;
}

.seller-title-group {
    display: flex;
    align-items: baseline;
    gap: 12px;
    flex-wrap: wrap;
}

.section-tools {
    margin-bottom: 0;
}

.schedule-table {
    margin-top: 2px;
}

.occupancy-progress {
    display: flex;
    align-items: center;
    gap: 10px;
}

.occupancy-progress :deep(.el-progress) {
    flex: 1;
}

.split-grid {
    display: grid;
    grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
    gap: 16px;
}

.revenue-share-grid {
    align-items: start;
}

.revenue-summary {
    display: flex;
    flex-wrap: wrap;
    gap: 14px 24px;
    padding: 14px 16px;
    border-radius: 8px;
    background: #f5f7fa;
}

.revenue-summary span {
    color: #606266;
}

.revenue-summary strong {
    margin-left: 5px;
    color: #303133;
}

.occupancy-export-note,
.revenue-note {
    margin: -4px 0 0;
}

:deep(.low-occupancy-row) {
    --el-table-tr-bg-color: var(--ferry-danger-bg);
    color: var(--ferry-danger);
}

:deep(.low-occupancy-row td.el-table__cell) {
    background: var(--ferry-danger-bg) !important;
    color: var(--ferry-danger);
}

@media (max-width: 1320px) {
    .split-grid:not(.revenue-share-grid) {
        grid-template-columns: 1fr;
    }
}

@media (max-width: 1280px) {
    .kpi-grid {
        grid-template-columns: repeat(4, minmax(120px, 1fr));
    }
}

@media (max-width: 900px) {
    .page-heading,
    .split-grid {
        display: flex;
        flex-direction: column;
    }

    .export-toolbar {
        justify-content: flex-start;
    }

    .kpi-grid {
        grid-template-columns: repeat(2, minmax(120px, 1fr));
    }
}
</style>
