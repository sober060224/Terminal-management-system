<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import RebookDialog from './RebookDialog.vue'
import TicketQrDialog from './TicketQrDialog.vue'
import { usePaging } from '../composables/usePaging'
import {
    isTicketDeparted,
    orderStatusTagType,
    ticketDisplayStatus
} from '../utils/ticketDisplay'
import { formatDateTime, formatMoney } from '../utils/format'

// 三端通用订单列表：乘客、售票员、管理员只是在传进来的 api 上不同，
// 列表/支付/取消/退票/改签的交互完全一致，抽出来避免三份重复实现。
const props = defineProps({
    title: { type: String, required: true },
    api: { type: Object, required: true }, // { list, pay?, cancel?, refund, rebook }
    params: { type: Object, default: null }, // 可选查询参数，变化时重新加载
    detailPrefix: { type: String, default: '/orders' },
    detailLoader: { type: Function, default: null }
})

const router = useRouter()

const REFUND_REASONS = ['行程变更', '重复购票', '误购', '其他']
const STATUS_OPTIONS = ['全部', '待支付', '已支付', '已检票', '已完成', '已取消', '已退票']
// 只有改签要求票所属班次发船还有 1 小时以上（后端 OrderService.REBOOK_MINUTES_BEFORE_DEPARTURE）；
// 退票在发船前都能办，距发船不足 2 小时扣 20% 手续费（FareRules）
const ACTION_WINDOW_MS = 60 * 60 * 1000

const rebookTicket = ref(null)
const rebookVisible = ref(false)
const statusFilter = ref('全部')
const refundVisible = ref(false)
const refundTicket = ref(null)
const refundReason = ref('')
const refunding = ref(false)
const qrVisible = ref(false)
const qrTicket = ref(null)
const qrOrder = ref(null)
const qrLoading = ref(false)
let qrSeq = 0
// 支付/取消/退票共用一个在途标志：连点时不会重复发请求、不会弹两次报错
const acting = ref(false)

// 分页与状态筛选都交给后端：每单一个嵌套表格，300 单一次性下发+渲染要几十秒，界面像卡死
const searchParams = computed(() => {
    const params = { ...(props.params || {}) }
    // 「全部」不发 status，避免把 undefined 拼进查询串
    if (statusFilter.value !== '全部') params.status = statusFilter.value
    return params
})

const {
    page,
    size,
    total,
    items: orders,
    loading,
    error,
    load,
    changePage,
    changeSize
} = usePaging((extra) => props.api.list(extra))

watch(error, (message) => {
    if (message) ElMessage.error(message)
})

// 操作后停在当前页重载：翻回第 1 页会让用户丢掉正在看的这一屏
function refresh() {
    return load(searchParams.value)
}

function goPage(next) {
    return changePage(next, searchParams.value)
}

function goSize(next) {
    return changeSize(next, searchParams.value)
}

async function pay(order) {
    if (acting.value) return
    acting.value = true
    try {
        await props.api.pay(order.id)
        ElMessage.success('支付成功')
        refresh()
    } catch (e) {
        ElMessage.error(e.message || '支付失败')
    } finally {
        acting.value = false
    }
}

async function cancel(order) {
    if (acting.value) return
    acting.value = true
    try {
        await props.api.cancel(order.id)
        ElMessage.success('订单已取消')
        refresh()
    } catch (e) {
        ElMessage.error(e.message || '取消失败')
    } finally {
        acting.value = false
    }
}

// 已发船：退票、改签都做不了，按钮直接不显示
function isDeparted(ticket) {
    return isTicketDeparted(ticket)
}

// 距发船不足或等于 1 小时：改签按钮置灰并说明原因，别让用户点了才吃 409；退票不受这个窗口限制。
// 边界跟后端 OrderService 的 !isAfter(now + 60m) 对齐：恰好剩 1 小时也不能改签。
function rebookTip(ticket) {
    if (!ticket.departTime) return ''
    const left = new Date(ticket.departTime).getTime() - Date.now()
    return left <= ACTION_WINDOW_MS ? '距发船不足或等于 1 小时，不能改签（退票仍可办理）' : ''
}

