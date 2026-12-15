<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminRouteFareApi } from '../../api'
import { formatDuration, formatMoney, formatMoneyNumber, formatRouteParts, formatRouteTitle } from '../../utils/format'

// 航线票价标准（docs/api.md §8.8）：一次性完整展示全网全部航线（无翻页遮挡）。
// 基础价 + 航程附加费 = 标准价；标准价只是排班时的默认票价，管理员在排班弹窗里仍可修改。
const PAGE_BATCH_SIZE = 100
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const filters = reactive({ port: '' })
let listController = null

const dialogVisible = ref(false)
const submitting = ref(false)
const clearingRouteId = ref(null)
const formRef = ref(null)
const MAX_STANDARD_PRICE = 99999999.99
const editing = reactive({
    routeId: null,
    routeName: '',
    startPort: '',
    endPort: '',
    durationMin: null,
    basePrice: null,
    extraFee: 0,
    priced: false
})

const pricedCount = computed(() => rows.value.filter(r => r.priced).length)
const unpricedCount = computed(() => rows.value.filter(r => !r.priced).length)
const priceRangeText = computed(() => {
    const prices = rows.value
        .filter(r => r.priced && Number.isFinite(Number(r.standardPrice)))
        .map(r => Number(r.standardPrice))
    if (!prices.length) return '—'
    const min = Math.min(...prices)
    const max = Math.max(...prices)
    return min === max
        ? `¥${formatMoneyNumber(min)}`
        : `¥${formatMoneyNumber(min)} – ¥${formatMoneyNumber(max)}`
})

function validateStandardCap(_rule, _value, callback) {
    const base = Number(editing.basePrice)
    const extra = Number(editing.extraFee)
    if (Number.isFinite(base) && Number.isFinite(extra) && base + extra > MAX_STANDARD_PRICE) {
        return callback(new Error('标准票价（基础票价 + 航程附加费）不能超过 99999999.99'))
    }
    callback()
}

const rules = {
    basePrice: [
        { required: true, message: '请填写基础票价', trigger: ['blur', 'change'] },
        { type: 'number', min: 0.01, max: MAX_STANDARD_PRICE, message: '基础票价必须在 0.01–99999999.99 之间', trigger: ['blur', 'change'] },
        { validator: validateStandardCap, trigger: ['blur', 'change'] }
    ],
    extraFee: [
        { required: true, message: '请填写航程附加费', trigger: ['blur', 'change'] },
        { type: 'number', min: 0, max: MAX_STANDARD_PRICE, message: '航程附加费必须在 0–99999999.99 之间', trigger: ['blur', 'change'] },
        { validator: validateStandardCap, trigger: ['blur', 'change'] }
    ]
}

const standardPreview = computed(() => {
    const base = Number(editing.basePrice)
    const extra = Number(editing.extraFee)
    if (editing.basePrice === null || editing.extraFee === null
        || !Number.isFinite(base) || !Number.isFinite(extra)) {
        return ''
    }
    return (Math.round((base + extra) * 100) / 100).toFixed(2)
})

async function load() {
    listController?.abort()
    const controller = new AbortController()
    listController = controller
    loading.value = true
    try {
        const collected = []
        let currentPage = 1
        let expectedTotal = 0
        while (currentPage <= 20) {
            const params = { page: currentPage, size: PAGE_BATCH_SIZE }
            if (filters.port.trim()) params.port = filters.port.trim()
            const res = await adminRouteFareApi.list(params, { signal: controller.signal })
            if (listController !== controller) return
            const data = res.data || {}
            const batch = data.items || []
            expectedTotal = Number(data.total ?? batch.length)
            collected.push(...batch)
            if (collected.length >= expectedTotal || batch.length < PAGE_BATCH_SIZE) break
            currentPage += 1
        }
        rows.value = collected
        total.value = expectedTotal || collected.length
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || listController !== controller) return
        ElMessage.error(e.message || '加载票价标准失败')
    } finally {
        if (listController === controller) {
            listController = null
            loading.value = false
        }
    }
}

function search() {
    load()
}

function reset() {
    filters.port = ''
    load()
}

