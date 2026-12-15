<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { portApi, sellerPortApi } from '../api'
import PortShipMap from '../components/PortShipMap.vue'
import { formatDateTime, formatMoney, formatMoneyNumber, formatRouteParts } from '../utils/format'

/**
 * 乘客端（/ports）与售票员端（/seller/ports）共用的实时航线态势图页面。
 * 严格按 route.meta.mapRole 分流接口与功能，杜绝权限越界：
 * - PASSENGER：GET /api/ports/map，仅公开运营态与可售余票，支持一键查票/购票；
 * - SELLER：GET /api/seller/ports/map，额外展示已售/余票/已检统计，支持跳代售开票/检票核验。
 */
const route = useRoute()
const router = useRouter()

const mapRole = computed(() => (route.meta?.mapRole === 'SELLER' ? 'SELLER' : 'PASSENGER'))
const isSeller = computed(() => mapRole.value === 'SELLER')
const pageTitle = computed(() => (isSeller.value ? '航线态势' : '航线地图'))

const loading = ref(false)
const view = ref(null)
const selectedPort = ref('')
const cachedPorts = ref([])
const autoRefresh = ref(true)
let controller = null
let timer = null

const inTransit = computed(() => view.value?.inTransit || [])
const portGroups = computed(() => view.value?.ports || [])

const dockedTotal = computed(() =>
    portGroups.value.reduce((sum, p) => sum + (p.dockedCount || 0), 0)
)
const upcomingTotal = computed(() =>
    portGroups.value.reduce((sum, p) => sum + (p.upcomingCount || 0), 0)
)

const portOptions = computed(() => {
    const names = new Set(cachedPorts.value)
    if (view.value) {
        ;(view.value.routes || []).forEach(r => {
            if (r.startPort) names.add(r.startPort)
            if (r.endPort) names.add(r.endPort)
        })
        ;(view.value.ports || []).forEach(g => {
            if (g.port) names.add(g.port)
        })
    }
    return Array.from(names)
})

const flatUpcoming = computed(() => {
    const list = []
    portGroups.value.forEach(group => {
        ;(group.upcomingSchedules || []).forEach(sc => list.push(sc))
    })
    return list.sort((a, b) => String(a.departTime).localeCompare(String(b.departTime)))
})

async function load(options) {
    const silent = Boolean(options && typeof options === 'object' && options.silent)
    controller?.abort()
    const current = new AbortController()
    controller = current
    if (!silent) loading.value = true
    try {
        const params = {}
        if (selectedPort.value) params.port = selectedPort.value
        const api = isSeller.value ? sellerPortApi : portApi
        const res = await api.liveMap(params, { signal: current.signal })
        if (controller !== current) return
        const data = res.data || null
        view.value = data
        if (!selectedPort.value && data) {
            const set = new Set()
            ;(data.routes || []).forEach(r => {
                if (r.startPort) set.add(r.startPort)
                if (r.endPort) set.add(r.endPort)
            })
            ;(data.ports || []).forEach(g => {
                if (g.port) set.add(g.port)
            })
            cachedPorts.value = Array.from(set)
        }
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || controller !== current) return
        if (!silent) ElMessage.error(e.message || '加载航线实时态势失败')
    } finally {
        if (controller === current) {
            controller = null
            loading.value = false
        }
    }
}

function reset() {
    selectedPort.value = ''
    load()
}