function openRefund(ticket) {
    refundTicket.value = ticket
    refundReason.value = ''
    refundVisible.value = true
}

async function confirmRefund() {
    if (!refundReason.value) {
        ElMessage.warning('请选择退票原因')
        return
    }
    if (acting.value) return
    acting.value = true
    refunding.value = true
    try {
        await props.api.refund(refundTicket.value.id, refundReason.value)
        refundVisible.value = false
        ElMessage.success('退票成功')
        refresh()
    } catch (e) {
        ElMessage.error(e.message || '退票失败')
    } finally {
        refunding.value = false
        acting.value = false
    }
}

function openDetail(order) {
    router.push(`${props.detailPrefix}/${order.id}`)
}

function openRebook(ticket, order) {
    // 票视图里没有 routeId，改签候选要靠订单级的 routeId 筛同航线，这里合并进去
    rebookTicket.value = { ...ticket, routeId: order?.routeId }
    rebookVisible.value = true
}

async function openQr(ticket, order) {
    const seq = ++qrSeq
    qrTicket.value = ticket
    qrOrder.value = order
    qrVisible.value = true

    const needsDetail = Boolean(props.detailLoader && order?.id
        && (!ticket?.seatNo || !(ticket?.routeName || order?.routeName)))
    if (!needsDetail) {
        qrLoading.value = false
        return
    }

    qrLoading.value = true
    try {
        const res = await props.detailLoader(order.id)
        if (seq !== qrSeq || !qrVisible.value) return
        const detail = res && res.data ? res.data : res
        const matched = (detail?.tickets || []).find((item) => item.id === ticket.id)
        qrTicket.value = { ...ticket, ...(matched || {}) }
        qrOrder.value = { ...order, ...(detail || {}) }
    } catch {
        if (seq === qrSeq && qrVisible.value) {
            ElMessage.warning('电子票详情补全失败，当前仅展示基础票面信息')
        }
    } finally {
        if (seq === qrSeq) qrLoading.value = false
    }
}

// 抛给父组件：失败时弹窗不关、已选班次和座位都保留（见 RebookDialog.confirm）
async function onRebookDone(payload) {
    await props.api.rebook(payload.ticketId, {
        targetScheduleId: payload.targetScheduleId,
        targetSeatId: payload.targetSeatId
    })
    // 改签成功后列表要重载，否则行里还是旧票状态
    refresh()
}

watch(qrVisible, (visible) => {
    if (!visible) {
        qrSeq += 1
        qrLoading.value = false
    }
})

onBeforeUnmount(() => {
    qrSeq += 1
    qrLoading.value = false
})

// 筛选条件一变就回第 1 页重新查，否则会停在一个新结果集里不存在的页码上
watch(searchParams, () => {
    page.value = 1
    load(searchParams.value)
}, { deep: true })
onMounted(() => load(searchParams.value))
</script>

