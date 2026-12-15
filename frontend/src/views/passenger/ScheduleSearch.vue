<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { scheduleApi } from '../../api'
import {
    computeDurationMin,
    dayDiffLabel,
    formatDateTime,
    formatDuration,
    formatMoney,
    formatPortShort,
    formatRouteParts
} from '../../utils/format'

const route = useRoute()
const router = useRouter()
const STORAGE_KEY = 'ferry.scheduleSearch.filters.v1'
const DEFAULT_SORT = 'departTime'
const SORT_OPTIONS = [
    { value: 'departTime', label: '最早发船' },
    { value: 'duration', label: '耗时最短' },
    { value: 'price', label: '票价最低' },
    { value: 'remainingSeats', label: '余票最多' }
]
const SORT_VALUES = new Set(SORT_OPTIONS.map(option => option.value))
const SHIP_TYPE_OPTIONS = [
    { value: '', label: '全部船型' },
    { value: '高速船', label: '只看高速船' },
    { value: '豪华船', label: '只看豪华船' },
    { value: '普通船', label: '只看普通船' }
]
const PERIOD_OPTIONS = [
    { value: '', label: '全时段' },
    { value: 'morning', label: '早班 00-12' },
    { value: 'afternoon', label: '午班 12-18' },
    { value: 'evening', label: '晚班 18-24' }
]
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
const queryStartPort = typeof route?.query?.startPort === 'string' ? route.query.startPort.trim() : ''
const queryEndPort = typeof route?.query?.endPort === 'string' ? route.query.endPort.trim() : ''
const schedules = ref([])
const loading = ref(false)
const startPort = ref(queryStartPort || (typeof saved.startPort === 'string' ? saved.startPort : ''))
const endPort = ref(queryEndPort || (typeof saved.endPort === 'string' ? saved.endPort : ''))
const departDate = ref(typeof saved.departDate === 'string' ? saved.departDate : '')
const onlyAvailable = ref(saved.onlyAvailable === true)
const sortBy = ref(SORT_VALUES.has(saved.sortBy) ? saved.sortBy : DEFAULT_SORT)
const shipTypeFilter = ref('')
const periodFilter = ref('')

function pad2(value) {
    return String(value).padStart(2, '0')
}

