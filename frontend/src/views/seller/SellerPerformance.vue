<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import { sellerPerformanceApi } from '../../api'
import ReportChart from '../../components/ReportChart.vue'
import { useUserStore } from '../../store/user'
import {
    buildDateParams,
    buildPresetRange,
    buildSellerDailyTrendOption,
    formatAccountStatus,
    formatCount,
    formatMoney,
    formatRoleLabel,
    formatSellerLabel,
    hasNonEmptyChartData,
    validateDateRange
} from '../../utils/reportRules'

const router = useRouter()
const userStore = useUserStore()
const initialRange = buildPresetRange('30d')
const dateRange = ref([...initialRange])
const appliedRange = ref([...initialRange])
const performance = ref(null)
const loading = ref(false)
const error = ref('')
let requestSequence = 0
let mounted = true

const allTime = computed(() => performance.value?.allTime || {})
const period = computed(() => performance.value?.period || {})
const trendRows = computed(() => performance.value?.dailyTrend || [])
const trendOption = computed(() => buildSellerDailyTrendOption(trendRows.value))
const trendEmpty = computed(() => !hasNonEmptyChartData(
    trendRows.value,
    item => Number(item.paidOrderCount) > 0
        || Number(item.issuedTickets) > 0
        || Number(item.validTickets) > 0
        || Number(item.netRevenue) !== 0
))
const periodRangeLabel = computed(() => {
    if (period.value.dateFrom && period.value.dateTo) {
        return `${period.value.dateFrom} 至 ${period.value.dateTo}`
    }
    return appliedRange.value.length === 2
        ? `${appliedRange.value[0]} 至 ${appliedRange.value[1]}`
        : '默认近 30 天'
})

const zeroPerformance = computed(() => !loading.value
    && !error.value
    && !!performance.value
    && Number(period.value.totalOrders) === 0
    && Number(period.value.totalTickets) === 0)

function queryCurrentRange() {
    const message = validateDateRange(dateRange.value)
    if (message) {
        ElMessage.warning(message)
        return
    }
    const params = buildDateParams(dateRange.value)
    appliedRange.value = params.dateFrom ? [params.dateFrom, params.dateTo] : []
    loadPerformance()
}

function applyPreset(preset) {
    dateRange.value = buildPresetRange(preset)
    queryCurrentRange()
}

function resetFilters() {
    dateRange.value = buildPresetRange('30d')
    appliedRange.value = [...dateRange.value]
    loadPerformance()
}

function printPreview() {
    window.print()
}

function openAdminReports() {
    router.push('/admin/reports')
}

async function loadPerformance() {
    const sequence = ++requestSequence
    loading.value = true
    error.value = ''
    try {
        const response = await sellerPerformanceApi.mine(buildDateParams(appliedRange.value))
        if (mounted && sequence === requestSequence) {
            performance.value = response?.data ?? null
        }
    } catch (requestError) {
        if (mounted && sequence === requestSequence) {
            error.value = requestError?.message || '个人业绩加载失败'
        }
    } finally {
        if (mounted && sequence === requestSequence) loading.value = false
    }
}

onMounted(loadPerformance)

onBeforeUnmount(() => {
    mounted = false
    requestSequence += 1
})
</script>

