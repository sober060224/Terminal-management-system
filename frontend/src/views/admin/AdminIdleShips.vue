<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { adminPortApi } from '../../api'
import PortShipMap from '../../components/PortShipMap.vue'
import { formatDateTime } from '../../utils/format'

// 港口空闲船只（docs/api.md §8.7）
// 位置由“航线起止港 + 班次时间”推导；可选排班时段用来判断该船在时段内是否被占用。
const router = useRouter()

const loading = ref(false)
const view = ref(null)
const filters = reactive({ port: '', from: '', to: '' })
let controller = null

const inTransit = computed(() => (view.value && view.value.inTransit) || [])
const unlocated = computed(() => (view.value && view.value.unlocated) || [])
const idleTotal = computed(() => (view.value ? view.value.ports.reduce((sum, p) => sum + (p.idleCount || 0), 0) : 0))

const portOptions = computed(() => {
    const names = new Set()
    if (view.value) {
        ;(view.value.routes || []).forEach(route => {
            if (route.startPort) names.add(route.startPort)
            if (route.endPort) names.add(route.endPort)
        })
        ;(view.value.ports || []).forEach(group => names.add(group.port))
    }
    return Array.from(names)
})

function validateFilters() {
    if (filters.from && !filters.to) return '请同时选择到达时间'
    if (!filters.from && filters.to) return '请同时选择发船时间'
    if (filters.from && filters.to && filters.to <= filters.from) return '到达时间必须晚于发船时间'
    return ''
}

async function load() {
    const invalid = validateFilters()
    if (invalid) {
        ElMessage.warning(invalid)
        return
    }
    controller?.abort()
    const current = new AbortController()
    controller = current
    loading.value = true
    try {
        const params = {}
        if (filters.port) params.port = filters.port
        if (filters.from && filters.to) {
            params.departTime = filters.from
            params.arriveTime = filters.to
        }
        const res = await adminPortApi.idleShips(params, { signal: current.signal })
        if (controller !== current) return
        view.value = res.data || null
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || controller !== current) return
        ElMessage.error(e.message || '加载港口空闲船只失败')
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

function goSchedules() {
    router.push('/admin/schedules')
}

onMounted(load)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
    <div>
        <div class="filter-panel search-card">
            <el-form :inline="true" @submit.prevent="load">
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
                    <el-button type="primary" :loading="loading" @click="load">查询</el-button>
                    <el-button @click="reset">重置</el-button>
                </el-form-item>
            </el-form>
            <div class="muted hint">
                不填时段时按当前时刻显示在港空闲船只；填写时段后，该时段内已有班次的船会进入「占用 / 不可用」。
            </div>
        </div>

        <div class="summary">
            <div class="summary-item"><span class="muted">港口</span><strong>{{ view ? view.ports.length : 0 }}</strong></div>
            <div class="summary-item"><span class="muted">空闲船</span><strong>{{ idleTotal }}</strong></div>
            <div class="summary-item"><span class="muted">在途</span><strong>{{ inTransit.length }}</strong></div>
            <div class="summary-item"><span class="muted">未定位</span><strong>{{ unlocated.length }}</strong></div>
        </div>

        <div class="card block">
            <div class="head">
                <h2 class="page-title">港口空闲船只</h2>
                <div class="head-actions">
                    <el-button type="primary" @click="goSchedules">去安排班次</el-button>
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

        <div class="card block">
            <div class="head">
                <h2 class="page-title">港口与航线示意地图</h2>
                <span class="muted">位置由班次时间推导，非 GPS 定位</span>
            </div>
            <PortShipMap
                v-if="view"
                :ports="view.ports"
                :routes="view.routes"
                :in-transit="view.inTransit"
                :as-of="view.asOf"
            />
            <el-empty v-else description="暂无数据" />
        </div>

        <div class="two-col">
            <div class="card">
                <div class="head">
                    <h2 class="page-title">在途船只</h2>
                    <span class="muted">{{ inTransit.length }} 艘</span>
                </div>
                <el-table :data="inTransit" border size="small" empty-text="当前没有在途船只">
                    <el-table-column prop="shipName" label="船舶" width="100" />
                    <el-table-column label="航线" min-width="150">
                        <template #default="{ row }">
                            {{ row.routeName }}（{{ row.startPort }} → {{ row.endPort }}）
                        </template>
                    </el-table-column>
                    <el-table-column label="进度" width="80">
                        <template #default="{ row }">{{ row.progressPercent }}%</template>
                    </el-table-column>
                    <el-table-column label="发船" width="140">
                        <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                    </el-table-column>
                </el-table>
            </div>
            <div class="card">
                <div class="head">
                    <h2 class="page-title">未定位船只</h2>
                    <span class="muted">{{ unlocated.length }} 艘</span>
                </div>
                <el-table :data="unlocated" border size="small" empty-text="没有未定位船只">
                    <el-table-column prop="shipName" label="船舶" width="110" />
                    <el-table-column prop="status" label="状态" width="80" />
                    <el-table-column label="可排班" width="90">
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
    margin-bottom: 12px;
}

.head .page-title {
    margin-bottom: 0;
}

.head-actions {
    display: flex;
    gap: 10px;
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

@media (max-width: 900px) {
    .two-col {
        grid-template-columns: 1fr;
    }
}
</style>
