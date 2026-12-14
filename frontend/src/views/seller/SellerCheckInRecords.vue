<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { sellerCheckInApi } from '../../api'
import { usePaging } from '../../composables/usePaging'
import { formatDateTime } from '../../utils/format'
import { canGoSell, layoutPath } from '../../utils/layoutPaths'
import {
    RECORD_STATUS_OPTIONS,
    buildRecordQueryParams,
    formatScheduleLabel,
    formatSeller,
    hasVisibleElementOverlay,
    pickDefaultScheduleId,
    resolveShortcutAction
} from './checkInRules'

const route = useRoute()
const router = useRouter()

const schedules = ref([])
const selectedScheduleId = ref(null)
const status = ref('')
const summary = ref(null)
const summaryError = ref('')

let scheduleSeq = 0
let summarySeq = 0
let initialized = false
let unmounted = false

const paging = usePaging(async ({ page, size, scheduleId, status: recordStatus }) => {
    const base = buildRecordQueryParams(scheduleId, recordStatus)
    if (!base) {
        return { data: { items: [], total: 0, page: 1, size } }
    }
    return sellerCheckInApi.records({ ...base, page, size })
}, { initialPage: 1, initialSize: 10 })

const {
    page,
    size,
    total,
    items,
    loading,
    error,
    load,
    changePage,
    changeSize,
    reload
} = paging

function currentExtra() {
    return {
        scheduleId: selectedScheduleId.value,
        status: status.value
    }
}

async function loadSummary(scheduleId) {
    const seq = ++summarySeq
    if (!scheduleId) {
        summary.value = null
        summaryError.value = ''
        return
    }
    summaryError.value = ''
    try {
        const res = await sellerCheckInApi.summary(scheduleId)
        if (seq === summarySeq) summary.value = res.data || null
    } catch (e) {
        if (seq === summarySeq) {
            summary.value = null
            summaryError.value = e?.message || '汇总加载失败'
        }
    }
}

async function loadSchedules() {
    const seq = ++scheduleSeq
    try {
        const res = await sellerCheckInApi.schedules()
        if (seq !== scheduleSeq) return
        const list = Array.isArray(res.data) ? res.data : []
        schedules.value = list
        selectedScheduleId.value = pickDefaultScheduleId(list, route.query.scheduleId)
    } catch (e) {
        if (seq === scheduleSeq) summaryError.value = e?.message || '加载班次失败'
    }
}

async function refreshAll() {
    await Promise.all([
        loadSummary(selectedScheduleId.value),
        load(currentExtra())
    ])
}

function onPageChange(nextPage) {
    changePage(nextPage, currentExtra())
}

function onSizeChange(nextSize) {
    changeSize(nextSize, currentExtra())
}

function goCheckIn() {
    // 本页同时挂在 /seller/check-ins 与 /admin/check-ins：回到同布局的检票核验页
    router.push({
        path: layoutPath(route.path, '/check-in'),
        query: selectedScheduleId.value ? { scheduleId: String(selectedScheduleId.value) } : {}
    })
}

function recordStatusTagType(value) {
    return value === '成功' ? 'success' : 'danger'
}

function handleShortcut(event) {
    const action = resolveShortcutAction(event, {
        hasOpenDialog: hasVisibleElementOverlay(),
        allowEnter: false
    })
    if (!action) return
    event.preventDefault()
    if (action === 'GO_SELL') {
        // 管理端没有代售开票页，F2 跳过去会切回售票员布局，这里不响应
        if (canGoSell(route.path)) router.push('/seller/sell')
    } else if (action === 'FOCUS_CHECKIN') {
        goCheckIn()
    }
}

watch(selectedScheduleId, (id) => {
    if (!initialized) return
    loadSummary(id)
    reload(currentExtra())
})

watch(status, () => {
    if (initialized) reload(currentExtra())
})

onMounted(async () => {
    window.addEventListener('keydown', handleShortcut)
    await loadSchedules()
    if (unmounted) return
    initialized = true
    await Promise.all([
        loadSummary(selectedScheduleId.value),
        reload(currentExtra())
    ])
})

onBeforeUnmount(() => {
    unmounted = true
    window.removeEventListener('keydown', handleShortcut)
    scheduleSeq += 1
    summarySeq += 1
})
</script>

