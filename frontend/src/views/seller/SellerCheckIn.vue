<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { sellerCheckInApi } from '../../api'
import { formatDateTime, formatRouteTitle } from '../../utils/format'
import { canGoSell, layoutPath } from '../../utils/layoutPaths'
import {
    INPUT_MODES,
    SUCCESS_HINT_DURATION_MS,
    buildCheckInPayload,
    classifySubmitResult,
    formatScheduleLabel,
    formatSeller,
    hasVisibleElementOverlay,
    outcomeMeta,
    pickDefaultScheduleId,
    resolveShortcutAction,
    scheduleStatusTagType,
    ticketStatusTagType
} from './checkInRules'

const route = useRoute()
const router = useRouter()

const schedules = ref([])
const selectedScheduleId = ref(null)
const mode = ref(INPUT_MODES.TICKET)
const rawInput = ref('')
const codeInputRef = ref(null)
const preview = ref(null)
const previewKey = ref('')
const previewLoading = ref(false)
const submitting = ref(false)
const submitResult = ref(null)
const feedback = ref(null)
const summary = ref(null)
const summaryLoading = ref(false)
const summaryError = ref('')
const recentResults = ref([])

let scheduleSeq = 0
let summarySeq = 0
let previewSeq = 0
let submitSeq = 0
let feedbackTimer = null
let recentSeq = 0

const selectedSchedule = computed(() => {
    if (selectedScheduleId.value === null || selectedScheduleId.value === undefined) return null
    return schedules.value.find(item => String(item.id) === String(selectedScheduleId.value))
        || summary.value?.schedule
        || null
})

// 管理端没有代售开票页，提示里别提 F2，免得按下去没反应
const showSellShortcut = computed(() => canGoSell(route.path))

const inputPlaceholder = computed(() => (
    mode.value === INPUT_MODES.ORDER ? '请输入订单号' : '请输入票号'
))

const matchesPreview = computed(() => {
    if (!preview.value) return false
    const check = buildCheckInPayload(selectedScheduleId.value, mode.value, rawInput.value)
    return check.ok && check.key === previewKey.value
})

function clearFeedbackTimer() {
    if (feedbackTimer !== null) {
        clearTimeout(feedbackTimer)
        feedbackTimer = null
    }
}

function clearFeedback() {
    clearFeedbackTimer()
    feedback.value = null
}

function armFeedbackTimer(result) {
    clearFeedbackTimer()
    if (!result?.autoDismiss) return
    feedbackTimer = setTimeout(() => {
        feedback.value = null
        feedbackTimer = null
    }, SUCCESS_HINT_DURATION_MS)
}

function invalidatePreview() {
    previewSeq += 1
    preview.value = null
    previewKey.value = ''
    previewLoading.value = false
}

