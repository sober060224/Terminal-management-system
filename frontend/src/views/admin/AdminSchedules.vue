<script setup>
import { ref, reactive, computed, nextTick, onMounted, onBeforeUnmount, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminScheduleApi, adminRouteApi, adminShipApi, adminRouteFareApi } from '../../api'
import {
    arriveAt,
    crossesMidnight,
    effectiveArrive,
    expandDates,
    spanDays,
    MAX_BATCH_SPAN,
    composeDepartTime,
    validateScheduleForm,
    validateBatchForm
} from './scheduleRules'
import { formatClock, formatDateTime, formatMoney, formatMoneyNumber, formatRouteParts } from '../../utils/format'

// 班次管理（docs/api.md §8.4）
// 列表：GET /admin/schedules?routeId&shipId&dateFrom&dateTo&status&page&size
// 新增/编辑：POST /admin/schedules、PUT /admin/schedules/{id}
// 批量生成：POST /admin/schedules/batch
// 发布/取消：POST /admin/schedules/{id}/publish、POST /admin/schedules/{id}/cancel

const router = useRouter()

const STATUS_OPTIONS = ['待发布', '售票中', '已发船', '已完成', '已取消']

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)

// 筛选用的航线 / 船舶下拉选项（一次取最多 100 条，后端 size 上限）
const routeOptions = ref([])
const shipOptions = ref([])

const filters = reactive({
    routeId: null,
    shipId: null,
    dateRange: [],
    status: ''
})

// 新增 / 编辑班次
// 票价默认留空：0 元票不再合法（任务书约束「票价大于 0」），让它必须由人填
const formRef = ref(null)
const batchFormRef = ref(null)
const dialogVisible = ref(false)
const dialogMode = ref('create')
const submitting = ref(false)
const form = reactive({
    id: null,
    routeId: null,
    shipId: null,
    departTime: '',
    price: null
})

// 批量生成
const batchVisible = ref(false)
const batchSubmitting = ref(false)
const batchResult = ref(null)
const batchForm = reactive({
    routeId: null,
    shipId: null,
    dateRange: [],
    departTime: '08:00:00',
    price: null
})

// 票价标准（§8.8）：选航线后带入默认票价，管理员仍可修改；未定价时保留手工填写
const priceHint = ref('')
const batchPriceHint = ref('')
const priceAutoFilled = ref(false)
const batchPriceAutoFilled = ref(false)
let fareSeq = 0
let batchFareSeq = 0
let fareController = null
let batchFareController = null

function fareHint(fare) {
    return `已按票价标准带入：基础价 ${formatMoney(fare.basePrice)} + 航程附加费 ${formatMoney(fare.extraFee)}` +
        ` = 标准价 ${formatMoney(fare.standardPrice)}（航程 ${fare.durationMin} 分钟），可修改`
}

function abortFareLookup() {
    fareController?.abort()
    fareController = null
    fareSeq += 1
}

function abortBatchFareLookup() {
    batchFareController?.abort()
    batchFareController = null
    batchFareSeq += 1
}

function onFormPriceInput() {
    priceAutoFilled.value = false
}

function onBatchPriceInput() {
    batchPriceAutoFilled.value = false
}

watch(dialogVisible, (visible) => {
    if (!visible) abortFareLookup()
})

watch(batchVisible, (visible) => {
    if (!visible) abortBatchFareLookup()
})

watch(() => form.routeId, async (routeId) => {
    if (!dialogVisible.value || dialogMode.value !== 'create') return
    abortFareLookup()
    const seq = fareSeq
    if (!routeId) {
        if (priceAutoFilled.value) {
            form.price = null
            priceAutoFilled.value = false
        }
        priceHint.value = ''
        return
    }
    const controller = new AbortController()
    fareController = controller
    try {
        const res = await adminRouteFareApi.lookup(routeId, { signal: controller.signal })
        if (seq !== fareSeq || !dialogVisible.value || dialogMode.value !== 'create') return
        const fare = res.data
        if (fare && fare.priced) {
            form.price = Number(fare.standardPrice)
            priceAutoFilled.value = true
            priceHint.value = fareHint(fare)
        } else {
            if (priceAutoFilled.value) {
                form.price = null
                priceAutoFilled.value = false
            }
            priceHint.value = '该航线尚未设置票价标准，请手工填写，或先到「票价标准」页设置'
        }
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || seq !== fareSeq || !dialogVisible.value || dialogMode.value !== 'create') return
        if (priceAutoFilled.value) {
            form.price = null
            priceAutoFilled.value = false
        }
        priceHint.value = '获取航线票价标准失败，请手工填写或确认票价'
    } finally {
        if (fareController === controller) {
            fareController = null
        }
    }
})

