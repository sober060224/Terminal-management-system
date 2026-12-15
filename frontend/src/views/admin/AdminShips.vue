<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminShipApi } from '../../api'
import SeatMap from '../../components/SeatMap.vue'
import { seatNumbers } from '../../utils/seatNumbers'

// 船舶管理（docs/api.md §8.3）
// 列表：GET /admin/ships?page&size&name
// 新增/编辑：POST /admin/ships、PUT /admin/ships/{id}；删除：DELETE /admin/ships/{id}

const SHIP_TYPES = ['普通船', '高速船', '豪华船']
const STATUS_OPTIONS = ['正常', '维修', '停用']

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)

const filters = reactive({ name: '' })

const dialogVisible = ref(false)
const dialogMode = ref('create')
const submitting = ref(false)
const formRef = ref(null)
const form = reactive({
    id: null,
    shipName: '',
    homePort: '',
    totalSeats: 120,
    shipType: '普通船',
    description: '',
    status: '正常'
})

// 船名长度前后端统一为 50：后端 AdminForms.ShipForm 与数据库列都是 50，
// 前端原来写 100 会让用户输入到 50 字以上才在提交时被后端拒绝（PR #8 审阅 P3）。
const SHIP_NAME_MAX = 50
const HOME_PORT_MAX = 50

// 船级不可用座位：前端按总座位数生成与乘客端同规则的座位表，点击座位切换可用/不可用。
const blockedSeats = ref(new Set())
const seatMapSeats = computed(() => seatNumbers(form.totalSeats).map(seatNo => ({
    seatId: seatNo,
    seatNo,
    state: blockedSeats.value.has(seatNo) ? '不可用' : '可选'
})))

function toggleSeat(seat) {
    const next = new Set(blockedSeats.value)
    if (next.has(seat.seatNo)) {
        next.delete(seat.seatNo)
    } else {
        next.add(seat.seatNo)
    }
    blockedSeats.value = next
}

// 座位数改小时，把已经超出范围的不可用座位配置清掉，避免提交后才被后端拒绝
watch(() => form.totalSeats, (total) => {
    const valid = new Set(seatNumbers(total))
    if ([...blockedSeats.value].some(seatNo => !valid.has(seatNo))) {
        blockedSeats.value = new Set([...blockedSeats.value].filter(seatNo => valid.has(seatNo)))
    }
})

const rules = {
    shipName: [
        { required: true, message: '船舶名称不能为空', trigger: 'blur' },
        { max: SHIP_NAME_MAX, message: `船舶名称最多 ${SHIP_NAME_MAX} 个字符`, trigger: 'blur' }
    ],
    homePort: [
        { required: true, message: '定位港口不能为空', trigger: 'blur' },
        { max: HOME_PORT_MAX, message: `定位港口最多 ${HOME_PORT_MAX} 个字符`, trigger: 'blur' }
    ],
    totalSeats: [
        { required: true, message: '总座位数不能为空', trigger: 'blur' },
        {
            type: 'integer', min: 1, max: 500,
            message: '总座位数必须在 1–500 之间', trigger: 'blur'
        }
    ],
    shipType: [
        { required: true, message: '请选择船舶类型', trigger: 'change' }
    ],
    description: [{ max: 200, message: '描述最多 200 个字符', trigger: 'blur' }]
}

let listController = null

async function load() {
    listController?.abort()
    const controller = new AbortController()
    listController = controller
    loading.value = true
    try {
        const res = await adminShipApi.list({
            page: page.value,
            size: size.value,
            name: filters.name.trim()
        }, { signal: controller.signal })
        if (listController !== controller) return
        const data = res.data || {}
        rows.value = data.items || []
        total.value = data.total || 0
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || listController !== controller) return
        ElMessage.error(e.message || '加载船舶失败')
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
    filters.name = ''
    page.value = 1
    load()
}

// 改每页条数时 Element Plus 会连带触发 current-change，统一用 change 只加载一次
function onPageQuery(p, s) {
    page.value = p
    size.value = s
    load()
}

function openCreate() {
    dialogMode.value = 'create'
    Object.assign(form, {
        id: null,
        shipName: '',
        homePort: '',
        totalSeats: 120,
        shipType: '普通船',
        description: '',
        status: '正常'
    })
    blockedSeats.value = new Set()
    dialogVisible.value = true
    if (formRef.value) formRef.value.clearValidate()
}

function openEdit(row) {
    dialogMode.value = 'edit'
    Object.assign(form, {
        id: row.id,
        shipName: row.shipName,
        homePort: row.homePort || '',
        totalSeats: row.totalSeats,
        shipType: row.shipType,
        description: row.description || '',
        status: row.status || '正常'
    })
    blockedSeats.value = new Set(row.blockedSeatNos || [])
    dialogVisible.value = true
    if (formRef.value) formRef.value.clearValidate()
}

async function submit() {
    const valid = await formRef.value.validate().catch(() => false)
    if (!valid) return
    submitting.value = true
    try {
        const payload = {
            shipName: form.shipName.trim(),
            homePort: form.homePort.trim(),
            totalSeats: Number(form.totalSeats),
            shipType: form.shipType,
            description: form.description.trim() ? form.description.trim() : null,
            status: form.status,
            blockedSeatNos: seatNumbers(form.totalSeats).filter(seatNo => blockedSeats.value.has(seatNo))
        }
        if (dialogMode.value === 'create') {
            await adminShipApi.create(payload)
            ElMessage.success('新增船舶成功')
        } else {
            await adminShipApi.update(form.id, payload)
            ElMessage.success('修改船舶成功')
        }
        dialogVisible.value = false
        load()
    } catch (e) {
        ElMessage.error(e.message || '保存船舶失败')
    } finally {
        submitting.value = false
    }
}