function openEdit(row) {
    Object.assign(editing, {
        routeId: row.routeId,
        routeName: row.routeName,
        startPort: row.startPort,
        endPort: row.endPort,
        durationMin: row.durationMin,
        basePrice: row.priced ? Number(row.basePrice) : null,
        extraFee: row.priced ? Number(row.extraFee) : 0,
        priced: row.priced
    })
    dialogVisible.value = true
    nextTick(() => formRef.value?.clearValidate())
}

async function submit() {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    submitting.value = true
    try {
        await adminRouteFareApi.save(editing.routeId, {
            basePrice: Number(editing.basePrice),
            extraFee: Number(editing.extraFee)
        })
        ElMessage.success('保存票价标准成功')
        dialogVisible.value = false
        load()
    } catch (e) {
        ElMessage.error(e.message || '保存票价标准失败')
    } finally {
        submitting.value = false
    }
}

async function clearFare(row) {
    if (clearingRouteId.value === row.routeId) return
    try {
        await ElMessageBox.confirm(
            `确认清除「${formatRouteTitle(row.startPort, row.endPort, row.routeName)}」的票价标准吗？已有班次的票价不受影响，之后排班需要手动填写票价。`,
            '清除票价标准',
            { type: 'warning', confirmButtonText: '确认清除', cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    clearingRouteId.value = row.routeId
    try {
        await adminRouteFareApi.remove(row.routeId)
        ElMessage.success('清除票价标准成功')
        load()
    } catch (e) {
        ElMessage.error(e.message || '清除票价标准失败')
    } finally {
        if (clearingRouteId.value === row.routeId) {
            clearingRouteId.value = null
        }
    }
}

onMounted(load)
onBeforeUnmount(() => listController?.abort())
</script>

<template>
    <div class="fare-page">
        <div class="filter-panel search-card">
            <el-form :inline="true" @submit.prevent @keyup.enter="search">
                <el-form-item label="港口">
                    <el-input
                        v-model="filters.port"
                        placeholder="出发港或到达港，如 广州"
                        clearable
                        style="width: 220px"
                        @clear="search"
                    />
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" @click="search">查询</el-button>
                    <el-button @click="reset">重置</el-button>
                </el-form-item>
            </el-form>
            <div class="muted hint">
                标准价 = 基础价 + 航程附加费，全网航线一次性完整展示；标准价用于新增/批量排班时自动带入默认票价。
            </div>
        </div>

        <div class="summary-strip">
            <div class="summary-tile">
                <span class="muted">全网航线</span>
                <strong>{{ total }} 条</strong>
            </div>
            <div class="summary-tile">
                <span class="muted">已定价航线</span>
                <strong class="tone-ok">{{ pricedCount }} 条</strong>
            </div>
            <div class="summary-tile">
                <span class="muted">未定价航线</span>
                <strong :class="unpricedCount ? 'tone-warn' : 'tone-muted'">{{ unpricedCount }} 条</strong>
            </div>
            <div class="summary-tile">
                <span class="muted">标准价区间</span>
                <strong class="money-hero">{{ priceRangeText }}</strong>
            </div>
        </div>

        <div class="card">
            <div class="head">
                <h2 class="page-title">航线票价标准</h2>
                <span class="muted">共展示全部 {{ rows.length }} 条航线</span>
            </div>
            <el-table v-loading="loading" :data="rows" border size="small" empty-text="暂无航线">
                <el-table-column label="航线" min-width="190">
                    <template #default="{ row }">
                        <span class="route-hero">
                            <span>{{ formatRouteParts(row.startPort, row.endPort, row.routeName).from }}</span>
                            <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to" class="route-hero-arrow">→</span>
                            <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to">{{ formatRouteParts(row.startPort, row.endPort, row.routeName).to }}</span>
                        </span>
                    </template>
                </el-table-column>
                <el-table-column prop="durationMin" label="航程" width="110">
                    <template #default="{ row }">
                        <strong class="duration-strong">{{ formatDuration(row.durationMin) }}</strong>
                    </template>
                </el-table-column>
                <el-table-column label="基础价" width="120">
                    <template #default="{ row }">
                        <span class="fare-num">{{ row.priced ? formatMoney(row.basePrice) : '—' }}</span>
                    </template>
                </el-table-column>
                <el-table-column label="航程附加费" width="126">
                    <template #default="{ row }">
                        <span class="fare-num">{{ row.priced ? formatMoney(row.extraFee) : '—' }}</span>
                    </template>
                </el-table-column>
                <el-table-column label="标准价" width="136">
                    <template #default="{ row }">
                        <strong v-if="row.priced" class="money-hero">¥{{ formatMoneyNumber(row.standardPrice) }}</strong>
                        <span v-else class="muted">—</span>
                    </template>
                </el-table-column>
                <el-table-column label="状态" width="96">
                    <template #default="{ row }">
                        <el-tag :type="row.priced ? 'success' : 'info'" size="small">
                            {{ row.priced ? '已定价' : '未定价' }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" width="156" fixed="right">
                    <template #default="{ row }">
                        <span class="table-actions">
                            <el-button size="small" @click="openEdit(row)">
                                {{ row.priced ? '编辑' : '设置票价' }}
                            </el-button>
                            <el-button
                                v-if="row.priced"
                                size="small"
                                type="danger"
                                plain
                                :loading="clearingRouteId === row.routeId"
                                @click="clearFare(row)"
                            >
                                清除
                            </el-button>
                        </span>
                    </template>
                </el-table-column>
            </el-table>
        </div>

        <el-dialog
            v-model="dialogVisible"
            :title="editing.priced ? '编辑票价标准' : '设置票价标准'"
            width="520px"
            :close-on-click-modal="false"
        >
            <div class="route-info">
                <div class="route-hero">
                    {{ formatRouteTitle(editing.startPort, editing.endPort, editing.routeName) }}
                </div>
                <div class="muted">航程 {{ formatDuration(editing.durationMin) }}（{{ editing.durationMin }} 分钟）；附加费请按航程手动填写</div>
            </div>
            <el-form ref="formRef" :model="editing" :rules="rules" label-width="110px" class="fare-form">
                <el-form-item label="基础票价" prop="basePrice">
                    <el-input-number
                        v-model="editing.basePrice"
                        :min="0.01"
                        :max="MAX_STANDARD_PRICE"
                        :precision="2"
                        :step="10"
                        placeholder="基础票价（必须大于 0）"
                    />
                    <span class="unit">元</span>
                </el-form-item>
                <el-form-item label="航程附加费" prop="extraFee">
                    <el-input-number
                        v-model="editing.extraFee"
                        :min="0"
                        :max="MAX_STANDARD_PRICE"
                        :precision="2"
                        :step="10"
                        placeholder="按航程手动填写"
                    />
                    <span class="unit">元</span>
                </el-form-item>
                <el-form-item label="标准价">
                    <span v-if="standardPreview" class="money-hero">
                        ¥{{ standardPreview }}
                        <span class="muted" style="font-size: 12px; font-weight: 400">（基础价 + 航程附加费）</span>
                    </span>
                    <span v-else class="muted">填写基础票价和航程附加费后自动计算</span>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="dialogVisible = false">取消</el-button>
                <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
.fare-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.search-card :deep(.el-form-item) {
    margin-bottom: 0;
}

.hint {
    margin-top: 8px;
}

.summary-strip {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 12px;
}

.summary-tile {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    padding: 12px 16px;
    border: 1px solid var(--ferry-border);
    border-radius: 10px;
    background: #FFFFFF;
}

.summary-tile strong {
    font-size: 20px;
    font-weight: 800;
    color: var(--ferry-primary);
    font-variant-numeric: tabular-nums;
}

.summary-tile strong.tone-ok {
    color: #0F766E;
}

.summary-tile strong.tone-warn {
    color: #B45309;
}

.summary-tile strong.tone-muted {
    color: #64748B;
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

.duration-strong {
    color: #0F172A;
    font-weight: 700;
}

.fare-num {
    font-variant-numeric: tabular-nums;
    font-weight: 600;
    color: #334155;
}

.route-info {
    display: flex;
    flex-direction: column;
    gap: 4px;
    margin-bottom: 14px;
    padding: 10px 12px;
    border: 1px solid var(--ferry-border);
    border-radius: 8px;
    background: #F6FAFC;
}

.fare-form {
    margin-top: 6px;
}

.unit {
    margin-left: 8px;
}

@media (max-width: 900px) {
    .summary-strip {
        grid-template-columns: repeat(2, minmax(0, 1fr));
    }
}
</style>