watch(() => batchForm.routeId, async (routeId) => {
    if (!batchVisible.value) return
    abortBatchFareLookup()
    const seq = batchFareSeq
    if (!routeId) {
        if (batchPriceAutoFilled.value) {
            batchForm.price = null
            batchPriceAutoFilled.value = false
        }
        batchPriceHint.value = ''
        return
    }
    const controller = new AbortController()
    batchFareController = controller
    try {
        const res = await adminRouteFareApi.lookup(routeId, { signal: controller.signal })
        if (seq !== batchFareSeq || !batchVisible.value) return
        const fare = res.data
        if (fare && fare.priced) {
            batchForm.price = Number(fare.standardPrice)
            batchPriceAutoFilled.value = true
            batchPriceHint.value = fareHint(fare)
        } else {
            if (batchPriceAutoFilled.value) {
                batchForm.price = null
                batchPriceAutoFilled.value = false
            }
            batchPriceHint.value = '该航线尚未设置票价标准，请手工填写，或先到「票价标准」页设置'
        }
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || seq !== batchFareSeq || !batchVisible.value) return
        if (batchPriceAutoFilled.value) {
            batchForm.price = null
            batchPriceAutoFilled.value = false
        }
        batchPriceHint.value = '获取航线票价标准失败，请手工填写或确认票价'
    } finally {
        if (batchFareController === controller) {
            batchFareController = null
        }
    }
})

function validatePositivePrice(_rule, value, callback) {
    if (value === null || value === undefined || value === '') return callback(new Error('请填写票价'))
    if (!Number.isFinite(Number(value)) || Number(value) <= 0) return callback(new Error('票价必须大于 0'))
    callback()
}

function validateBatchDateRange(_rule, value, callback) {
    if (!Array.isArray(value) || value.length !== 2 || !value[0] || !value[1]) {
        return callback(new Error('请选择日期区间'))
    }
    callback()
}

const formRules = {
    routeId: [{ required: true, message: '请选择航线', trigger: 'change' }],
    shipId: [{ required: true, message: '请选择船舶', trigger: 'change' }],
    departTime: [{ required: true, message: '请选择发船时间', trigger: 'change' }],
    price: [{ required: true, validator: validatePositivePrice, trigger: ['blur', 'change'] }]
}

const batchRules = {
    routeId: [{ required: true, message: '请选择航线', trigger: 'change' }],
    shipId: [{ required: true, message: '请选择船舶', trigger: 'change' }],
    dateRange: [{ required: true, validator: validateBatchDateRange, trigger: 'change' }],
    departTime: [{ required: true, message: '请选择每日发船时刻', trigger: 'change' }],
    price: [{ required: true, validator: validatePositivePrice, trigger: ['blur', 'change'] }]
}

// 发布/取消共用一个在途标志：连点不会重复发请求、不会弹两次报错
const acting = ref(false)

// 选中的航线对象：算预计到达时间要它的 durationMin
const selectedRoute = computed(() =>
    routeOptions.value.find(r => r.id === form.routeId) || null
)

// 预计到达时间：发船时间 + 航线航程时长（与后端 §8.4.3 同一口径）
const estimatedArrive = computed(() => {
    if (!form.departTime || !selectedRoute.value) return ''
    return arriveAt(form.departTime, selectedRoute.value.durationMin)
})

const estimatedCrosses = computed(() => {
    if (!estimatedArrive.value) return false
    return crossesMidnight(form.departTime, estimatedArrive.value)
})

// 区间天数只用日期差算，不为显示一个数字就展开（审阅 P3：先展开再判上限会卡死页面）
const batchSpan = computed(() => {
    if (!batchForm.dateRange || batchForm.dateRange.length !== 2) return 0
    return spanDays(batchForm.dateRange[0], batchForm.dateRange[1])
})

