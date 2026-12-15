<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { scheduleApi } from '../../api'
import { formatDateTime, formatMoney } from '../../utils/format'

const router = useRouter()
const STORAGE_KEY = 'ferry.scheduleSearch.filters.v1'
const DEFAULT_SORT = 'departTime'
const SORT_OPTIONS = [
    { value: 'departTime', label: '最早发船' },
    { value: 'price', label: '票价最低' },
    { value: 'remainingSeats', label: '余票最多' }
]
const SORT_VALUES = new Set(SORT_OPTIONS.map(option => option.value))
const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

function readSavedFilters() {
    try {
        const raw = window.sessionStorage.getItem(STORAGE_KEY)
        if (!raw) return {}
        const parsed = JSON.parse(raw)
        return parsed && typeof parsed === 'object' ? parsed : {}
    } catch {
        return {}
    }
}

const saved = readSavedFilters()
const schedules = ref([])
const loading = ref(false)
const startPort = ref(typeof saved.startPort === 'string' ? saved.startPort : '')
const endPort = ref(typeof saved.endPort === 'string' ? saved.endPort : '')
const departDate = ref(typeof saved.departDate === 'string' ? saved.departDate : '')
const onlyAvailable = ref(saved.onlyAvailable === true)
const sortBy = ref(SORT_VALUES.has(saved.sortBy) ? saved.sortBy : DEFAULT_SORT)

function pad2(value) {
    return String(value).padStart(2, '0')
}

