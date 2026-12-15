<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { adminPortApi } from '../../api'
import PortShipMap from '../../components/PortShipMap.vue'
import { formatDateTime, formatRouteParts } from '../../utils/format'

// 港口空闲船只（docs/api.md §8.7）
// 位置由“航线起止港 + 班次时间”推导；可选排班时段用来判断该船在时段内是否被占用。
const router = useRouter()

const loading = ref(false)
const view = ref(null)
const filters = reactive({ port: '', from: '', to: '' })
const cachedPorts = ref([])
const showSuspended = ref(false)
const autoRefresh = ref(true)
let controller = null
let timer = null

const inTransit = computed(() => (view.value && view.value.inTransit) || [])
const unlocated = computed(() => (view.value && view.value.unlocated) || [])
const idleTotal = computed(() => (view.value ? view.value.ports.reduce((sum, p) => sum + (p.idleCount || 0), 0) : 0))
const suspendedRouteCount = computed(() =>
    ((view.value && view.value.routes) || []).filter(r => r.status === '停运').length
)

const portOptions = computed(() => {
    const names = new Set(cachedPorts.value)
    if (view.value) {
        ;(view.value.routes || []).forEach(route => {
            if (route.startPort) names.add(route.startPort)
            if (route.endPort) names.add(route.endPort)
        })
        ;(view.value.ports || []).forEach(group => {
            if (group.port) names.add(group.port)
        })
    }
    return Array.from(names)
})

function validateFilters() {
    if (filters.from && !filters.to) return '请同时选择到达时间'
    if (!filters.from && filters.to) return '请同时选择发船时间'
    if (filters.from && filters.to && filters.to <= filters.from) return '到达时间必须晚于发船时间'
    return ''
}

async function load(options) {
    const silent = Boolean(options && typeof options === 'object' && options.silent)
    const invalid = validateFilters()
    if (invalid) {
        if (!silent) ElMessage.warning(invalid)
        return
    }
    controller?.abort()
    const current = new AbortController()
    controller = current
    if (!silent) loading.value = true
    try {
        const params = {}
        if (filters.port) params.port = filters.port
        if (filters.from && filters.to) {
            params.departTime = filters.from
            params.arriveTime = filters.to
        }
        const res = await adminPortApi.idleShips(params, { signal: current.signal })
        if (controller !== current) return
        const data = res.data || null
        view.value = data
        if (!filters.port && data) {
            const set = new Set()
            ;(data.routes || []).forEach(route => {
                if (route.startPort) set.add(route.startPort)
                if (route.endPort) set.add(route.endPort)
            })
            ;(data.ports || []).forEach(group => {
                if (group.port) set.add(group.port)
            })
            cachedPorts.value = Array.from(set)
        }
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || controller !== current) return
        if (!silent) ElMessage.error(e.message || '加载港口空闲船只失败')
    } finally {
        if (controller === current) {
            controller = null
            loading.value = false
        }
    }
}

function reset() {
    filters.port = ''
    filters.from = ''
    filters.to = ''
    load()
}

function shipDetail(ship) {
    const parts = [ship.shipName, ship.shipType, `${ship.totalSeats} 座`, ship.status]
    const text = parts.filter(Boolean).join(' · ')
    return ship.busyReason ? `${text} · ${ship.busyReason}` : text
}

function goSchedules(port) {
    router.push({
        path: '/admin/schedules',
        query: port ? { port } : {}
    })
}

function handleMapAction(payload) {
    if (!payload) return
    if (payload.type === 'admin-schedule' && payload.scheduleId) {
        router.push(`/admin/schedules/${payload.scheduleId}`)
    } else if (payload.type === 'admin-schedules') {
        goSchedules(payload.port)
    }
}

function syncTimer() {
    if (timer) {
        clearInterval(timer)
        timer = null
    }
    if (autoRefresh.value) {
        timer = setInterval(() => {
            if (typeof document !== 'undefined' && document.hidden) return
            load({ silent: true })
        }, 15000)
    }
}

function handleVisibilityChange() {
    if (typeof document !== 'undefined' && !document.hidden && autoRefresh.value) {
        load({ silent: true })
    }
}