const batchSpanText = computed(() => {
    if (!batchSpan.value) return ''
    return batchSpan.value > MAX_BATCH_SPAN
        ? `共 ${batchSpan.value} 天，超过上限（${MAX_BATCH_SPAN} 天）`
        : `共 ${batchSpan.value} 天`
})

// 只有在上限内才真正展开：超限区间一旦展开就是数万个 Date 对象
const batchDates = computed(() => {
    if (!batchForm.dateRange || batchForm.dateRange.length !== 2) return []
    if (batchSpan.value <= 0 || batchSpan.value > MAX_BATCH_SPAN) return []
    return expandDates(batchForm.dateRange[0], batchForm.dateRange[1])
})

// 批量生成的首日预览：把「日期 + 每日时刻 + 航程」拼出来，提前让人确认排班口径
const batchPreview = computed(() => {
    if (!batchDates.value.length) return null
    const route = routeOptions.value.find(r => r.id === batchForm.routeId)
    const depart = composeDepartTime(batchDates.value[0], batchForm.departTime)
    if (!route || !depart) return null
    const arrive = arriveAt(depart, route.durationMin)
    return {
        depart,
        arrive,
        crosses: crossesMidnight(depart, arrive)
    }
})

let listController = null
let optionsController = null

async function load() {
    listController?.abort()
    const controller = new AbortController()
    listController = controller
    loading.value = true
    try {
        const params = {
            page: page.value,
            size: size.value
        }
        if (filters.routeId) params.routeId = filters.routeId
        if (filters.shipId) params.shipId = filters.shipId
        if (filters.dateRange && filters.dateRange.length === 2) {
            params.dateFrom = filters.dateRange[0]
            params.dateTo = filters.dateRange[1]
        }
        if (filters.status) params.status = filters.status

        const res = await adminScheduleApi.list(params, { signal: controller.signal })
        if (listController !== controller) return
        const data = res.data || {}
        rows.value = data.items || []
        total.value = data.total || 0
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

async function loadOptions() {
    optionsController?.abort()
    const controller = new AbortController()
    optionsController = controller
    try {
        const [r, s] = await Promise.all([
            adminRouteApi.list({ page: 1, size: 100 }, { signal: controller.signal }),
            adminShipApi.list({ page: 1, size: 100 }, { signal: controller.signal })
        ])
        if (optionsController !== controller) return
        routeOptions.value = (r.data && r.data.items) || []
        shipOptions.value = (s.data && s.data.items) || []
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || optionsController !== controller) return
        ElMessage.error(e.message || '加载航线/船舶选项失败')
    } finally {
        if (optionsController === controller) {
            optionsController = null
        }
    }
}

function search() {
    page.value = 1
    load()
}

function reset() {
    filters.routeId = null
    filters.shipId = null
    filters.dateRange = []
    filters.status = ''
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
    priceHint.value = ''
    priceAutoFilled.value = false
    abortFareLookup()
    Object.assign(form, {
        id: null,
        routeId: null,
        shipId: null,
        departTime: '',
        price: null
    })
    dialogVisible.value = true
    nextTick(() => formRef.value?.clearValidate())
}

function openEdit(row) {
    dialogMode.value = 'edit'
    priceHint.value = ''
    priceAutoFilled.value = false
    abortFareLookup()
    Object.assign(form, {
        id: row.id,
        routeId: row.routeId,
        shipId: row.shipId,
        departTime: row.departTime ? row.departTime.slice(0, 19) : '',
        price: row.price
    })
    dialogVisible.value = true
    nextTick(() => formRef.value?.clearValidate())
}

async function submit() {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    // 不再传 ignorePast：实际已到发船时间的班次，前端也不能放行任何编辑
    const check = validateScheduleForm({
        routeId: form.routeId,
        shipId: form.shipId,
        departTime: form.departTime,
        price: form.price
    })
    if (!check.ok) {
        ElMessage.error(check.message)
        return
    }
    submitting.value = true
    try {
        if (dialogMode.value === 'create') {
            await adminScheduleApi.create({
                routeId: form.routeId,
                shipId: form.shipId,
                departTime: form.departTime,
                price: Number(form.price)
            })
            ElMessage.success('新增班次成功，该班次为「待发布」，需手动发布后才能售票')
        } else {
            // §8.4.4 的编辑体只有 shipId / departTime / price：航线不可改
            await adminScheduleApi.update(form.id, {
                shipId: form.shipId,
                departTime: form.departTime,
                price: Number(form.price)
            })
            ElMessage.success('修改班次成功')
        }
        dialogVisible.value = false
        load()
    } catch (e) {
        ElMessage.error(e.message || '保存班次失败')
    } finally {
        submitting.value = false
    }
}

function openBatch() {
    batchPriceHint.value = ''
    batchPriceAutoFilled.value = false
    abortBatchFareLookup()
    Object.assign(batchForm, {
        routeId: null,
        shipId: null,
        dateRange: [],
        departTime: '08:00:00',
        price: null
    })
    batchResult.value = null
    batchVisible.value = true
    nextTick(() => batchFormRef.value?.clearValidate())
}

async function submitBatch() {
    const valid = await batchFormRef.value?.validate().catch(() => false)
    if (!valid) return
    const check = validateBatchForm({
        routeId: batchForm.routeId,
        shipId: batchForm.shipId,
        dateFrom: batchForm.dateRange && batchForm.dateRange.length === 2 ? batchForm.dateRange[0] : '',
        dateTo: batchForm.dateRange && batchForm.dateRange.length === 2 ? batchForm.dateRange[1] : '',
        departTime: batchForm.departTime,
        price: batchForm.price
    })
    if (!check.ok) {
        ElMessage.error(check.message)
        return
    }
    batchSubmitting.value = true
    try {
        const res = await adminScheduleApi.batchCreate({
            routeId: batchForm.routeId,
            shipId: batchForm.shipId,
            dateFrom: batchForm.dateRange[0],
            dateTo: batchForm.dateRange[1],
            departTime: batchForm.departTime,
            price: Number(batchForm.price)
        })
        batchResult.value = res.data || { created: 0, skipped: [] }
        ElMessage.success(res.message || '批量生成完成')
        load()
    } catch (e) {
        ElMessage.error(e.message || '批量生成失败')
    } finally {
        batchSubmitting.value = false
    }
}

async function publish(row) {
    try {
        await ElMessageBox.confirm(
            `确认发布班次「${row.routeName} ${formatDateTime(row.departTime)}」？发布后乘客即可购票。`,
            '发布班次',
            { type: 'warning', confirmButtonText: '确认发布', cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    if (acting.value) return
    acting.value = true
    try {
        await adminScheduleApi.publish(row.id)
        ElMessage.success('班次已发布')
        load()
    } catch (e) {
        ElMessage.error(e.message || '发布班次失败')
    } finally {
        acting.value = false
    }
}

async function cancel(row) {
    try {
        await ElMessageBox.confirm(
            `确认取消班次「${row.routeName} ${formatDateTime(row.departTime)}」？` +
            '取消后将对该班次全部已支付与已检票的票全额退款，待支付订单将一并取消。',
            '取消班次',
            { type: 'warning', confirmButtonText: '确认取消', cancelButtonText: '返回' }
        )
    } catch {
        return
    }
    if (acting.value) return
    acting.value = true
    try {
        const res = await adminScheduleApi.cancel(row.id)
        const data = res.data || {}
        const refund = `退款 ${data.refundedTickets || 0} 张，共 ${formatMoney(data.refundedAmount, '0.00 元')}，` +
            `取消待支付订单 ${data.cancelledOrders || 0} 个`
        ElMessage.success(`${res.message || '班次已取消'}（${refund}）`)
        load()
    } catch (e) {
        ElMessage.error(e.message || '取消班次失败')
    } finally {
        acting.value = false
    }
}

// 逻辑删除（§8.4.9）：有未完成订单时后端返回 409，提示先取消班次
async function removeSchedule(row) {
    try {
        await ElMessageBox.confirm(
            `确认删除班次「${row.routeName} ${formatDateTime(row.departTime)}」？` +
            '删除为逻辑删除：班次不再出现在列表与排班校验中，历史数据仍保留。',
            '删除班次',
            { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '返回' }
        )
    } catch {
        return
    }
    if (acting.value) return
    acting.value = true
    try {
        const res = await adminScheduleApi.remove(row.id)
        ElMessage.success(res.message || '删除班次成功')
        load()
    } catch (e) {
        ElMessage.error(e.message || '删除班次失败')
    } finally {
        acting.value = false
    }
}

function openDetail(row) {
    router.push(`/admin/schedules/${row.id}`)
}

// 到达时间：优先用后端给的；跨零点时补 +1 天标记
function arriveText(row) {
    const arrive = effectiveArrive(row.departTime, row.arriveTime)
    if (!arrive) return '—'
    const text = formatDateTime(arrive)
    return crossesMidnight(row.departTime, row.arriveTime) ? `${text}（+1天）` : text
}

function statusType(status) {
    return {
        '待发布': 'info',
        '售票中': 'success',
        '已发船': 'warning',
        '已完成': '',
        '已取消': 'danger'
    }[status] || ''
}

onMounted(() => {
    load()
    loadOptions()
})
onBeforeUnmount(() => {
    listController?.abort()
    listController = null
    optionsController?.abort()
    optionsController = null
    abortFareLookup()
    abortBatchFareLookup()
})
</script>

<template>
    <div>
        <div class="filter-panel search-card">
            <el-form :inline="true" @submit.prevent @keyup.enter="search">
                <el-form-item label="航线">
                    <el-select
                        v-model="filters.routeId"
                        placeholder="全部航线"
                        clearable
                        filterable
                        style="width: 220px"
                    >
                        <el-option
                            v-for="r in routeOptions"
                            :key="r.id"
                            :label="`${r.routeName}（${r.startPort}-${r.endPort}）`"
                            :value="r.id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="船舶">
                    <el-select
                        v-model="filters.shipId"
                        placeholder="全部船舶"
                        clearable
                        filterable
                        style="width: 180px"
                    >
                        <el-option v-for="s in shipOptions" :key="s.id" :label="s.shipName" :value="s.id" />
                    </el-select>
                </el-form-item>
                <el-form-item label="发船日期">
                    <el-date-picker
                        v-model="filters.dateRange"
                        type="daterange"
                        value-format="YYYY-MM-DD"
                        range-separator="至"
                        start-placeholder="开始日期"
                        end-placeholder="结束日期"
                        style="width: 240px"
                    />
                </el-form-item>
                <el-form-item label="状态">
                    <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 130px">
                        <el-option v-for="s in STATUS_OPTIONS" :key="s" :label="s" :value="s" />
                    </el-select>
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" @click="search">搜索</el-button>
                    <el-button @click="reset">重置</el-button>
                </el-form-item>
            </el-form>
        </div>

        <div class="card">
            <div class="head">
                <h2 class="page-title">班次管理</h2>
                <div class="head-actions">
                    <el-button @click="router.push('/admin/ports')">港口空闲船只</el-button>
                    <el-button @click="openBatch">批量生成</el-button>
                    <el-button type="primary" @click="openCreate">新增班次</el-button>
                </div>
            </div>

            <el-table v-loading="loading" :data="rows" border size="small" empty-text="暂无班次">
                <el-table-column prop="id" label="ID" width="54" />
                <el-table-column label="航线" min-width="156">
                    <template #default="{ row }">
                        <span class="route-hero">
                            <span>{{ formatRouteParts(row.startPort, row.endPort, row.routeName).from }}</span>
                            <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to" class="route-hero-arrow">→</span>
                            <span v-if="formatRouteParts(row.startPort, row.endPort, row.routeName).to">{{ formatRouteParts(row.startPort, row.endPort, row.routeName).to }}</span>
                        </span>
                    </template>
                </el-table-column>
                <el-table-column prop="shipName" label="船舶" width="88" show-overflow-tooltip />
                <el-table-column prop="departTime" label="发船时间" width="136">
                    <template #default="{ row }">
                        <div class="time-hero-sm">{{ formatClock(row.departTime) }}</div>
                        <div class="muted" style="font-size: 12px">{{ formatDateTime(row.departTime).slice(0, 10) }}</div>
                    </template>
                </el-table-column>
                <el-table-column label="到达时间" width="142">
                    <template #default="{ row }">
                        <div class="time-hero-sm">
                            {{ formatClock(effectiveArrive(row.departTime, row.arriveTime)) }}
                            <span v-if="crossesMidnight(row.departTime, row.arriveTime)" class="day-plus">+1天</span>
                        </div>
                        <div class="muted" style="font-size: 12px">{{ formatDateTime(effectiveArrive(row.departTime, row.arriveTime)).slice(0, 10) }}</div>
                    </template>
                </el-table-column>
                <el-table-column prop="price" label="票价" width="112">
                    <template #default="{ row }">
                        <strong class="money-hero">¥{{ formatMoneyNumber(row.price) }}</strong>
                    </template>
                </el-table-column>
                <el-table-column label="已售/余票" width="90">
                    <template #default="{ row }">
                        <strong>{{ row.soldSeats }}</strong> / {{ row.remainingSeats }}
                    </template>
                </el-table-column>
                <el-table-column label="状态" width="102">
                    <template #default="{ row }">
                        <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" width="266" fixed="right">
                    <template #default="{ row }">
                        <div class="table-actions">
                            <el-button
                                v-if="row.status === '待发布'"
                                size="small"
                                type="success"
                                plain
                                @click="publish(row)"
                            >发布</el-button>
                            <el-button
                                v-if="row.status === '待发布' || row.status === '售票中'"
                                size="small"
                                type="danger"
                                plain
                                @click="cancel(row)"
                            >取消</el-button>
                            <el-button size="small" type="primary" plain @click="openDetail(row)">详情</el-button>
                            <el-button
                                v-if="row.status === '待发布' || row.status === '售票中'"
                                size="small"
                                plain
                                @click="openEdit(row)"
                            >编辑</el-button>
                            <el-button
                                v-if="row.status === '待发布' || row.status === '已取消'"
                                size="small"
                                type="danger"
                                plain
                                @click="removeSchedule(row)"
                            >删除</el-button>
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

        <!-- 新增 / 编辑班次 -->
        <el-dialog
            v-model="dialogVisible"
            :title="dialogMode === 'create' ? '新增班次' : '编辑班次'"
            width="560px"
            :close-on-click-modal="false"
        >
            <el-form ref="formRef" :model="form" :rules="formRules" label-width="100px">
                <el-form-item label="航线" prop="routeId">
                    <el-select
                        v-model="form.routeId"
                        placeholder="请选择航线"
                        filterable
                        :disabled="dialogMode === 'edit'"
                        class="full-width"
                    >
                        <el-option
                            v-for="r in routeOptions"
                            :key="r.id"
                            :label="`${r.routeName}（${r.startPort}-${r.endPort}，航程 ${r.durationMin} 分钟）`"
                            :value="r.id"
                        />
                    </el-select>
                    <div v-if="dialogMode === 'edit'" class="muted arrive-tip">
                        班次所属航线不可修改（§8.4.4 编辑接口只接受船舶、发船时间、票价）
                    </div>
                </el-form-item>
                <el-form-item label="船舶" prop="shipId">
                    <el-select v-model="form.shipId" placeholder="请选择船舶" filterable class="full-width">
                        <el-option
                            v-for="s in shipOptions"
                            :key="s.id"
                            :label="`${s.shipName}（${s.shipType}，${s.totalSeats} 座）`"
                            :value="s.id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="发船时间" prop="departTime">
                    <el-date-picker
                        v-model="form.departTime"
                        type="datetime"
                        value-format="YYYY-MM-DDTHH:mm:ss"
                        placeholder="选择发船时间"
                        class="full-width"
                    />
                </el-form-item>
                <el-form-item label="预计到达">
                    <span v-if="estimatedArrive">
                        {{ formatDateTime(estimatedArrive) }}
                        <el-tag v-if="estimatedCrosses" size="small" type="warning">+1天</el-tag>
                        <span class="muted arrive-tip">
                            （发船 + {{ selectedRoute.durationMin }} 分钟，跨零点班次由服务端自动加 1 天）
                        </span>
                    </span>
                    <span v-else class="muted">选择航线和发船时间后自动计算</span>
                </el-form-item>
                <el-form-item label="票价" prop="price">
                    <el-input-number v-model="form.price" :min="0.01" :precision="2" :step="10" placeholder="票价（必须大于 0）" @change="onFormPriceInput" />
                    <span class="muted unit">元（不能为负）</span>
                    <div v-if="priceHint" class="muted arrive-tip">{{ priceHint }}</div>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="dialogVisible = false">取消</el-button>
                <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
            </template>
        </el-dialog>

        <!-- 批量生成班次 -->
        <el-dialog
            v-model="batchVisible"
            title="批量生成班次"
            width="640px"
            :close-on-click-modal="false"
        >
            <el-form ref="batchFormRef" :model="batchForm" :rules="batchRules" label-width="100px">
                <el-form-item label="航线" prop="routeId">
                    <el-select v-model="batchForm.routeId" placeholder="请选择航线" filterable class="full-width">
                        <el-option
                            v-for="r in routeOptions"
                            :key="r.id"
                            :label="`${r.routeName}（航程 ${r.durationMin} 分钟）`"
                            :value="r.id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="船舶" prop="shipId">
                    <el-select v-model="batchForm.shipId" placeholder="请选择船舶" filterable class="full-width">
                        <el-option
                            v-for="s in shipOptions"
                            :key="s.id"
                            :label="`${s.shipName}（${s.shipType}，${s.totalSeats} 座）`"
                            :value="s.id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="日期区间" prop="dateRange">
                    <el-date-picker
                        v-model="batchForm.dateRange"
                        type="daterange"
                        value-format="YYYY-MM-DD"
                        range-separator="至"
                        start-placeholder="开始日期"
                        end-placeholder="结束日期"
                        class="full-width"
                    />
                    <div class="muted arrive-tip">
                        两端都含，最多 62 天；{{ batchSpanText }}
                    </div>
                </el-form-item>
                <el-form-item label="每日发船时刻" prop="departTime">
                    <el-time-picker
                        v-model="batchForm.departTime"
                        value-format="HH:mm:ss"
                        format="HH:mm:ss"
                        placeholder="选择每日发船时刻"
                        class="full-width"
                    />
                </el-form-item>
                <el-form-item label="票价" prop="price">
                    <el-input-number v-model="batchForm.price" :min="0.01" :precision="2" :step="10" placeholder="票价（必须大于 0）" @change="onBatchPriceInput" />
                    <span class="muted unit">元（不能为负）</span>
                    <div v-if="batchPriceHint" class="muted arrive-tip">{{ batchPriceHint }}</div>
                </el-form-item>
                <el-form-item label="首日预览">
                    <span v-if="batchPreview">
                        {{ formatDateTime(batchPreview.depart) }} 发船 → {{ formatDateTime(batchPreview.arrive) }} 到达
                        <el-tag v-if="batchPreview.crosses" size="small" type="warning">+1天</el-tag>
                        <span class="muted arrive-tip">
                            （后续每天的发船时刻相同，到达时间由服务端按航线航程自动计算）
                        </span>
                    </span>
                    <span v-else class="muted">选择航线、日期区间和每日发船时刻后自动预览</span>
                </el-form-item>
            </el-form>

            <div v-if="batchResult" class="batch-result">
                <div class="batch-summary">
                    成功生成 <strong>{{ batchResult.created }}</strong> 个班次
                    <template v-if="batchResult.skipped && batchResult.skipped.length">
                        ，跳过 {{ batchResult.skipped.length }} 天
                    </template>
                </div>
                <el-table
                    v-if="batchResult.skipped && batchResult.skipped.length"
                    :data="batchResult.skipped"
                    size="small"
                    border
                    empty-text="没有被跳过的日期"
                >
                    <el-table-column prop="date" label="日期" width="130" />
                    <el-table-column prop="reason" label="跳过原因" min-width="220" />
                </el-table>
                <div class="muted arrive-tip">生成的班次均为「待发布」，需要到列表里逐个发布。</div>
            </div>

            <template #footer>
                <el-button @click="batchVisible = false">关闭</el-button>
                <el-button type="primary" :loading="batchSubmitting" @click="submitBatch">开始生成</el-button>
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

.head-actions {
    display: flex;
    gap: 10px;
}

.pager {
    margin-top: 14px;
    justify-content: flex-end;
}

.unit {
    margin-left: 8px;
}

.arrive-tip {
    margin-top: 4px;
    display: block;
}

.batch-result {
    margin-top: 6px;
    padding-top: 12px;
    border-top: 1px solid #ebeef5;
}

.batch-summary {
    margin-bottom: 8px;
    font-size: 13px;
    color: #606266;
}
</style>