function handleMapAction(payload) {
    if (!payload) return
    if (payload.type === 'passenger-buy' && payload.scheduleId) {
        router.push(`/schedule/${payload.scheduleId}`)
    } else if (payload.type === 'passenger-search') {
        router.push({ path: '/', query: payload.port ? { startPort: payload.port } : {} })
    } else if (payload.type === 'seller-sell') {
        router.push('/seller/sell')
    } else if (payload.type === 'seller-checkin') {
        router.push({
            path: '/seller/check-in',
            query: payload.scheduleId ? { scheduleId: String(payload.scheduleId) } : {}
        })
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
watch(mapRole, () => {
    selectedPort.value = ''
    cachedPorts.value = []
    load()
})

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
    <div class="live-map-page">
        <div class="filter-panel search-card">
            <div class="filter-bar">
                <div class="filter-left">
                    <span class="field-label">港口筛选</span>
                    <el-select
                        v-model="selectedPort"
                        placeholder="全部运营港口"
                        clearable
                        filterable
                        style="width: 180px"
                        @change="load()"
                    >
                        <el-option v-for="name in portOptions" :key="name" :label="name" :value="name" />
                    </el-select>
                    <el-button type="primary" :loading="loading" @click="load()">刷新</el-button>
                    <el-button @click="reset">重置</el-button>
                </div>
                <div class="filter-right">
                    <el-switch v-model="autoRefresh" active-text="实时同步 (15s)" />
                </div>
            </div>
            <div class="muted hint">
                <template v-if="isSeller">
                    实时展示正常运营航线、正在航行中的船只进度与近期班次售检票概况（不含停运航线与维修船舶）。
                </template>
                <template v-else>
                    实时查看珠江口运营航线、航行中的客轮进度与各港近期可售班次，点击航船或港口可快速购票。
                </template>
            </div>
        </div>

        <div class="summary">
            <div class="summary-item">
                <span class="muted">{{ selectedPort ? '筛选港口' : '运营港口' }}</span>
                <strong>{{ portGroups.length }}</strong>
            </div>
            <div class="summary-item">
                <span class="muted">在途航船（全网）</span>
                <strong>{{ inTransit.length }}</strong>
            </div>
            <div class="summary-item">
                <span class="muted">{{ selectedPort ? '该港在泊船' : '在泊正常船' }}</span>
                <strong>{{ dockedTotal }}</strong>
            </div>
            <div class="summary-item">
                <span class="muted">{{ selectedPort ? '该港近期可售' : '近期可售班次' }}</span>
                <strong>{{ upcomingTotal }}</strong>
            </div>
        </div>

        <div class="card block">
            <div class="head">
                <h2 class="page-title">{{ pageTitle }}</h2>
                <div class="head-actions">
                    <el-button v-if="isSeller" type="primary" @click="router.push('/seller/sell')">代售开票</el-button>
                    <el-button v-else type="primary" @click="router.push('/')">查询全部班次</el-button>
                </div>
            </div>
            <PortShipMap
                v-if="view"
                :mode="mapRole"
                :ports="portGroups"
                :routes="view.routes"
                :in-transit="inTransit"
                :as-of="view.asOf"
                :selected-port="selectedPort"
                @action="handleMapAction"
                @need-sync="load({ silent: true })"
            />
            <el-empty v-else v-loading="loading" description="暂无航线态势数据" />
        </div>

        <div class="two-col">
            <div class="card">
                <div class="head">
                    <h2 class="page-title">正在航行中的船只</h2>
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
                    <el-table-column label="进度" width="110">
                        <template #default="{ row }">
                            <el-progress :percentage="row.progressPercent ?? 0" :stroke-width="8" status="warning" />
                        </template>
                    </el-table-column>
                    <el-table-column label="预计到达" width="140">
                        <template #default="{ row }">{{ formatDateTime(row.arriveTime) }}</template>
                    </el-table-column>
                    <el-table-column v-if="isSeller" label="售 / 检" width="108">
                        <template #default="{ row }">
                            {{ row.soldSeats ?? 0 }} / {{ row.checkedInCount ?? 0 }}
                        </template>
                    </el-table-column>
                </el-table>
            </div>

            <div class="card">
                <div class="head">
                    <h2 class="page-title">近期可售班次</h2>
                    <span class="muted">{{ flatUpcoming.length }} 班</span>
                </div>
                <el-table :data="flatUpcoming" border size="small" empty-text="暂无近期可售班次">
                    <el-table-column label="航线 / 船舶" min-width="165">
                        <template #default="{ row }">
                            <div class="route-hero">
                                <span>{{ formatRouteParts(row.startPort, row.endPort, row.routeName).from }}</span>
                                <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to" class="route-hero-arrow">→</span>
                                <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to">{{ formatRouteParts(row.startPort, row.endPort, row.routeName).to }}</span>
                            </div>
                            <div class="muted">{{ row.shipName }} · {{ formatDateTime(row.departTime) }}</div>
                        </template>
                    </el-table-column>
                    <el-table-column v-if="!isSeller" label="票价" width="102">
                        <template #default="{ row }"><strong class="money-hero">¥{{ formatMoneyNumber(row.price) }}</strong></template>
                    </el-table-column>
                    <el-table-column label="余票" width="76">
                        <template #default="{ row }">{{ row.remainingSeats ?? 0 }} 座</template>
                    </el-table-column>
                    <el-table-column v-if="isSeller" label="已售 / 已检" width="104">
                        <template #default="{ row }">
                            {{ row.soldSeats ?? 0 }} / {{ row.checkedInCount ?? 0 }}
                        </template>
                    </el-table-column>
                    <el-table-column label="操作" width="94" fixed="right">
                        <template #default="{ row }">
                            <el-button
                                v-if="!isSeller"
                                size="small"
                                class="btn-cta-accent"
                                :disabled="(row.remainingSeats ?? 0) <= 0"
                                @click="router.push(`/schedule/${row.scheduleId}`)"
                            >购票</el-button>
                            <el-button
                                v-else
                                size="small"
                                type="primary"
                                plain
                                @click="router.push({ path: '/seller/check-in', query: { scheduleId: String(row.scheduleId) } })"
                            >去检票</el-button>
                        </template>
                    </el-table-column>
                </el-table>
            </div>
        </div>
    </div>
</template>

<style scoped>
.live-map-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.filter-bar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
}

.filter-left,
.filter-right {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.field-label {
    font-size: 13px;
    color: var(--ferry-text-regular);
    font-weight: 500;
}

.hint {
    margin-top: 8px;
}

.summary {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
}

.summary-item {
    flex: 1 1 150px;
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

.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    margin-bottom: 12px;
}

.head .page-title {
    margin-bottom: 0;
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