function localDate(offset = 0) {
    const date = new Date()
    date.setHours(12, 0, 0, 0)
    date.setDate(date.getDate() + offset)
    return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`
}

const quickDates = [
    { label: '全部日期', value: '' },
    { label: '今天', value: localDate(0) },
    { label: '明天', value: localDate(1) },
    { label: '后天', value: localDate(2) }
]

const portOptions = computed(() => {
    const ports = new Set()
    for (const schedule of schedules.value) {
        if (schedule.startPort) ports.add(schedule.startPort)
        if (schedule.endPort) ports.add(schedule.endPort)
    }
    return [...ports].sort((a, b) => a.localeCompare(b, 'zh-CN'))
})

function dateOf(value) {
    const text = formatDateTime(value)
    return /^\d{4}-\d{2}-\d{2}/.test(text) ? text.slice(0, 10) : ''
}

function remainingOf(value) {
    const number = Number(value)
    return Number.isFinite(number) ? Math.max(0, number) : 0
}

function priceNumberOf(value) {
    const number = Number(value)
    return Number.isFinite(number) ? number : Number.POSITIVE_INFINITY
}

function timeSortValue(value) {
    const text = formatDateTime(value)
    return text === '—' ? '9999-99-99 99:99' : text
}

const filtered = computed(() => {
    const rows = schedules.value.filter(schedule => {
        if (startPort.value && schedule.startPort !== startPort.value) return false
        if (endPort.value && schedule.endPort !== endPort.value) return false
        if (departDate.value && dateOf(schedule.departTime) !== departDate.value) return false
        if (onlyAvailable.value && remainingOf(schedule.remainingSeats) <= 0) return false
        return true
    })
    return rows.slice().sort((a, b) => {
        if (sortBy.value === 'price') {
            const diff = priceNumberOf(a.price) - priceNumberOf(b.price)
            if (diff !== 0) return diff
        } else if (sortBy.value === 'remainingSeats') {
            const diff = remainingOf(b.remainingSeats) - remainingOf(a.remainingSeats)
            if (diff !== 0) return diff
        }
        return timeSortValue(a.departTime).localeCompare(timeSortValue(b.departTime))
    })
})

function describeDateTime(value) {
    const text = formatDateTime(value)
    if (text === '—') return { clock: '—', meta: '' }
    const match = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})/.exec(text)
    if (!match) return { clock: text, meta: '' }
    const weekday = WEEKDAYS[new Date(Date.UTC(
        Number(match[1]),
        Number(match[2]) - 1,
        Number(match[3])
    )).getUTCDay()]
    return {
        clock: `${match[4]}:${match[5]}`,
        meta: `${weekday} · ${match[2]}-${match[3]}`
    }
}

function splitMoney(value) {
    const formatted = formatMoney(value)
    const separator = formatted.lastIndexOf(' ')
    return separator > 0
        ? { amount: formatted.slice(0, separator), unit: formatted.slice(separator + 1) }
        : { amount: formatted, unit: '' }
}

const displayRows = computed(() => filtered.value.map(schedule => {
    const depart = describeDateTime(schedule.departTime)
    const arrive = schedule.arriveTime ? describeDateTime(schedule.arriveTime) : null
    const remaining = remainingOf(schedule.remainingSeats)
    const money = splitMoney(schedule.price)
    return {
        ...schedule,
        departClock: depart.clock,
        departMeta: depart.meta,
        arriveClock: arrive && arrive.clock !== '—' ? arrive.clock : '',
        moneyAmount: money.amount,
        moneyUnit: money.unit,
        remaining,
        soldOut: remaining <= 0,
        stockTone: remaining >= 10 ? 'ok' : remaining > 0 ? 'low' : 'out',
        stockLabel: remaining >= 10
            ? `余 ${remaining} 张`
            : remaining > 0
                ? `仅剩 ${remaining} 张`
                : '已售罄'
    }
}))

const emptyText = computed(() =>
    schedules.value.length ? '没有符合条件的班次' : '当前没有在售票的班次'
)

let suppressPersist = false

function persistFilters() {
    try {
        window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify({
            startPort: startPort.value,
            endPort: endPort.value,
            departDate: departDate.value,
            onlyAvailable: onlyAvailable.value,
            sortBy: sortBy.value
        }))
    } catch {
        // 浏览器禁用会话存储时仍保持当前页筛选可用
    }
}

function clearPersistedFilters() {
    try {
        window.sessionStorage.removeItem(STORAGE_KEY)
    } catch {
        // 浏览器禁用会话存储时无需额外处理
    }
}

watch(
    [startPort, endPort, departDate, onlyAvailable, sortBy],
    () => {
        if (!suppressPersist) persistFilters()
    },
    { flush: 'sync' }
)

let listController = null

async function load() {
    listController?.abort()
    const controller = new AbortController()
    listController = controller
    loading.value = true
    try {
        const res = await scheduleApi.list({ signal: controller.signal })
        if (listController !== controller) return
        schedules.value = res.data || []
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || listController !== controller) return
        ElMessage.error(e.message || '加载班次失败')
    } finally {
        if (listController === controller) {
            listController = null
            loading.value = false
        }
    }
}

function search() {
    persistFilters()
    load()
}

function swapPorts() {
    const currentStart = startPort.value
    startPort.value = endPort.value
    endPort.value = currentStart
}

function setQuickDate(value) {
    departDate.value = value
}

function buy(schedule) {
    if (remainingOf(schedule.remainingSeats) <= 0) return
    router.push(`/schedule/${schedule.id}`)
}

function reset() {
    suppressPersist = true
    startPort.value = ''
    endPort.value = ''
    departDate.value = ''
    onlyAvailable.value = false
    sortBy.value = DEFAULT_SORT
    suppressPersist = false
    clearPersistedFilters()
}

onMounted(load)
onBeforeUnmount(() => {
    listController?.abort()
    listController = null
})
</script>

<template>
    <div class="card schedule-page">
        <div class="page-head">
            <h2 class="page-title head-title">查询班次</h2>
            <div class="head-actions">
                <span class="schedule-count">共 {{ schedules.length }} 个在售班次</span>
                <el-button plain :loading="loading" @click="load">刷新</el-button>
            </div>
        </div>

        <form class="filter-panel search-filters" @submit.prevent="search">
            <div class="filter-row filter-row-primary">
                <div class="field-group">
                    <span class="field-label">出发港</span>
                    <el-select
                        v-model="startPort"
                        class="port-select"
                        placeholder="全部"
                        aria-label="出发港口"
                        clearable
                        filterable
                    >
                        <el-option v-for="port in portOptions" :key="port" :label="port" :value="port" />
                    </el-select>
                </div>
                <el-button
                    circle
                    class="swap-button"
                    aria-label="互换出发与到达港口"
                    title="互换出发与到达港口"
                    @click="swapPorts"
                >⇄</el-button>
                <div class="field-group">
                    <span class="field-label">到达港</span>
                    <el-select
                        v-model="endPort"
                        class="port-select"
                        placeholder="全部"
                        aria-label="到达港口"
                        clearable
                        filterable
                    >
                        <el-option v-for="port in portOptions" :key="port" :label="port" :value="port" />
                    </el-select>
                </div>
                <div class="field-group">
                    <span class="field-label">出发日期</span>
                    <el-date-picker
                        v-model="departDate"
                        class="date-picker"
                        type="date"
                        value-format="YYYY-MM-DD"
                        format="YYYY-MM-DD"
                        placeholder="全部日期"
                        aria-label="出发日期"
                        clearable
                    />
                </div>
                <div class="row-actions">
                    <el-button type="primary" native-type="submit">查询</el-button>
                    <el-button plain native-type="button" @click="reset">重置</el-button>
                </div>
            </div>

            <div class="filter-row filter-row-secondary">
                <div class="quick-dates" role="group" aria-label="快捷日期">
                    <button
                        v-for="option in quickDates"
                        :key="option.label"
                        type="button"
                        class="quick-date"
                        :class="{ active: departDate === option.value }"
                        :aria-pressed="departDate === option.value"
                        @click="setQuickDate(option.value)"
                    >
                        {{ option.label }}
                    </button>
                </div>
                <div class="switch-field">
                    <el-switch v-model="onlyAvailable" aria-label="仅看有票" />
                    <span>仅看有票</span>
                </div>
                <div class="sort-field">
                    <span class="field-label">排序</span>
                    <el-radio-group v-model="sortBy" size="small">
                        <el-radio-button
                            v-for="option in SORT_OPTIONS"
                            :key="option.value"
                            :value="option.value"
                        >
                            {{ option.label }}
                        </el-radio-button>
                    </el-radio-group>
                </div>
            </div>
        </form>

        <el-empty v-if="!loading && !displayRows.length" :description="emptyText" />

        <el-table v-if="loading || displayRows.length" :data="displayRows" v-loading="loading" border>
            <el-table-column label="发船时刻" min-width="154">
                <template #default="{ row }">
                    <div class="depart-clock">{{ row.departClock }}</div>
                    <div class="depart-meta">
                        {{ row.departMeta }}
                        <span v-if="row.arriveClock"> · 到达 {{ row.arriveClock }}</span>
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="起止港口 / 航线" min-width="190">
                <template #default="{ row }">
                    <div class="route-main">
                        <strong>{{ row.startPort || '—' }}</strong>
                        <span class="route-arrow">→</span>
                        <strong>{{ row.endPort || '—' }}</strong>
                    </div>
                    <div class="route-name">{{ row.routeName || '—' }}</div>
                </template>
            </el-table-column>
            <el-table-column label="执航船舶" min-width="120">
                <template #default="{ row }">
                    <span class="ship-tag">{{ row.shipName || '—' }}</span>
                </template>
            </el-table-column>
            <el-table-column label="票价" width="122">
                <template #default="{ row }">
                    <div class="price-cell">
                        <strong class="price-amount">{{ row.moneyAmount }}</strong>
                        <span v-if="row.moneyUnit" class="price-unit">{{ row.moneyUnit }}</span>
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="余票状态" width="118">
                <template #default="{ row }">
                    <span class="stock-pill" :class="`stock-${row.stockTone}`">{{ row.stockLabel }}</span>
                </template>
            </el-table-column>
            <el-table-column label="操作" width="124" fixed="right">
                <template #default="{ row }">
                    <el-button
                        class="btn-cta-accent buy-button"
                        size="small"
                        :disabled="row.soldOut"
                        @click="buy(row)"
                    >
                        {{ row.soldOut ? '已售罄' : '立即购票' }}
                    </el-button>
                </template>
            </el-table-column>
        </el-table>
    </div>
</template>

<style scoped>
.schedule-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.page-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    padding: 13px 16px;
    border: 1px solid #C7E0EC;
    border-radius: 10px;
    background: linear-gradient(115deg, #E6F4FA 0%, #F5FBFD 62%, #FFFFFF 100%);
}

.head-title {
    margin: 0;
    color: #074764;
}

.head-actions {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.schedule-count {
    padding: 4px 10px;
    border-radius: 999px;
    color: #0B6E99;
    background: rgba(255, 255, 255, 0.72);
    border: 1px solid #CFE3EC;
    font-size: 13px;
    font-weight: 600;
    white-space: nowrap;
}

.search-filters {
    display: flex;
    flex-direction: column;
    gap: 10px;
}

.filter-row {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.filter-row-secondary {
    justify-content: space-between;
    padding-top: 10px;
    border-top: 1px dashed #D5E3EC;
}

.field-group {
    display: flex;
    align-items: center;
    gap: 6px;
}

.field-label {
    color: #526071;
    font-size: 12px;
    white-space: nowrap;
}

.port-select {
    width: 136px;
}

.date-picker {
    width: 150px;
}

.swap-button {
    color: #0B6E99;
    border-color: #BFD9E7;
    background: #FFFFFF;
    font-size: 17px;
    font-weight: 700;
}

.swap-button:hover {
    color: #074764;
    border-color: #4B98BD;
    background: #E6F4FA;
}

.row-actions {
    display: flex;
    gap: 8px;
    margin-left: auto;
}

.quick-dates {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
}

.quick-date {
    padding: 5px 11px;
    border: 1px solid #D2E1EA;
    border-radius: 999px;
    background: #FFFFFF;
    color: #475569;
    font: inherit;
    font-size: 12px;
    cursor: pointer;
    transition: color 0.16s ease, background-color 0.16s ease, border-color 0.16s ease;
}

.quick-date:hover {
    color: #0B6E99;
    border-color: #8CC1D8;
    background: #F5FBFD;
}

.quick-date.active {
    color: #FFFFFF;
    border-color: #0B6E99;
    background: #0B6E99;
    font-weight: 600;
}

.switch-field,
.sort-field {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    color: #334155;
    font-size: 13px;
}

.depart-clock {
    color: #0F172A;
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
    font-size: 18px;
    font-weight: 700;
    line-height: 1.25;
    letter-spacing: 0.02em;
}

.depart-meta {
    margin-top: 2px;
    color: #64748B;
    font-size: 12px;
}

.route-main {
    display: flex;
    align-items: center;
    gap: 6px;
    color: #0F172A;
}

.route-arrow {
    color: #0B6E99;
    font-weight: 700;
}

.route-name {
    margin-top: 2px;
    color: #64748B;
    font-size: 12px;
}

.ship-tag {
    display: inline-block;
    padding: 3px 8px;
    border: 1px solid #E2E8F0;
    border-radius: 6px;
    color: #475569;
    background: #F1F5F9;
    font-size: 12px;
}

.price-cell {
    display: inline-flex;
    align-items: baseline;
    gap: 3px;
    white-space: nowrap;
}

.price-amount {
    color: #B45309;
    font-size: 15px;
    font-weight: 700;
}

.price-unit {
    color: #64748B;
    font-size: 12px;
}

.stock-pill {
    display: inline-flex;
    align-items: center;
    padding: 3px 9px;
    border: 1px solid transparent;
    border-radius: 999px;
    font-size: 12px;
    font-weight: 600;
    white-space: nowrap;
}

.stock-ok {
    color: #0F766E;
    border-color: #99F6E4;
    background: #CCFBF1;
}

.stock-low {
    color: #B45309;
    border-color: #FDE68A;
    background: #FEF3C7;
}

.stock-out {
    color: #B91C1C;
    border-color: #FECACA;
    background: #F1F5F9;
}

.buy-button {
    min-width: 86px;
}

@media (max-width: 768px) {
    .page-head {
        align-items: flex-start;
        flex-direction: column;
    }

    .head-actions {
        width: 100%;
        justify-content: space-between;
    }

    .field-group {
        flex: 1 1 180px;
    }

    .port-select,
    .date-picker {
        flex: 1;
        width: auto;
        min-width: 0;
    }

    .row-actions {
        width: 100%;
        margin-left: 0;
    }

    .row-actions :deep(.el-button) {
        flex: 1;
    }

    .filter-row-secondary {
        align-items: flex-start;
        flex-direction: column;
    }
}

@media (prefers-reduced-motion: reduce) {
    .quick-date {
        transition: none;
    }
}
</style>