<template>
    <div class="card records-page">
        <div class="page-head">
            <h2 class="page-title">检票记录</h2>
            <el-button @click="goCheckIn">返回检票核验</el-button>
        </div>

        <div class="toolbar records-toolbar">
            <el-select
                v-model="selectedScheduleId"
                class="schedule-select"
                filterable
                placeholder="请选择班次"
            >
                <el-option
                    v-for="schedule in schedules"
                    :key="schedule.id"
                    :label="formatScheduleLabel(schedule)"
                    :value="schedule.id"
                />
            </el-select>

            <el-radio-group v-model="status" class="status-filter">
                <el-radio-button
                    v-for="option in RECORD_STATUS_OPTIONS"
                    :key="option.value"
                    :value="option.value"
                >{{ option.label }}</el-radio-button>
            </el-radio-group>

            <el-button type="primary" @click="refreshAll">刷新</el-button>
        </div>

        <div class="summary-grid">
            <div class="summary-card">
                <span class="summary-label">总有效票数</span>
                <strong>{{ summary ? summary.totalSold : '—' }}</strong>
            </div>
            <div class="summary-card">
                <span class="summary-label">已检票数</span>
                <strong>{{ summary ? summary.checkedInCount : '—' }}</strong>
            </div>
            <div class="summary-card">
                <span class="summary-label">未检票数</span>
                <strong>{{ summary ? summary.uncheckedCount : '—' }}</strong>
            </div>
        </div>

        <div v-if="summary?.schedule" class="muted summary-schedule">
            {{ formatScheduleLabel(summary.schedule) }}
        </div>
        <el-alert
            v-if="summaryError"
            class="summary-warning"
            type="warning"
            :closable="false"
            :title="summaryError"
        />
        <p class="muted archive-tip">提示：跨班次核验产生的“非本次班”失败记录会归档在船票原属班次下。</p>

        <el-alert v-if="error" class="records-error" type="error" :title="error" />
        <el-table
            :data="items"
            v-loading="loading"
            border
            size="small"
            empty-text="暂无检票记录"
            class="records-table"
        >
            <el-table-column label="检票时间" min-width="150">
                <template #default="{ row }">{{ formatDateTime(row.checkTime) }}</template>
            </el-table-column>
            <el-table-column label="检票员" min-width="110">
                <template #default="{ row }">{{ formatSeller(row.seller) }}</template>
            </el-table-column>
            <el-table-column prop="seatNo" label="座位号" min-width="80" />
            <el-table-column prop="passengerName" label="乘客姓名" min-width="100" />
            <el-table-column prop="ticketId" label="票号" min-width="90" />
            <el-table-column prop="orderId" label="订单号" min-width="90" />
            <el-table-column label="状态" min-width="80">
                <template #default="{ row }">
                    <el-tag :type="recordStatusTagType(row.status)">{{ row.status }}</el-tag>
                </template>
            </el-table-column>
            <el-table-column label="失败原因" min-width="120">
                <template #default="{ row }">{{ row.failReason || '—' }}</template>
            </el-table-column>
        </el-table>

        <el-pagination
            v-if="total > 0"
            class="records-pagination"
            :current-page="page"
            :page-size="size"
            :page-sizes="[10, 20, 50]"
            :total="total"
            layout="total, sizes, prev, pager, next"
            @current-change="onPageChange"
            @size-change="onSizeChange"
        />
    </div>
</template>

<style scoped>
.records-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.page-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
}

.page-title {
    margin: 0;
}

.records-toolbar {
    flex-wrap: wrap;
}

.schedule-select {
    width: min(100%, 480px);
}

.summary-grid {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 12px;
}

.summary-card {
    display: flex;
    flex-direction: column;
    gap: 8px;
    min-height: 84px;
    padding: 16px;
    border: 1px solid #ebeef5;
    border-radius: 10px;
    background: #f7f9fc;
}

.summary-label {
    color: #606266;
    font-size: 13px;
}

.summary-card strong {
    color: #303133;
    font-size: 26px;
    line-height: 1;
}

.summary-schedule,
.archive-tip {
    margin: 0;
}

.summary-warning,
.records-error {
    margin: 0;
}

.records-pagination {
    align-self: flex-end;
}

@media (max-width: 760px) {
    .summary-grid {
        grid-template-columns: 1fr;
    }
}
</style>