async function remove(row) {
    try {
        await ElMessageBox.confirm(
            `确认删除船舶「${row.shipName}」？删除后不可恢复。`,
            '删除船舶',
            { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    try {
        await adminShipApi.remove(row.id)
        ElMessage.success('删除船舶成功')
        if (rows.value.length === 1 && page.value > 1) page.value -= 1
        load()
    } catch (e) {
        // 后端 409（船名重复 / 还有未完成班次 / 有历史班次）message 直接展示
        ElMessage.error(e.message || '删除船舶失败')
    }
}

function statusType(status) {
    return { '正常': 'success', '维修': 'warning', '停用': 'info' }[status] || ''
}

onMounted(load)
onBeforeUnmount(() => {
    listController?.abort()
    listController = null
})
</script>

<template>
    <div>
        <div class="filter-panel search-card">
            <el-form :inline="true" @submit.prevent @keyup.enter="search">
                <el-form-item label="船名">
                    <el-input
                        v-model="filters.name"
                        placeholder="模糊搜索"
                        clearable
                        style="width: 200px"
                    />
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" @click="search">搜索</el-button>
                    <el-button @click="reset">重置</el-button>
                </el-form-item>
            </el-form>
        </div>

        <div class="card">
            <div class="head">
                <h2 class="page-title">船舶管理</h2>
                <el-button type="primary" @click="openCreate">新增船舶</el-button>
            </div>

            <el-table v-loading="loading" :data="rows" border empty-text="暂无船舶">
                <el-table-column prop="id" label="ID" width="70" />
                <el-table-column prop="shipName" label="船名" min-width="130" />
                <el-table-column prop="homePort" label="定位港" min-width="100">
                    <template #default="{ row }">{{ row.homePort || '—' }}</template>
                </el-table-column>
                <el-table-column prop="totalSeats" label="总座位数" width="100" />
                <el-table-column prop="shipType" label="船型" width="100" />
                <el-table-column label="描述" min-width="180">
                    <template #default="{ row }">
                        <span class="muted">{{ row.description || '—' }}</span>
                    </template>
                </el-table-column>
                <el-table-column label="状态" width="90">
                    <template #default="{ row }">
                        <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" width="140" fixed="right">
                    <template #default="{ row }">
                        <div class="table-actions">
                            <el-button size="small" type="primary" plain @click="openEdit(row)">编辑</el-button>
                            <el-button size="small" type="danger" plain @click="remove(row)">删除</el-button>
                        </div>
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
            :title="dialogMode === 'create' ? '新增船舶' : '编辑船舶'"
            width="760px"
            :close-on-click-modal="false"
        >
            <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
                <el-form-item label="船名" prop="shipName">
                    <el-input
                        v-model="form.shipName"
                        placeholder="如：粤港01"
                        :maxlength="SHIP_NAME_MAX"
                        show-word-limit
                    />
                </el-form-item>
                <el-form-item label="定位港" prop="homePort">
                    <el-input
                        v-model="form.homePort"
                        placeholder="如：广州港"
                        :maxlength="HOME_PORT_MAX"
                        show-word-limit
                    />
                    <div class="muted port-tip">
                        新建船舶时填写当前所在港口；没有班次时按定位港显示位置，有班次时优先按班次推导。
                    </div>
                </el-form-item>
                <el-form-item label="总座位数" prop="totalSeats">
                    <el-input-number v-model="form.totalSeats" :min="1" :max="500" :step="10" />
                    <span class="muted unit">个（1–500）</span>
                </el-form-item>
                <el-form-item label="座位图">
                    <div class="seat-config">
                        <div class="muted seat-tip">
                            点击座位可在「可选 / 不可用」之间切换；当前不可用 {{ blockedSeats.size }} 座。
                            新班次会按这里的配置生成座位，已售或已锁定的座位不能设为不可用。
                        </div>
                        <SeatMap :seats="seatMapSeats" configurable @toggle="toggleSeat" />
                    </div>
                </el-form-item>
                <el-form-item label="船型" prop="shipType">
                    <el-select v-model="form.shipType" placeholder="请选择船型" style="width: 100%">
                        <el-option v-for="t in SHIP_TYPES" :key="t" :label="t" :value="t" />
                    </el-select>
                </el-form-item>
                <el-form-item label="描述" prop="description">
                    <el-input
                        v-model="form.description"
                        type="textarea"
                        :rows="3"
                        maxlength="200"
                        show-word-limit
                        placeholder="船舶说明（选填）"
                    />
                </el-form-item>
                <el-form-item label="状态" prop="status">
                    <el-radio-group v-model="form.status">
                        <el-radio v-for="s in STATUS_OPTIONS" :key="s" :value="s">{{ s }}</el-radio>
                    </el-radio-group>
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

.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 14px;
}

.head .page-title {
    margin-bottom: 0;
}

.pager {
    margin-top: 14px;
    justify-content: flex-end;
}

.unit {
    margin-left: 8px;
}

.port-tip {
    margin-top: 4px;
    line-height: 1.4;
}

.seat-config {
    width: 100%;
}

.seat-tip {
    margin-bottom: 8px;
    line-height: 1.5;
}
</style>