<template>
    <div class="card">
        <div class="head">
            <h2 class="page-title">{{ title }}</h2>
            <div class="head-actions">
                <el-select v-model="statusFilter" style="width: 130px">
                    <el-option v-for="s in STATUS_OPTIONS" :key="s" :label="s" :value="s" />
                </el-select>
                <el-button :loading="loading" @click="refresh">刷新</el-button>
            </div>
        </div>

        <el-empty v-if="!loading && !orders.length" description="暂无订单" />

        <div class="order" v-for="o in orders" :key="o.id">
            <div class="order-head">
                <span class="oid">订单 #{{ o.id }}</span>
                <el-tag :type="orderStatusTagType(o.status)">{{ o.status }}</el-tag>
                <span class="amount">实收 {{ formatMoney(o.totalAmount) }}</span>
                <span class="time">{{ formatDateTime(o.createTime) }}</span>
                <el-button size="small" link type="primary" @click="openDetail(o)">详情</el-button>
            </div>

            <el-table :data="o.tickets" size="small" border>
                <el-table-column prop="id" label="票号" width="60" />
                <el-table-column prop="seatNo" label="座位号" width="68" />
                <el-table-column prop="passengerName" label="乘船人" width="78" show-overflow-tooltip />
                <el-table-column prop="idCard" label="身份证号" min-width="150" show-overflow-tooltip />
                <el-table-column prop="phone" label="手机号" width="108" />
                <el-table-column prop="price" label="票价" width="82">
                    <template #default="{ row }">{{ formatMoney(row.price) }}</template>
                </el-table-column>
                <el-table-column prop="departTime" label="发船时间" min-width="142">
                    <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                </el-table-column>
                <el-table-column prop="status" label="票状态" width="78">
                    <template #default="{ row }">
                        <el-tag size="small" :type="ticketDisplayStatus(row).type">
                            {{ ticketDisplayStatus(row).label }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" min-width="152">
                    <template #default="{ row }">
                        <template v-if="row.status === '已支付' && !isDeparted(row)">
                            <el-button
                                size="small"
                                type="danger"
                                link
                                @click="openRefund(row)"
                            >退票</el-button>
                            <el-tooltip :content="rebookTip(row)" :disabled="!rebookTip(row)">
                                <span>
                                    <el-button
                                        size="small"
                                        type="primary"
                                        link
                                        :disabled="!!rebookTip(row)"
                                        @click="openRebook(row, o)"
                                    >改签</el-button>
                                </span>
                            </el-tooltip>
                        </template>
                        <el-button size="small" type="info" link @click="openQr(row, o)">电子票</el-button>
                    </template>
                </el-table-column>
            </el-table>

            <div class="order-actions" v-if="o.status === '待支付'">
                <el-button type="primary" size="small" :loading="acting" @click="pay(o)">去支付</el-button>
                <el-button size="small" :loading="acting" @click="cancel(o)">取消订单</el-button>
            </div>
        </div>

        <el-pagination
            v-if="total > size"
            :current-page="page"
            :page-size="size"
            :total="total"
            layout="prev, pager, next, total"
            class="pager"
            @current-change="goPage"
            @size-change="goSize"
        />

        <el-dialog v-model="refundVisible" title="退票" width="440px" :close-on-click-modal="false">
            <div v-if="refundTicket" class="refund-tip">
                确认退掉 {{ refundTicket.passengerName }} 的这张 {{ formatMoney(refundTicket.price) }} 船票？可退金额以提交结果为准。
                <br />距发船超过 2 小时全额退，不足或等于 2 小时扣 20% 手续费，发船后不能退票。
            </div>
            <el-select v-model="refundReason" placeholder="请选择退票原因" class="full-width">
                <el-option v-for="r in REFUND_REASONS" :key="r" :label="r" :value="r" />
            </el-select>
            <template #footer>
                <el-button @click="refundVisible = false">取消</el-button>
                <el-button type="danger" :loading="refunding" @click="confirmRefund">确认退票</el-button>
            </template>
        </el-dialog>

        <RebookDialog
            v-model="rebookVisible"
            :origin="rebookTicket || {}"
            :submit="onRebookDone"
        />

        <TicketQrDialog
            v-model="qrVisible"
            :ticket="qrTicket"
            :order="qrOrder"
            :loading="qrLoading"
        />
    </div>
</template>

<style scoped>
.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 14px;
}

.head-actions {
    display: flex;
    align-items: center;
    gap: 10px;
}

.order {
    border: 1px solid #ebeef5;
    border-radius: 6px;
    padding: 12px;
    margin-bottom: 14px;
}

.order-head {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-bottom: 10px;
    flex-wrap: wrap;
}

.oid {
    font-weight: 600;
}

.amount {
    color: #e6a23c;
    font-weight: 600;
}

.time {
    color: #909399;
    font-size: 12px;
}

.order-actions {
    margin-top: 10px;
    display: flex;
    gap: 10px;
}

.pager {
    margin-top: 4px;
    justify-content: flex-end;
}

.refund-tip {
    margin-bottom: 12px;
    color: #606266;
    font-size: 13px;
    line-height: 1.6;
}
</style>