function localDate(offset = 0) {
    const date = new Date()
    date.setHours(12, 0, 0, 0)
    date.setDate(date.getDate() + offset)
    return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`
}

function weekdayLabel(dateText) {
    const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(dateText)
    if (!m) return ''
    return WEEKDAYS[new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]))).getUTCDay()]
}

const calendarStrip = computed(() => {
    const items = [
        { value: '', label: '全部日期', sub: '全部在售', shortDay: '' }
    ]
    const specialLabels = ['今天', '明天', '后天']
    for (let i = 0; i < 14; i += 1) {
        const value = localDate(i)
        const md = value.slice(5).replace('-', '.')
        items.push({
            value,
            label: i < 3 ? specialLabels[i] : weekdayLabel(value),
            sub: i < 3 ? `${weekdayLabel(value)} ${md}` : md,
            shortDay: md
        })
    }
    return items
})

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

function hourOf(value) {
    const text = formatDateTime(value)
    const m = /[ T](\d{2}):\d{2}/.exec(text)
    return m ? Number(m[1]) : null
}

function matchesPeriod(value, period) {
    if (!period) return true
    const hour = hourOf(value)
    if (hour === null) return false
    if (period === 'morning') return hour < 12
    if (period === 'afternoon') return hour >= 12 && hour < 18
    if (period === 'evening') return hour >= 18
    return true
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

function durationOf(schedule) {
    const mins = computeDurationMin(schedule.durationMin, schedule.departTime, schedule.arriveTime)
    return mins === null ? Number.POSITIVE_INFINITY : mins
}

// 供 14 天日期条展示每日在售班次数（跟随起止港、船型、时段、仅看有票联动）
const dateCounts = computed(() => {
    const counts = new Map()
    let total = 0
    for (const schedule of schedules.value) {
        if (startPort.value && schedule.startPort !== startPort.value) continue
        if (endPort.value && schedule.endPort !== endPort.value) continue
        if (shipTypeFilter.value && schedule.shipType !== shipTypeFilter.value) continue
        if (!matchesPeriod(schedule.departTime, periodFilter.value)) continue
        if (onlyAvailable.value && remainingOf(schedule.remainingSeats) <= 0) continue
        total += 1
        const day = dateOf(schedule.departTime)
        if (day) counts.set(day, (counts.get(day) || 0) + 1)
    }
    counts.set('', total)
    return counts
})

const filtered = computed(() => {
    const rows = schedules.value.filter(schedule => {
        if (startPort.value && schedule.startPort !== startPort.value) return false
        if (endPort.value && schedule.endPort !== endPort.value) return false
        if (departDate.value && dateOf(schedule.departTime) !== departDate.value) return false
        if (shipTypeFilter.value && schedule.shipType !== shipTypeFilter.value) return false
        if (!matchesPeriod(schedule.departTime, periodFilter.value)) return false
        if (onlyAvailable.value && remainingOf(schedule.remainingSeats) <= 0) return false
        return true
    })
    return rows.slice().sort((a, b) => {
        if (sortBy.value === 'price') {
            const diff = priceNumberOf(a.price) - priceNumberOf(b.price)
            if (diff !== 0) return diff
        } else if (sortBy.value === 'duration') {
            const diff = durationOf(a) - durationOf(b)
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

function shipTypeTone(shipType) {
    if (shipType === '高速船') return 'fast'
    if (shipType === '豪华船') return 'luxury'
    return 'standard'
}

const displayRows = computed(() => filtered.value.map(schedule => {
    const depart = describeDateTime(schedule.departTime)
    const arrive = schedule.arriveTime ? describeDateTime(schedule.arriveTime) : null
    const remaining = remainingOf(schedule.remainingSeats)
    const money = splitMoney(schedule.price)
    const routeParts = formatRouteParts(schedule.startPort, schedule.endPort, schedule.routeName)
    const durationMin = computeDurationMin(schedule.durationMin, schedule.departTime, schedule.arriveTime)
    const dayDiff = dayDiffLabel(schedule.departTime, schedule.arriveTime)
    return {
        ...schedule,
        departClock: depart.clock,
        departMeta: depart.meta,
        arriveClock: arrive && arrive.clock !== '—' ? arrive.clock : '',
        dayDiff,
        routeFrom: routeParts.from,
        routeTo: routeParts.to,
        durationText: durationMin ? formatDuration(durationMin) : '',
        shipTypeTone: shipTypeTone(schedule.shipType),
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

function selectHotPort(port) {
    if (!startPort.value) {
        startPort.value = port
    } else if (startPort.value === port) {
        startPort.value = ''
    } else if (endPort.value === port) {
        endPort.value = ''
    } else {
        endPort.value = port
    }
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
    shipTypeFilter.value = ''
    periodFilter.value = ''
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
            <div class="head-left">
                <h2 class="page-title head-title">查询班次</h2>
                <span v-if="startPort || endPort" class="route-hero head-route">
                    <span>{{ startPort ? formatPortShort(startPort) : '全部出发港' }}</span>
                    <span class="route-hero-arrow">→</span>
                    <span>{{ endPort ? formatPortShort(endPort) : '全部到达港' }}</span>
                </span>
            </div>
            <div class="head-actions">
                <span class="schedule-count">共 {{ schedules.length }} 个在售班次</span>
                <span v-if="displayRows.length !== schedules.length" class="schedule-hit">
                    当前匹配 {{ displayRows.length }} 班
                </span>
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

            <!-- 12306 风格 14 天横向星期日期条 -->
            <div class="calendar-strip" role="group" aria-label="快捷日期">
                <button
                    v-for="item in calendarStrip"
                    :key="item.value || 'all'"
                    type="button"
                    class="cal-day"
                    :class="{ active: departDate === item.value }"
                    :aria-pressed="departDate === item.value"
                    @click="setQuickDate(item.value)"
                >
                    <span class="cal-label">{{ item.label }}</span>
                    <span class="cal-sub">{{ item.sub }}</span>
                    <span class="cal-count">{{ dateCounts.get(item.value) || 0 }}班</span>
                </button>
            </div>

            <!-- 12306 风格船型、时段、热门港口与排序快捷栏 -->
            <div class="filter-row filter-row-secondary">
                <div class="chip-bar">
                    <div class="chip-group" role="group" aria-label="船型筛选">
                        <button
                            v-for="opt in SHIP_TYPE_OPTIONS"
                            :key="opt.value || 'all-type'"
                            type="button"
                            class="filter-chip"
                            :class="{ active: shipTypeFilter === opt.value }"
                            @click="shipTypeFilter = opt.value"
                        >{{ opt.label }}</button>
                    </div>
                    <div class="chip-group" role="group" aria-label="发船时段">
                        <button
                            v-for="opt in PERIOD_OPTIONS"
                            :key="opt.value || 'all-period'"
                            type="button"
                            class="filter-chip"
                            :class="{ active: periodFilter === opt.value }"
                            @click="periodFilter = opt.value"
                        >{{ opt.label }}</button>
                    </div>
                </div>
                <div class="controls-right">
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
            </div>

            <div v-if="portOptions.length" class="hot-ports">
                <span class="field-label">热门港口</span>
                <button
                    v-for="port in portOptions"
                    :key="port"
                    type="button"
                    class="port-pill"
                    :class="{ active: startPort === port || endPort === port }"
                    @click="selectHotPort(port)"
                >{{ formatPortShort(port) }}</button>
            </div>
        </form>

        <el-empty v-if="!loading && !displayRows.length" :description="emptyText" />

        <!-- 12306 风格高对比度班次卡片流 -->
        <div v-if="loading || displayRows.length" v-loading="loading" class="schedule-list">
            <article
                v-for="row in displayRows"
                :key="row.id"
                class="schedule-card"
                :class="{ 'is-sold-out': row.soldOut }"
            >
                <div class="card-main">
                    <!-- 左侧：发船时刻 + 始发港 -->
                    <div class="leg leg-depart">
                        <div class="time-hero depart-clock">{{ row.departClock }}</div>
                        <div class="port-line">
                            <span class="terminal-badge badge-start">始</span>
                            <strong class="port-name">{{ row.routeFrom }}</strong>
                        </div>
                        <div class="depart-meta">{{ row.departMeta }}</div>
                    </div>

                    <!-- 中部：醒目航线 + 船名船型 + 航程箭头 -->
                    <div class="leg-center">
                        <div class="route-hero card-route">
                            <span>{{ row.routeFrom }}</span>
                            <span class="route-hero-arrow">→</span>
                            <span v-if="row.routeTo">{{ row.routeTo }}</span>
                        </div>
                        <div class="timeline-track">
                            <span class="track-dot" />
                            <span class="track-line" />
                            <span v-if="row.durationText" class="duration-pill">{{ row.durationText }}</span>
                            <span class="track-line" />
                            <span class="track-arrow">▶</span>
                        </div>
                        <div class="vessel-row">
                            <span class="ship-tag">{{ row.shipName || '—' }}</span>
                            <span v-if="row.shipType" class="ship-type-badge" :class="`type-${row.shipTypeTone}`">
                                {{ row.shipType }}
                            </span>
                        </div>
                    </div>

                    <!-- 右中：到达时刻 + 目的港 -->
                    <div class="leg leg-arrive">
                        <div class="time-hero arrive-clock">
                            <template v-if="row.arriveClock">
                                {{ row.arriveClock }}<span v-if="row.dayDiff" class="day-plus">{{ row.dayDiff }}</span>
                            </template>
                            <template v-else>—</template>
                        </div>
                        <div class="port-line">
                            <span class="terminal-badge badge-end">终</span>
                            <strong class="port-name">{{ row.routeTo || '—' }}</strong>
                        </div>
                        <div v-if="row.arriveClock" class="depart-meta">到达 {{ row.arriveClock }}</div>
                    </div>

                    <!-- 最右：醒目暖橙票价 + CTA 购票按钮 -->
                    <div class="leg-action">
                        <div class="price-cell">
                            <span class="price-symbol">¥</span>
                            <strong class="price-amount">{{ row.moneyAmount }}</strong>
                            <span v-if="row.moneyUnit" class="price-unit">{{ row.moneyUnit }}</span>
                        </div>
                        <el-button
                            class="btn-cta-accent buy-button"
                            :disabled="row.soldOut"
                            @click="buy(row)"
                        >
                            {{ row.soldOut ? '已售罄' : '立即购票' }}
                        </el-button>
                    </div>
                </div>

                <!-- 卡片底栏：12306 三色余票编码 + 退改规则透明提示 -->
                <div class="card-foot">
                    <div class="stock-wrap">
                        <span class="stock-pill" :class="`stock-${row.stockTone}`">{{ row.stockLabel }}</span>
                        <span v-if="row.totalSeats" class="capacity-note">共 {{ row.totalSeats }} 座</span>
                    </div>
                    <span class="policy-note">开航前 2 小时免手续费退票 · 1 小时前支持同航线改签</span>
                </div>
            </article>
        </div>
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
    flex-wrap: wrap;
}

.head-left {
    display: flex;
    align-items: center;
    gap: 14px;
    flex-wrap: wrap;
}

.head-title {
    margin: 0;
    color: #074764;
}

.head-route {
    padding: 3px 12px;
    border-radius: 999px;
    background: #FFFFFF;
    border: 1px solid #BFD9E7;
    font-size: 16px;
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
    background: rgba(255, 255, 255, 0.85);
    border: 1px solid #CFE3EC;
    font-size: 13px;
    font-weight: 600;
    white-space: nowrap;
}

.schedule-hit {
    padding: 4px 10px;
    border-radius: 999px;
    color: #B45309;
    background: #FEF3C7;
    border: 1px solid #FDE68A;
    font-size: 12px;
    font-weight: 700;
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
    font-weight: 600;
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

/* 12306 横向 14 天日期条 */
.calendar-strip {
    display: flex;
    gap: 6px;
    overflow-x: auto;
    padding: 2px 2px 6px;
    scrollbar-width: thin;
}

.cal-day {
    flex: 0 0 auto;
    min-width: 78px;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 2px;
    padding: 7px 10px;
    border: 1px solid #D5E3EC;
    border-radius: 8px;
    background: #FFFFFF;
    color: #334155;
    font: inherit;
    cursor: pointer;
    transition: all 0.15s ease;
}

.cal-day:hover {
    border-color: #4B98BD;
    background: #F0F9FD;
}

.cal-day.active {
    border-color: #0B6E99;
    background: #0B6E99;
    color: #FFFFFF;
    box-shadow: 0 2px 6px rgba(11, 110, 153, 0.22);
}

.cal-label {
    font-size: 13px;
    font-weight: 700;
    line-height: 1.2;
}

.cal-sub {
    font-size: 11px;
    opacity: 0.85;
}

.cal-count {
    font-size: 11px;
    font-weight: 600;
    color: #0F766E;
}

.cal-day.active .cal-count {
    color: #CCFBF1;
}

.chip-bar {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.chip-group {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
}

.filter-chip {
    padding: 4px 10px;
    border: 1px solid #D2E1EA;
    border-radius: 6px;
    background: #FFFFFF;
    color: #334155;
    font: inherit;
    font-size: 12px;
    font-weight: 600;
    cursor: pointer;
    transition: all 0.15s ease;
}

.filter-chip:hover {
    border-color: #4B98BD;
    color: #0B6E99;
}

.filter-chip.active {
    border-color: #0B6E99;
    background: #E6F4FA;
    color: #074764;
}

.controls-right {
    display: flex;
    align-items: center;
    gap: 14px;
    flex-wrap: wrap;
}

.switch-field,
.sort-field {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: 13px;
    color: #334155;
}

.hot-ports {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
}

.port-pill {
    padding: 3px 10px;
    border: 1px solid #D8E4EC;
    border-radius: 999px;
    background: #F8FAFC;
    color: #334155;
    font: inherit;
    font-size: 12px;
    font-weight: 600;
    cursor: pointer;
    transition: all 0.15s ease;
}

.port-pill:hover {
    border-color: #0B6E99;
    color: #0B6E99;
}

.port-pill.active {
    border-color: #0B6E99;
    background: #0B6E99;
    color: #FFFFFF;
}

/* 12306 风格高对比度卡片流 */
.schedule-list {
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.schedule-card {
    border: 1px solid #D5E3EC;
    border-radius: 12px;
    background: #FFFFFF;
    box-shadow: 0 1px 4px rgba(15, 23, 42, 0.05);
    overflow: hidden;
    transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.schedule-card:hover {
    border-color: #4B98BD;
    box-shadow: 0 4px 12px rgba(11, 110, 153, 0.1);
}

.schedule-card.is-sold-out {
    background: #F8FAFC;
    opacity: 0.85;
}

.card-main {
    display: grid;
    grid-template-columns: minmax(120px, 1fr) minmax(220px, 1.8fr) minmax(120px, 1fr) minmax(170px, 1.1fr);
    align-items: center;
    gap: 16px;
    padding: 16px 20px 14px;
}

.leg {
    display: flex;
    flex-direction: column;
    gap: 5px;
}

.leg-arrive {
    align-items: flex-start;
}

.depart-clock,
.arrive-clock {
    font-size: 26px;
    font-weight: 800;
    color: #0F172A;
    letter-spacing: -0.02em;
}

.port-line {
    display: inline-flex;
    align-items: center;
    gap: 6px;
}

.terminal-badge {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 18px;
    height: 18px;
    border-radius: 4px;
    font-size: 11px;
    font-weight: 800;
    color: #FFFFFF;
}

.badge-start {
    background: #D97706;
}

.badge-end {
    background: #0F766E;
}

.port-name {
    font-size: 16px;
    font-weight: 800;
    color: #0F172A;
}

.depart-meta {
    font-size: 12px;
    color: #526071;
}

.leg-center {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 6px;
}

.card-route {
    font-size: 17px;
}

.timeline-track {
    width: 100%;
    max-width: 240px;
    display: flex;
    align-items: center;
    gap: 4px;
}

.track-dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: #0B6E99;
    flex-shrink: 0;
}

.track-line {
    flex: 1;
    height: 2px;
    background: linear-gradient(90deg, #93C5DF, #0B6E99);
}

.track-arrow {
    font-size: 9px;
    color: #0B6E99;
    line-height: 1;
    flex-shrink: 0;
}

.duration-pill {
    padding: 1px 8px;
    border-radius: 999px;
    background: #F0F9FD;
    border: 1px solid #C5DFEC;
    color: #074764;
    font-size: 12px;
    font-weight: 700;
    white-space: nowrap;
}

.vessel-row {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
    justify-content: center;
}

.ship-tag {
    padding: 2px 8px;
    border-radius: 4px;
    background: #F1F5F9;
    color: #0F172A;
    font-size: 12px;
    font-weight: 700;
}

.ship-type-badge {
    padding: 2px 7px;
    border-radius: 4px;
    font-size: 11px;
    font-weight: 700;
}

.ship-type-badge.type-fast {
    background: #E6F4FA;
    color: #0B6E99;
}

.ship-type-badge.type-luxury {
    background: #FEF3C7;
    color: #B45309;
}

.ship-type-badge.type-standard {
    background: #CCFBF1;
    color: #0F766E;
}

.leg-action {
    display: flex;
    flex-direction: column;
    align-items: flex-end;
    gap: 10px;
}

.price-cell {
    display: inline-flex;
    align-items: baseline;
    gap: 2px;
    color: #D97706;
    font-variant-numeric: tabular-nums;
}

.price-symbol {
    font-size: 15px;
    font-weight: 800;
}

.price-amount {
    font-size: 25px;
    font-weight: 800;
    line-height: 1;
}

.price-unit {
    font-size: 12px;
    font-weight: 700;
    color: #B45309;
    margin-left: 2px;
}

.buy-button {
    min-width: 108px;
    font-weight: 700;
}

.card-foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 9px 20px;
    background: #F8FBFD;
    border-top: 1px solid #E6EEF4;
    flex-wrap: wrap;
}

.stock-wrap {
    display: inline-flex;
    align-items: center;
    gap: 10px;
}

.stock-pill {
    display: inline-flex;
    align-items: center;
    padding: 2px 10px;
    border-radius: 999px;
    font-size: 13px;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
}

.stock-pill.stock-ok {
    background: #CCFBF1;
    color: #0F766E;
}

.stock-pill.stock-low {
    background: #FEF3C7;
    color: #B45309;
}

.stock-pill.stock-out {
    background: #E2E8F0;
    color: #64748B;
}

.capacity-note,
.policy-note {
    font-size: 12px;
    color: #526071;
}

@media (max-width: 900px) {
    .card-main {
        grid-template-columns: 1fr 1fr;
    }

    .leg-center {
        grid-column: 1 / -1;
        order: 3;
    }

    .leg-action {
        grid-column: 1 / -1;
        order: 4;
        flex-direction: row;
        justify-content: space-between;
        align-items: center;
    }
}
</style>
