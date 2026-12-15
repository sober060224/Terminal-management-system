<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminRouteFareApi } from '../../api'
import { formatMoney } from '../../utils/format'

// 航线票价标准（docs/api.md §8.8）
// 基础价 + 航程附加费 = 标准价；标准价只是排班时的默认票价，管理员在排班弹窗里仍可修改。
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)
const filters = reactive({ port: '' })
let listController = null

const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref(null)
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

const rules = {
    basePrice: [
        { required: true, message: '请填写基础票价', trigger: ['blur', 'change'] },
        { type: 'number', min: 0.01, message: '基础票价必须大于 0', trigger: ['blur', 'change'] }
    ],
    extraFee: [
        { required: true, message: '请填写航程附加费', trigger: ['blur', 'change'] },
        { type: 'number', min: 0, message: '航程附加费不能为负数', trigger: ['blur', 'change'] }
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
        const params = { page: page.value, size: size.value }
        if (filters.port.trim()) params.port = filters.port.trim()
        const res = await adminRouteFareApi.list(params, { signal: controller.signal })
        if (listController !== controller) return
        const data = res.data || {}
        rows.value = data.items || []
        total.value = data.total || 0
        if (data.page) page.value = data.page
        if (data.size) size.value = data.size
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
    page.value = 1
    load()
}

function reset() {
    filters.port = ''
    page.value = 1
    load()
}

function onPageQuery(nextPage, nextSize) {
    page.value = nextPage
    size.value = nextSize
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
    try {
        await ElMessageBox.confirm(
            `确认清除「${row.routeName}」的票价标准吗？已有班次的票价不受影响，之后排班需要手动填写票价。`,
            '清除票价标准',
            { type: 'warning', confirmButtonText: '确认清除', cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    try {
        await adminRouteFareApi.remove(row.routeId)
        ElMessage.success('清除票价标准成功')
        load()
    } catch (e) {
        ElMessage.error(e.message || '清除票价标准失败')
    }
}

onMounted(load)
onBeforeUnmount(() => listController?.abort())
</script>

<template>
    <div>
        <div class="filter-panel search-card">
            <el-form :inline="true" @submit.prevent @keyup.enter="search">
                <el-form-item label="港口">
                    <el-input
                        v-model="filters.port"
                        placeholder="出发港或到达港，如 广州"
                        clearable
                        style="width: 220px"
                    />
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" @click="search">查询</el-button>
                    <el-button @click="reset">重置</el-button>
                </el-form-item>
            </el-form>
            <div class="muted hint">
                标准价 = 基础价 + 航程附加费，航程以航线上的航程时长为准；标准价只用于新增/批量排班时带入默认票价，班次保存的仍是最终票价。
            </div>
        </div>

        <div class="card">
            <div class="head">
                <h2 class="page-title">航线票价标准</h2>
            </div>
            <el-table v-loading="loading" :data="rows" border size="small" empty-text="暂无航线">
                <el-table-column label="航线" min-width="150">
                    <template #default="{ row }">
                        <div>{{ row.routeName }}</div>
                        <div class="muted">{{ row.startPort }} → {{ row.endPort }}</div>
                    </template>
                </el-table-column>
                <el-table-column prop="durationMin" label="航程" width="78">
                    <template #default="{ row }">{{ row.durationMin }} 分钟</template>
                </el-table-column>
                <el-table-column label="基础价" width="110">
                    <template #default="{ row }">{{ row.priced ? formatMoney(row.basePrice) : '—' }}</template>
                </el-table-column>
                <el-table-column label="航程附加费" width="120">
                    <template #default="{ row }">{{ row.priced ? formatMoney(row.extraFee) : '—' }}</template>
                </el-table-column>
                <el-table-column label="标准价" width="110">
                    <template #default="{ row }">{{ row.priced ? formatMoney(row.standardPrice) : '—' }}</template>
                </el-table-column>
                <el-table-column label="状态" width="86">
                    <template #default="{ row }">
                        <el-tag :type="row.priced ? 'success' : 'info'" size="small">
                            {{ row.priced ? '已定价' : '未定价' }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" width="150" fixed="right">
                    <template #default="{ row }">
                        <span class="table-actions">
                            <el-button size="small" @click="openEdit(row)">
                                {{ row.priced ? '编辑' : '设置票价' }}
                            </el-button>
                            <el-button v-if="row.priced" size="small" type="danger" plain @click="clearFare(row)">
                                清除
                            </el-button>
                        </span>
                    </template>
                </el-table-column>
            </el-table>
            <el-pagination
                v-model:current-page="page"
                v-model:page-size="size"
                class="pager"
                layout="total, sizes, prev, pager, next"
                :total="total"
                :page-sizes="[10, 20, 50]"
                @change="onPageQuery"
            />
        </div>

        <el-dialog
            v-model="dialogVisible"
            :title="editing.priced ? '编辑票价标准' : '设置票价标准'"
            width="520px"
            :close-on-click-modal="false"
        >
            <div class="route-info">
                <div class="route-name">{{ editing.routeName }}（{{ editing.startPort }} → {{ editing.endPort }}）</div>
                <div class="muted">航程 {{ editing.durationMin }} 分钟；附加费请按航程手动填写</div>
            </div>
            <el-form ref="formRef" :model="editing" :rules="rules" label-width="110px" class="fare-form">
                <el-form-item label="基础票价" prop="basePrice">
                    <el-input-number
                        v-model="editing.basePrice"
                        :min="0.01"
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
                        :precision="2"
                        :step="10"
                        placeholder="按航程手动填写"
                    />
                    <span class="unit">元</span>
                </el-form-item>
                <el-form-item label="标准价">
                    <span v-if="standardPreview" class="standard">
                        {{ standardPreview }} 元
                        <span class="muted">（基础价 + 航程附加费）</span>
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
.search-card {
    margin-bottom: 14px;
}

.search-card :deep(.el-form-item) {
    margin-bottom: 0;
}

.hint {
    margin-top: 8px;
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

.pager {
    margin-top: 14px;
    justify-content: flex-end;
}

.route-info {
    margin-bottom: 14px;
    padding: 10px 12px;
    border: 1px solid var(--ferry-border);
    border-radius: 8px;
    background: #F6FAFC;
}

.route-name {
    margin-bottom: 4px;
    font-weight: 600;
    color: var(--ferry-text-primary);
}

.fare-form {
    margin-top: 6px;
}

.unit {
    margin-left: 8px;
}

.standard {
    font-weight: 600;
    color: var(--ferry-primary);
}
</style>