watch(autoRefresh, syncTimer)

onMounted(() => {
    load()
    syncTimer()
    if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', handleVisibilityChange)
    }
})
onBeforeUnmount(() => {
    controller?.abort()
    controller = null
    if (timer) {
        clearInterval(timer)
        timer = null
    }
    if (typeof document !== 'undefined') {
        document.removeEventListener('visibilitychange', handleVisibilityChange)
    }
})
</script>

<template>
    <div>
        <div class="filter-panel search-card">
            <el-form :inline="true" @submit.prevent="load()">
                <el-form-item label="港口">
                    <el-select v-model="filters.port" placeholder="全部港口" clearable filterable style="width: 170px">
                        <el-option v-for="name in portOptions" :key="name" :label="name" :value="name" />
                    </el-select>
                </el-form-item>
                <el-form-item label="安排时段">
                    <el-date-picker
                        v-model="filters.from"
                        type="datetime"
                        value-format="YYYY-MM-DDTHH:mm:ss"
                        placeholder="发船时间"
                        style="width: 190px"
                    />
                    <span class="gap">至</span>
                    <el-date-picker
                        v-model="filters.to"
                        type="datetime"
                        value-format="YYYY-MM-DDTHH:mm:ss"
                        placeholder="到达时间"
                        style="width: 190px"
                    />
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" :loading="loading" @click="load()">查询</el-button>
                    <el-button @click="reset">重置</el-button>
                </el-form-item>
            </el-form>
            <div class="muted hint">
                不填时段时按当前时刻显示在港空闲船只；填写时段后，该时段内已有班次的船会进入「占用 / 不可用」。在途状态反映当前时刻位置，不影响未来无重叠时段排班。
            </div>
        </div>

        <div class="summary">
            <div class="summary-item"><span class="muted">{{ filters.port ? '筛选港口' : '港口' }}</span><strong>{{ view ? view.ports.length : 0 }}</strong></div>
            <div class="summary-item"><span class="muted">{{ filters.port ? '该港空闲船' : '空闲船' }}</span><strong>{{ idleTotal }}</strong></div>
            <div class="summary-item"><span class="muted">在途（全网）</span><strong>{{ inTransit.length }}</strong></div>
            <div class="summary-item"><span class="muted">未定位（全网）</span><strong>{{ unlocated.length }}</strong></div>
        </div>

        <div class="card block">
            <div class="head">
                <h2 class="page-title">港口与航线示意地图</h2>
                <div class="head-actions">
                    <el-switch
                        v-if="suspendedRouteCount > 0"
                        v-model="showSuspended"
                        :active-text="`显示停运航线(${suspendedRouteCount})`"
                    />
                    <el-switch v-model="autoRefresh" active-text="实时同步 (15s)" />
                </div>
            </div>
            <PortShipMap
                v-if="view"
                mode="ADMIN"
                :ports="view.ports"
                :routes="view.routes"
                :in-transit="view.inTransit"
                :as-of="view.asOf"
                :selected-port="filters.port"
                :show-suspended="showSuspended"
                @action="handleMapAction"
                @need-sync="load({ silent: true })"
            />
            <el-empty v-else description="暂无数据" />
        </div>

        <div class="card block">
            <div class="head">
                <h2 class="page-title">港口空闲船只</h2>
                <div class="head-actions">
                    <el-button type="primary" @click="goSchedules(filters.port)">去安排班次</el-button>
                </div>
            </div>
            <el-table
                v-loading="loading"
                :data="view ? view.ports : []"
                border
                size="small"
                empty-text="暂无港口数据"
            >
                <el-table-column prop="port" label="港口" width="140" />
                <el-table-column label="空闲船只" min-width="230">
                    <template #default="{ row }">
                        <div v-if="row.idleShips && row.idleShips.length" class="tags">
                            <el-tooltip
                                v-for="ship in row.idleShips"
                                :key="ship.id"
                                :content="shipDetail(ship)"
                                placement="top"
                            >
                                <el-tag type="success" size="small">{{ ship.shipName }}</el-tag>
                            </el-tooltip>
                        </div>
                        <span v-else class="muted">暂无</span>
                    </template>
                </el-table-column>
                <el-table-column label="占用 / 不可用" min-width="260">
                    <template #default="{ row }">
                        <div v-if="row.busyShips && row.busyShips.length" class="tags">
                            <el-tooltip
                                v-for="ship in row.busyShips"
                                :key="ship.id"
                                :content="shipDetail(ship)"
                                placement="top"
                            >
                                <el-tag type="info" size="small">
                                    {{ ship.shipName }} · {{ ship.busyReason || ship.status }}
                                </el-tag>
                            </el-tooltip>
                        </div>
                        <span v-else class="muted">—</span>
                    </template>
                </el-table-column>
            </el-table>
        </div>

        <div class="two-col">
            <div class="card">
                <div class="head">
                    <h2 class="page-title">在途船只</h2>
                    <span class="muted">{{ inTransit.length }} 艘</span>
                </div>
                <el-table :data="inTransit" border size="small" empty-text="当前没有在途船只">
                    <el-table-column prop="shipName" label="船舶" width="96" />
                    <el-table-column label="航线" min-width="150">
                        <template #default="{ row }">
                            <span class="route-hero">
                                <span>{{ formatRouteParts(row.startPort, row.endPort, row.routeName).from }}</span>
                                <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to" class="route-hero-arrow">→</span>
                                <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to">{{ formatRouteParts(row.startPort, row.endPort, row.routeName).to }}</span>
                            </span>
                        </template>
                    </el-table-column>
                    <el-table-column label="进度" width="106">
                        <template #default="{ row }">
                            <el-progress :percentage="row.progressPercent ?? 0" :stroke-width="8" status="warning" />
                        </template>
                    </el-table-column>
                    <el-table-column label="发船" width="136">
                        <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                    </el-table-column>
                    <el-table-column label="预计到达" width="136">
                        <template #default="{ row }">{{ formatDateTime(row.arriveTime) }}</template>
                    </el-table-column>
                </el-table>
            </div>
            <div class="card">
                <div class="head">
                    <h2 class="page-title">未定位船只</h2>
                    <span class="muted">{{ unlocated.length }} 艘</span>
                </div>
                <el-table :data="unlocated" border size="small" empty-text="没有未定位船只">
                    <el-table-column prop="shipName" label="船舶" width="104" />
                    <el-table-column prop="shipType" label="船型" width="84" />
                    <el-table-column label="座位数" width="76">
                        <template #default="{ row }">{{ row.totalSeats ? `${row.totalSeats} 座` : '—' }}</template>
                    </el-table-column>
                    <el-table-column prop="status" label="状态" width="76" />
                    <el-table-column label="可排班" width="110">
                        <template #default="{ row }">
                            <el-tag :type="row.idle ? 'success' : 'info'" size="small">
                                {{ row.idle ? '可排班' : (row.busyReason || '不可用') }}
                            </el-tag>
                        </template>
                    </el-table-column>
                </el-table>
                <div class="muted hint">
                    未定位表示该船没有有效班次且未填写定位港；在「船舶管理」填写定位港或排一次班次即可获得位置。
                </div>
            </div>
        </div>
    </div>
</template>

<style scoped>
.search-card {
    margin-bottom: 14px;
}

.search-card :deep(.el-form-item) {
    margin-bottom: 0;
}

.hint {
    margin-top: 8px;
}

.gap {
    margin: 0 6px;
}

.summary {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    margin-bottom: 14px;
}

.summary-item {
    flex: 1 1 140px;
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    padding: 10px 14px;
    border: 1px solid var(--ferry-border);
    border-radius: 10px;
    background: #FFFFFF;
}

.summary-item strong {
    font-size: 20px;
    color: var(--ferry-primary);
}

.block {
    margin-bottom: 14px;
}

.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    flex-wrap: wrap;
    margin-bottom: 12px;
}

.head .page-title {
    margin-bottom: 0;
}

.head-actions {
    display: flex;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
}

.tags {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
}

.two-col {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 14px;
}

@media (max-width: 960px) {
    .two-col {
        grid-template-columns: 1fr;
    }
}
</style>