function clockTime(date = new Date()) {
    const pad = value => String(value).padStart(2, '0')
    return `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

function appendRecentResults(items, result) {
    const source = Array.isArray(items) && items.length
        ? items
        : [{
            outcome: result.kind === 'success' ? 'SUCCESS' : 'FAILED',
            failReason: result.reasons[0] || result.detail || result.title
        }]
    const submittedAt = clockTime()
    const rows = source.map((item) => {
        const outcome = item?.outcome || (result.kind === 'success' ? 'SUCCESS' : 'FAILED')
        const meta = outcomeMeta(outcome)
        const checkTime = formatDateTime(item?.checkTime)
        const statusClass = outcome === 'SUCCESS'
            ? 'is-success'
            : outcome === 'FAILED' ? 'is-failure' : 'is-skipped'
        return {
            id: `${Date.now()}-${submitSeq}-${recentSeq++}`,
            label: meta.label,
            statusClass,
            ticketId: item?.ticketId ?? null,
            orderId: item?.orderId ?? null,
            reason: outcome === 'SUCCESS'
                ? '核验通过'
                : (item?.failReason || result.reasons[0] || result.detail || '未提供原因'),
            time: checkTime === '—' ? submittedAt : checkTime
        }
    })
    recentResults.value = [...rows, ...recentResults.value].slice(0, 5)
}

async function focusInput({ select = false } = {}) {
    await nextTick()
    const input = codeInputRef.value?.input
    if (!input) return
    input.setAttribute('data-checkin-input', 'true')
    input.focus()
    if (select && typeof input.select === 'function') input.select()
}

async function loadSummary(scheduleId) {
    const seq = ++summarySeq
    if (!scheduleId) {
        summary.value = null
        summaryError.value = ''
        summaryLoading.value = false
        return
    }
    summaryLoading.value = true
    summaryError.value = ''
    try {
        const res = await sellerCheckInApi.summary(scheduleId)
        if (seq === summarySeq) summary.value = res.data || null
    } catch {
        if (seq === summarySeq) {
            summary.value = null
            summaryError.value = '汇总暂不可用'
        }
    } finally {
        if (seq === summarySeq) summaryLoading.value = false
    }
}

async function loadSchedules() {
    const seq = ++scheduleSeq
    try {
        const res = await sellerCheckInApi.schedules()
        if (seq !== scheduleSeq) return
        const list = Array.isArray(res.data) ? res.data : []
        schedules.value = list
        const preferred = selectedScheduleId.value ?? route.query.scheduleId
        const nextId = pickDefaultScheduleId(list, preferred)
        if (nextId === null || String(nextId) !== String(selectedScheduleId.value)) {
            selectedScheduleId.value = nextId
        }
    } catch (e) {
        if (seq === scheduleSeq) ElMessage.error(e?.message || '加载班次失败')
    }
}

async function refreshSchedules() {
    await loadSchedules()
}

function goRecords() {
    // 本页同时挂在 /seller/check-in 与 /admin/check-in：记录页要留在同一布局下
    router.push({
        path: layoutPath(route.path, '/check-ins'),
        query: selectedScheduleId.value ? { scheduleId: String(selectedScheduleId.value) } : {}
    })
}

function clearResult() {
    submitResult.value = null
}

async function handlePreview() {
    if (previewLoading.value || submitting.value) return
    const check = buildCheckInPayload(selectedScheduleId.value, mode.value, rawInput.value)
    if (!check.ok) {
        ElMessage.warning(check.message)
        focusInput({ select: true })
        return
    }
    const seq = ++previewSeq
    clearFeedback()
    submitResult.value = null
    preview.value = null
    previewKey.value = ''
    previewLoading.value = true
    try {
        const res = await sellerCheckInApi.preview(check.payload)
        if (seq !== previewSeq) return
        preview.value = res.data || null
        previewKey.value = preview.value ? check.key : ''
    } catch (e) {
        if (seq !== previewSeq) return
        preview.value = null
        previewKey.value = ''
        feedback.value = {
            kind: 'failure',
            alertType: 'error',
            autoDismiss: false,
            title: '预览查询失败',
            detail: e?.message || '预览查询失败',
            reasons: []
        }
        focusInput({ select: true })
    } finally {
        if (seq === previewSeq) previewLoading.value = false
    }
}

async function handleSubmit() {
    if (submitting.value) return
    const check = buildCheckInPayload(selectedScheduleId.value, mode.value, rawInput.value)
    if (!check.ok) {
        ElMessage.warning(check.message)
        focusInput({ select: true })
        return
    }
    previewSeq += 1
    const seq = ++submitSeq
    previewLoading.value = false
    clearFeedback()
    submitResult.value = null
    submitting.value = true
    try {
        const res = await sellerCheckInApi.submit(check.payload)
        if (seq !== submitSeq) return
        const data = res.data || {}
        submitResult.value = data
        preview.value = null
        previewKey.value = ''
        const result = classifySubmitResult(data)
        feedback.value = result
        armFeedbackTimer(result)
        appendRecentResults(data.items, result)
        rawInput.value = ''
        focusInput()
        if (result.kind === 'success' || result.kind === 'partial') {
            await loadSummary(selectedScheduleId.value)
        }
    } catch (e) {
        if (seq !== submitSeq) return
        feedback.value = {
            kind: 'failure',
            alertType: 'error',
            autoDismiss: false,
            title: '检票请求失败',
            detail: e?.message || '检票请求失败',
            reasons: []
        }
        focusInput({ select: true })
    } finally {
        if (seq === submitSeq) submitting.value = false
    }
}

function handleShortcut(event) {
    const action = resolveShortcutAction(event, {
        hasOpenDialog: hasVisibleElementOverlay(),
        allowEnter: !submitting.value && !previewLoading.value,
        matchesPreview: matchesPreview.value
    })
    if (!action) return
    event.preventDefault()
    if (action === 'GO_SELL') {
        // 管理端没有代售开票页：跳 /seller/sell 会整页切成售票员布局，这里直接不响应
        if (canGoSell(route.path)) router.push('/seller/sell')
    } else if (action === 'FOCUS_CHECKIN') {
        focusInput({ select: true })
    } else if (action === 'PREVIEW') {
        handlePreview()
    } else if (action === 'SUBMIT') {
        handleSubmit()
    }
}

watch(selectedScheduleId, (id) => {
    invalidatePreview()
    submitSeq += 1
    submitting.value = false
    submitResult.value = null
    clearFeedback()
    summary.value = null
    summaryError.value = ''
    loadSummary(id)
})

watch(mode, () => {
    invalidatePreview()
    focusInput({ select: true })
})

watch(rawInput, () => {
    invalidatePreview()
})

onMounted(async () => {
    window.addEventListener('keydown', handleShortcut)
    await focusInput()
    await loadSchedules()
})

onBeforeUnmount(() => {
    window.removeEventListener('keydown', handleShortcut)
    clearFeedbackTimer()
    scheduleSeq += 1
    summarySeq += 1
    previewSeq += 1
    submitSeq += 1
})
</script>

<template>
    <div class="card checkin-page">
        <div class="page-head">
            <h2 class="page-title">检票核验</h2>
            <div class="page-actions">
                <el-button @click="goRecords">查看本班次记录</el-button>
                <el-button @click="refreshSchedules">刷新班次</el-button>
            </div>
        </div>

        <div class="field-block">
            <span class="field-label">检票班次</span>
            <el-select
                v-model="selectedScheduleId"
                class="schedule-select"
                filterable
                placeholder="请选择检票班次"
            >
                <el-option
                    v-for="schedule in schedules"
                    :key="schedule.id"
                    :label="formatScheduleLabel(schedule)"
                    :value="schedule.id"
                />
            </el-select>
        </div>

        <el-descriptions v-if="selectedSchedule" :column="3" border size="small" class="schedule-summary">
            <el-descriptions-item label="航线">
                <span class="route-hero">{{ formatRouteTitle(selectedSchedule.startPort, selectedSchedule.endPort, selectedSchedule.routeName) }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="船舶">{{ selectedSchedule.shipName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="发船时间">{{ formatDateTime(selectedSchedule.departTime) }}</el-descriptions-item>
            <el-descriptions-item label="到达时间">{{ formatDateTime(selectedSchedule.arriveTime) }}</el-descriptions-item>
            <el-descriptions-item label="班次状态">
                <el-tag :type="scheduleStatusTagType(selectedSchedule.status)">
                    {{ selectedSchedule.status || '未知' }}
                </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="检票概况">
                <span v-if="summaryLoading">加载中…</span>
                <div v-else-if="summary" class="checkin-summary-cell">
                    <span>总 <strong>{{ summary.totalSold }}</strong> / 已检 <strong>{{ summary.checkedInCount }}</strong> / 未检 <strong>{{ summary.uncheckedCount }}</strong></span>
                    <el-progress
                        v-if="summary.totalSold > 0"
                        :percentage="Math.min(100, Math.round((summary.checkedInCount * 100) / summary.totalSold))"
                        :stroke-width="6"
                        style="width: 120px"
                    />
                </div>
                <span v-else class="muted">{{ summaryError || '—' }}</span>
            </el-descriptions-item>
        </el-descriptions>

        <div class="verify-panel">
            <el-radio-group v-model="mode" class="mode-switch">
                <el-radio-button :value="INPUT_MODES.TICKET">按票号</el-radio-button>
                <el-radio-button :value="INPUT_MODES.ORDER">按订单号</el-radio-button>
            </el-radio-group>

            <div class="input-row">
                <el-input
                    ref="codeInputRef"
                    v-model="rawInput"
                    class="checkin-input"
                    :placeholder="inputPlaceholder"
                    clearable
                    :input-style="{}"
                />
                <el-button :loading="previewLoading" :disabled="submitting" @click="handlePreview">查询预览</el-button>
                <el-button
                    type="primary"
                    class="submit-button"
                    :loading="submitting"
                    :disabled="previewLoading"
                    @click="handleSubmit"
                >确认检票</el-button>
            </div>
            <div v-if="recentResults.length" class="recent-results" aria-label="本次会话最近核验结果">
                <div class="recent-heading">本次会话最近核验</div>
                <div class="recent-strip">
                    <div
                        v-for="item in recentResults"
                        :key="item.id"
                        class="recent-item"
                        :class="item.statusClass"
                    >
                        <strong>{{ item.label }}</strong>
                        <span class="recent-reason">{{ item.reason }}</span>
                        <time>{{ item.time }}</time>
                    </div>
                </div>
            </div>
            <div class="muted shortcut-tip">
                快捷键：Enter 预览 / 再次 Enter 确认检票，F3 聚焦输入框
                <template v-if="showSellShortcut">，F2 跳转代售开票</template>
            </div>
        </div>

        <el-alert
            v-if="feedback"
            class="checkin-feedback"
            :class="`is-${feedback.kind}`"
            :type="feedback.alertType"
            :title="feedback.title"
            :description="feedback.detail || undefined"
            show-icon
            @close="clearFeedback"
        />

        <section v-if="preview" class="result-section preview-section">
            <div class="section-head">
                <h3>待确认预览</h3>
                <span class="muted">
                    {{ preview.mode === 'ORDER' ? '整单' : '单票' }} · 订单号 {{ preview.orderId ?? '—' }} · 订单状态 {{ preview.orderStatus || '—' }}
                </span>
            </div>
            <div class="count-strip">
                <span>共 {{ preview.totalCount }} 张</span>
                <span>可检 {{ preview.checkableCount }} 张</span>
                <span>不可检 {{ preview.uncheckableCount }} 张</span>
            </div>
            <el-alert
                v-if="preview.checkableCount === 0"
                class="preview-warning"
                type="warning"
                :closable="false"
                title="当前无可检票项；如继续点击“确认检票”，将按规则记录失败明细。"
                show-icon
            />
            <el-alert
                v-else-if="preview.mode === 'ORDER' && preview.uncheckableCount > 0"
                class="preview-warning"
                type="warning"
                :closable="false"
                title="整单核验仅放行可检船票，跨班次或已退票/已检票等不可检项将自动跳过（SKIPPED）。"
                show-icon
            />
            <el-table :data="preview.items || []" border size="small" empty-text="暂无预览明细">
                <el-table-column prop="ticketId" label="票号" min-width="90" />
                <el-table-column prop="orderId" label="订单号" min-width="90" />
                <el-table-column prop="scheduleId" label="所属班次" min-width="90" />
                <el-table-column prop="seatNo" label="座位号" min-width="80" />
                <el-table-column prop="passengerName" label="乘船人" min-width="100" />
                <el-table-column label="票状态" min-width="100">
                    <template #default="{ row }">
                        <el-tag :type="ticketStatusTagType(row.ticketStatus)">{{ row.ticketStatus || '未知' }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="可检状态" min-width="100">
                    <template #default="{ row }">{{ row.checkable ? '可检票' : '不可检' }}</template>
                </el-table-column>
                <el-table-column label="不可检原因" min-width="120">
                    <template #default="{ row }">{{ row.failReason || '—' }}</template>
                </el-table-column>
            </el-table>
        </section>

        <section v-if="submitResult" class="result-section submit-section">
            <div class="section-head">
                <h3>最近一次检票结果</h3>
                <el-button link type="primary" @click="clearResult">清空结果</el-button>
            </div>
            <div class="count-strip">
                <span>{{ submitResult.mode === 'ORDER' ? '整单' : '单票' }}</span>
                <span>订单号 {{ submitResult.orderId ?? '—' }}</span>
                <span>订单状态 {{ submitResult.orderStatus || '—' }}</span>
                <span>检票员 {{ formatSeller(submitResult.seller) }}</span>
                <span>成功 {{ submitResult.successCount }} / 失败 {{ submitResult.failedCount }} / 跳过 {{ submitResult.skippedCount }}</span>
            </div>
            <el-table :data="submitResult.items || []" border size="small" empty-text="暂无检票明细">
                <el-table-column label="流水号" min-width="90">
                    <template #default="{ row }">{{ row.checkInId ?? '—' }}</template>
                </el-table-column>
                <el-table-column prop="ticketId" label="票号" min-width="90" />
                <el-table-column prop="orderId" label="订单号" min-width="90" />
                <el-table-column prop="scheduleId" label="所属班次" min-width="90" />
                <el-table-column prop="seatNo" label="座位号" min-width="80" />
                <el-table-column prop="passengerName" label="乘船人" min-width="100" />
                <el-table-column label="最新票状态" min-width="100">
                    <template #default="{ row }">
                        <el-tag :type="ticketStatusTagType(row.ticketStatus)">{{ row.ticketStatus || '未知' }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="核验结果" min-width="100">
                    <template #default="{ row }">
                        <el-tag :type="outcomeMeta(row.outcome).type">{{ outcomeMeta(row.outcome).label }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="失败/跳过原因" min-width="120">
                    <template #default="{ row }">{{ row.failReason || '—' }}</template>
                </el-table-column>
                <el-table-column label="检票时间" min-width="150">
                    <template #default="{ row }">{{ formatDateTime(row.checkTime) }}</template>
                </el-table-column>
            </el-table>
        </section>
    </div>
</template>

<style scoped>
.checkin-page {
    display: flex;
    flex-direction: column;
    gap: 16px;
}

.page-head,
.section-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
}

.page-title {
    margin: 0;
}

.page-actions,
.input-row,
.count-strip {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.field-block {
    display: flex;
    flex-direction: column;
    gap: 6px;
}

.field-label {
    color: #606266;
    font-size: 13px;
}

.schedule-select {
    width: min(100%, 780px);
}

.verify-panel {
    padding: 14px;
    border-radius: 10px;
    background: #f7f9fc;
}

.input-row {
    margin-top: 12px;
}

.checkin-input {
    width: min(100%, 360px);
}

.shortcut-tip {
    margin-top: 8px;
    font-size: 12px;
}

.recent-results {
    margin-top: 12px;
    min-width: 0;
}

.recent-heading {
    margin-bottom: 6px;
    color: var(--ferry-text-muted);
    font-size: 12px;
    font-weight: 600;
}

.recent-strip {
    display: flex;
    align-items: stretch;
    gap: 8px;
    max-width: 100%;
    overflow-x: auto;
    padding-bottom: 2px;
}

.recent-item {
    display: inline-flex;
    flex: 0 0 auto;
    align-items: center;
    gap: 6px;
    max-width: 360px;
    padding: 6px 10px;
    border: 1px solid var(--ferry-border);
    border-radius: 999px;
    font-size: 12px;
    white-space: nowrap;
}

.recent-item strong {
    font-weight: 700;
}

.recent-item time {
    color: var(--ferry-text-muted);
    font-variant-numeric: tabular-nums;
}

.recent-item.is-success {
    border-color: #86D4C9;
    background: var(--ferry-success-bg);
    color: #0F5F59;
}

.recent-item.is-failure {
    border-color: #FCA5A5;
    background: var(--ferry-danger-bg);
    color: #991B1B;
}

.recent-item.is-skipped {
    border-color: #E9CBB5;
    background: var(--ferry-warning-bg);
    color: #92400E;
}

.recent-reason {
    max-width: 180px;
    overflow: hidden;
    text-overflow: ellipsis;
}

.checkin-feedback {
    margin: 0;
}

.result-section {
    border-top: 1px solid #ebeef5;
    padding-top: 14px;
}

.section-head h3 {
    margin: 0;
    font-size: 16px;
}

.count-strip {
    margin: 10px 0;
    color: #606266;
    font-size: 13px;
}

.preview-warning {
    margin-bottom: 10px;
}
</style>