<template>
    <div class="performance-page">
        <el-alert
            v-if="userStore.isAdmin"
            type="info"
            :closable="false"
            class="admin-tip"
        >
            <template #title>
                <span>当前页面仅统计您本人账号的代售业绩；如需查看全站统计与售票员排名，请前往「统计报表」。</span>
                <el-button class="admin-report-link no-print" type="primary" link @click="openAdminReports">前往统计报表</el-button>
            </template>
        </el-alert>

        <div class="page-heading no-print">
            <div>
                <h2 class="page-title">个人业绩</h2>
                <p class="muted heading-tip">累计与区间售票表现</p>
            </div>
            <div class="toolbar page-actions">
                <el-button @click="printPreview">打印预览</el-button>
            </div>
        </div>

        <div class="card filter-card no-print">
            <div class="toolbar">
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
                <el-button type="primary" :loading="loading" @click="queryCurrentRange">查询</el-button>
                <el-button @click="resetFilters">重置</el-button>
            </div>
        </div>

        <el-alert v-if="error" type="error" :closable="false" :title="error" />

        <div class="card account-card" v-loading="loading">
            <div class="account-main">
                <strong>{{ performance ? formatSellerLabel(performance) : '—' }}</strong>
                <span>用户名 {{ performance?.username || '—' }}</span>
            </div>
            <div class="account-meta">
                <span>角色：{{ formatRoleLabel(performance?.role) }}</span>
                <span>状态：{{ formatAccountStatus(performance?.status) }}</span>
            </div>
        </div>

        <section class="performance-summary">
            <div class="summary-panel card">
                <h3>累计汇总</h3>
                <div class="summary-grid">
                    <div class="summary-item summary-item--primary">
                        <span>累计订单数</span>
                        <strong>{{ formatCount(allTime.totalOrders) }}</strong>
                    </div>
                    <div class="summary-item summary-item--warning">
                        <span>累计开票数</span>
                        <strong>{{ formatCount(allTime.totalTickets) }}</strong>
                    </div>
                    <div class="summary-item summary-item--success">
                        <span>累计有效票数</span>
                        <strong>{{ formatCount(allTime.validTickets) }}</strong>
                    </div>
                    <div class="summary-item summary-item--accent">
                        <span>累计实收现金净额</span>
                        <strong>{{ formatMoney(allTime.totalRevenue) }}</strong>
                    </div>
                </div>
            </div>

            <div class="summary-panel card">
                <div class="period-heading">
                    <h3>区间汇总</h3>
                    <span class="muted">{{ periodRangeLabel }}</span>
                </div>
                <div class="summary-grid">
                    <div class="summary-item summary-item--primary">
                        <span>区间订单数</span>
                        <strong>{{ formatCount(period.totalOrders) }}</strong>
                    </div>
                    <div class="summary-item summary-item--warning">
                        <span>区间开票数</span>
                        <strong>{{ formatCount(period.totalTickets) }}</strong>
                    </div>
                    <div class="summary-item summary-item--success">
                        <span>区间有效票数</span>
                        <strong>{{ formatCount(period.validTickets) }}</strong>
                    </div>
                    <div class="summary-item summary-item--accent">
                        <span>区间实收现金净额</span>
                        <strong>{{ formatMoney(period.totalRevenue) }}</strong>
                    </div>
                </div>
            </div>
        </section>

        <el-alert
            v-if="zeroPerformance"
            type="info"
            :closable="false"
            title="当前筛选区间暂无个人代售业绩记录"
            class="zero-tip"
        />

        <section class="card report-section">
            <h3>按日业绩趋势</h3>
            <ReportChart
                :option="trendOption"
                :empty="trendEmpty"
                empty-text="当前筛选区间暂无个人代售业绩记录"
                height="320px"
            />
            <el-table
                :data="trendRows"
                border
                size="small"
                empty-text="当前筛选区间暂无个人代售业绩记录"
            >
                <el-table-column prop="date" label="日期" min-width="120" />
                <el-table-column label="已支付订单数" min-width="120">
                    <template #default="{ row }">{{ formatCount(row.paidOrderCount) }}</template>
                </el-table-column>
                <el-table-column label="历史开票数" min-width="110">
                    <template #default="{ row }">{{ formatCount(row.issuedTickets) }}</template>
                </el-table-column>
                <el-table-column label="有效票数" min-width="100">
                    <template #default="{ row }">{{ formatCount(row.validTickets) }}</template>
                </el-table-column>
                <el-table-column label="实收净额" min-width="120">
                    <template #default="{ row }">{{ formatMoney(row.netRevenue) }}</template>
                </el-table-column>
            </el-table>
        </section>
    </div>
</template>
<style scoped>
.performance-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.admin-tip :deep(.el-alert__title) {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    width: 100%;
}

.admin-report-link {
    flex: 0 0 auto;
}

.page-heading {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 14px;
}

.heading-tip {
    margin: -4px 0 0;
}

.page-actions {
    margin-bottom: 0;
}

.account-card {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
    flex-wrap: wrap;
}

.account-main {
    display: flex;
    align-items: baseline;
    gap: 14px;
}

.account-main strong {
    font-size: 20px;
}

.account-main span,
.account-meta {
    color: #606266;
}

.account-meta {
    display: flex;
    gap: 20px;
}

.performance-summary {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 14px;
}

.summary-panel h3 {
    margin: 0 0 14px;
}

.period-heading {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
}

.summary-grid {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 12px;
}

.summary-item {
    --kpi-accent: var(--ferry-primary);
    position: relative;
    display: flex;
    flex-direction: column;
    gap: 8px;
    min-height: 100px;
    padding: 15px 14px 14px 18px;
    border: 1px solid var(--ferry-card-border);
    border-radius: var(--ferry-radius-lg);
    background: var(--ferry-bg-surface);
    box-shadow: var(--ferry-card-shadow);
    overflow: hidden;
}

.summary-item::before {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
    width: 4px;
    background: var(--kpi-accent);
    content: '';
}

.summary-item::after {
    position: absolute;
    top: 0;
    right: 0;
    left: 0;
    height: 3px;
    background: linear-gradient(90deg, var(--kpi-accent), transparent 82%);
    content: '';
    opacity: 0.8;
}

.summary-item--primary {
    --kpi-accent: var(--ferry-primary);
}

.summary-item--success {
    --kpi-accent: var(--ferry-success);
}

.summary-item--warning {
    --kpi-accent: var(--ferry-warning);
}

.summary-item--accent {
    --kpi-accent: var(--ferry-cta-bg);
}

.summary-item span {
    color: var(--ferry-text-muted);
    font-size: 13px;
    font-weight: 600;
}

.summary-item strong {
    color: var(--ferry-text-primary);
    font-size: 22px;
    font-weight: 800;
    line-height: 1.15;
    word-break: break-word;
}

.zero-tip {
    margin: 0;
}

.report-section {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.report-section h3 {
    margin: 0;
}

@media (max-width: 1080px) {
    .performance-summary {
        grid-template-columns: 1fr;
    }
}

@media (max-width: 760px) {
    .page-heading,
    .account-main,
    .account-meta {
        flex-direction: column;
        align-items: flex-start;
        gap: 8px;
    }

    .summary-grid {
        grid-template-columns: repeat(2, minmax(0, 1fr));
    }

    .admin-tip :deep(.el-alert__title) {
        align-items: flex-start;
        flex-direction: column;
    }
}
</style>
