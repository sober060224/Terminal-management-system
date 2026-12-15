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
import { formatDateTime, formatMoney, formatMoneyNumber, formatRouteParts } from '../utils/format'
import { copyText } from '../utils/clipboard'
import { formatPaymentCountdown, paymentRemainingMs } from '../utils/orderCountdown'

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
const nowMs = ref(Date.now())
let paymentTimer = null

// 12306 梯次退票手续费实时试算（与后端 FareRules 对齐：>2h 全额退，<=2h 扣 20%）
const refundPreview = computed(() => {
    const ticket = refundTicket.value
    if (!ticket) return null
    const price = Number(ticket.price)
    if (!Number.isFinite(price)) return null
    const raw = typeof ticket.departTime === 'string' ? ticket.departTime.trim().replace(' ', 'T') : ''
    const departMs = raw ? Date.parse(raw) : NaN
    if (!Number.isFinite(departMs)) {
        return { hoursText: '以系统核定为准', feeRate: 0, feeAmount: 0, refundAmount: price, uncertain: true }
    }
    const diffMs = departMs - Date.now()
    if (diffMs <= 0) {
        return { hoursText: '已过发船时间', feeRate: 100, feeAmount: price, refundAmount: 0, departed: true }
    }
    const hours = diffMs / (3600 * 1000)
    const free = hours > 2
    const feeRate = free ? 0 : 20
    const feeAmount = free ? 0 : Math.round(price * 20) / 100
    const refundAmount = Math.max(0, Math.round((price - feeAmount) * 100) / 100)
    const hoursText = hours >= 24 ? `${Math.floor(hours / 24)} 天 ${Math.floor(hours % 24)} 小时` : `${hours.toFixed(1)} 小时`
    return { hoursText, feeRate, feeAmount, refundAmount, free }
})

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

function stopPaymentTimer() {
    if (paymentTimer !== null) {
        clearInterval(paymentTimer)
        paymentTimer = null
    }
}

function syncPaymentTimer(list) {
    stopPaymentTimer()
    nowMs.value = Date.now()
    if (!Array.isArray(list) || !list.some(order => order?.status === '待支付')) return
    paymentTimer = setInterval(() => {
        nowMs.value = Date.now()
    }, 1000)
}

watch(orders, (list) => syncPaymentTimer(list), { immediate: true })

function paymentRemaining(order) {
    return paymentRemainingMs(order?.createTime, nowMs.value)
}

function paymentCountdown(order) {
    return formatPaymentCountdown(paymentRemaining(order))
}

function orderRefundAmount(order) {
    const direct = order?.refundAmount
    if (direct !== null && direct !== undefined && direct !== '') {
        const amount = Number(direct)
        if (Number.isFinite(amount)) return amount
    }
    const tickets = Array.isArray(order?.tickets) ? order.tickets : []
    return tickets.reduce((sum, ticket) => {
        const amount = Number(ticket?.refundAmount)
        return Number.isFinite(amount) ? sum + amount : sum
    }, 0)
}

async function copyValue(value, label) {
    const copied = await copyText(value === null || value === undefined ? '' : String(value))
    if (copied) {
        ElMessage.success(`${label}已复制`)
    } else {
        ElMessage.error(`${label}复制失败，请手动复制`)
    }
}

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

    const crossScheduleMissingShip = Boolean(
        ticket?.scheduleId && order?.scheduleId
        && ticket.scheduleId !== order.scheduleId
        && !ticket?.shipName
    )
    const needsDetail = Boolean(props.detailLoader && order?.id
        && (!ticket?.seatNo || !(ticket?.routeName || order?.routeName) || crossScheduleMissingShip))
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
    stopPaymentTimer()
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
            <el-button :loading="loading" @click="refresh">刷新</el-button>
        </div>

        <div class="filter-panel order-filter" @keyup.enter="refresh">
            <div class="status-tabs" role="tablist" aria-label="订单状态筛选">
                <button
                    v-for="s in STATUS_OPTIONS"
                    :key="s"
                    type="button"
                    role="tab"
                    class="status-tab"
                    :class="{ active: statusFilter === s }"
                    :aria-selected="statusFilter === s"
                    @click="statusFilter = s"
                >{{ s }}</button>
            </div>
            <el-button type="primary" size="small" :loading="loading" @click="refresh">查询</el-button>
        </div>

        <el-empty v-if="!loading && !orders.length" description="暂无订单" />

        <div class="order" :class="{ 'is-refunded': o.status === '已退票' }" v-for="o in orders" :key="o.id">
            <div class="order-head">
                <span v-if="o.startPort || o.endPort || o.routeName" class="route-hero order-route">
                    <span>{{ formatRouteParts(o.startPort, o.endPort, o.routeName).from }}</span>
                    <span v-if="formatRouteParts(o.startPort, o.endPort, o.routeName).to" class="route-hero-arrow">→</span>
                    <span v-if="formatRouteParts(o.startPort, o.endPort, o.routeName).to">{{ formatRouteParts(o.startPort, o.endPort, o.routeName).to }}</span>
                </span>
                <span v-if="o.shipName" class="order-ship">{{ o.shipName }}</span>
                <span class="oid-group">
                    <span class="oid mono">订单 #{{ o.id }}</span>
                    <el-button
                        class="copy-button"
                        size="small"
                        link
                        type="primary"
                        @click="copyValue(o.id, '订单号')"
                    >复制</el-button>
                </span>
                <el-tag :type="orderStatusTagType(o.status)">{{ o.status }}</el-tag>
                <span class="amount">实收 <strong class="money-hero">¥{{ formatMoneyNumber(o.totalAmount) }}</strong></span>
                <span class="time">{{ formatDateTime(o.createTime) }}</span>
                <el-button size="small" type="primary" plain @click="openDetail(o)">详情</el-button>
            </div>
            <div v-if="o.status === '已退票'" class="refund-highlight">
                <span class="refund-label">已退票</span>
                <strong>退款金额 {{ formatMoney(orderRefundAmount(o), '0.00 元') }}</strong>
            </div>

            <el-table :data="o.tickets" size="small" border>
                <el-table-column prop="id" label="票号" width="112">
                    <template #default="{ row }">
                        <span class="ticket-id">
                            <span class="mono">{{ row.id }}</span>
                            <el-button
                                class="copy-button"
                                size="small"
                                link
                                type="primary"
                                @click="copyValue(row.id, '票号')"
                            >复制</el-button>
                        </span>
                    </template>
                </el-table-column>
                <el-table-column prop="seatNo" label="座位号" width="58" />
                <el-table-column prop="passengerName" label="乘船人" width="72" show-overflow-tooltip />
                <el-table-column prop="idCard" label="身份证号" min-width="138" show-overflow-tooltip />
                <el-table-column prop="phone" label="手机号" width="96" />
                <el-table-column prop="price" label="票价" width="78">
                    <template #default="{ row }">{{ formatMoney(row.price) }}</template>
                </el-table-column>
                <el-table-column prop="departTime" label="发船时间" min-width="132">
                    <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                </el-table-column>
                <el-table-column prop="status" label="票状态" width="72">
                    <template #default="{ row }">
                        <el-tag size="small" :type="ticketDisplayStatus(row).type">
                            {{ ticketDisplayStatus(row).label }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="操作" min-width="184">
                    <template #default="{ row }">
                        <div class="table-actions">
                            <template v-if="row.status === '已支付' && !isDeparted(row)">
                                <el-button
                                    size="small"
                                    type="danger"
                                    plain
                                    @click="openRefund(row)"
                                >退票</el-button>
                                <el-tooltip :content="rebookTip(row)" :disabled="!rebookTip(row)">
                                    <span>
                                        <el-button
                                            size="small"
                                            type="primary"
                                            plain
                                            :disabled="!!rebookTip(row)"
                                            @click="openRebook(row, o)"
                                        >改签</el-button>
                                    </span>
                                </el-tooltip>
                            </template>
                            <el-button size="small" plain @click="openQr(row, o)">电子票</el-button>
                        </div>
                    </template>
                </el-table-column>
            </el-table>

            <div class="order-actions" v-if="o.status === '待支付'">
                <div class="payment-countdown">
                    <span class="countdown-main">
                        请在 <strong>{{ paymentCountdown(o) }}</strong> 内支付
                    </span>
                    <span class="countdown-note">倒计时仅供参考，超时请刷新状态</span>
                </div>
                <div class="table-actions">
                    <el-button
                        class="btn-cta-accent"
                        size="small"
                        :loading="acting"
                        @click="pay(o)"
                    >去支付</el-button>
                    <el-button
                        size="small"
                        type="danger"
                        plain
                        :loading="acting"
                        @click="cancel(o)"
                    >取消订单</el-button>
                </div>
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
                <div v-if="refundPreview && !refundPreview.uncertain" class="refund-calc">
                    <span>距发船 <strong>{{ refundPreview.hoursText }}</strong></span>
                    <span>手续费 <strong>{{ refundPreview.feeRate }}%（¥{{ formatMoneyNumber(refundPreview.feeAmount) }}）</strong></span>
                    <span>预计实退 <strong class="money-hero">¥{{ formatMoneyNumber(refundPreview.refundAmount) }}</strong></span>
                </div>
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
.status-tabs {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
}

.status-tab {
    padding: 5px 12px;
    border: 1px solid #D5E3EC;
    border-radius: 999px;
    background: #FFFFFF;
    color: #334155;
    font: inherit;
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    transition: all 0.15s ease;
}

.status-tab:hover {
    border-color: #0B6E99;
    color: #0B6E99;
}

.status-tab.active {
    border-color: #0B6E99;
    background: #0B6E99;
    color: #FFFFFF;
}

.order-route {
    margin-right: 4px;
}

.order-ship {
    padding: 2px 7px;
    border-radius: 4px;
    background: #F1F5F9;
    color: #334155;
    font-size: 12px;
    font-weight: 600;
}

.refund-calc {
    display: flex;
    flex-wrap: wrap;
    gap: 10px 16px;
    align-items: baseline;
    margin-top: 10px;
    padding: 8px 10px;
    border-radius: 8px;
    background: #FFFBEB;
    border: 1px solid #FDE68A;
    color: #334155;
    font-size: 12px;
}
.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 14px;
}

.order-filter {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
    margin-bottom: 14px;
}

.filter-label {
    color: var(--ferry-text-regular);
    font-size: 13px;
    font-weight: 600;
}

.order {
    border: 1px solid var(--ferry-border);
    border-radius: var(--ferry-radius-lg);
    padding: 14px;
    margin-bottom: 14px;
    background: var(--ferry-bg-surface);
}

.order.is-refunded {
    border-color: #F4B4B4;
    background: #FFF9F9;
}

.order-head {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-bottom: 10px;
    flex-wrap: wrap;
}

.oid-group,
.ticket-id {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    white-space: nowrap;
}

.mono {
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-variant-numeric: tabular-nums;
}

.oid {
    font-weight: 600;
}

.copy-button {
    height: 22px;
    padding: 0 4px;
    font-size: 12px;
}

.amount {
    color: var(--ferry-cta-bg);
    font-weight: 600;
}

.time {
    color: var(--ferry-text-muted);
    font-size: 12px;
}

.refund-highlight {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    margin: -2px 0 10px;
    padding: 8px 12px;
    border: 1px solid #F5B8B8;
    border-radius: var(--ferry-radius-md);
    background: var(--ferry-danger-bg);
    color: #991B1B;
    font-size: 13px;
}

.refund-highlight strong {
    font-size: 15px;
}

.refund-label {
    font-weight: 700;
}

.order-actions {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    flex-wrap: wrap;
    margin-top: 12px;
    padding: 10px 12px;
    border-radius: var(--ferry-radius-md);
    background: #F6FAFC;
}

.payment-countdown {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    gap: 6px 12px;
}

.countdown-main {
    color: var(--ferry-text-primary);
    font-weight: 600;
}

.countdown-main strong {
    color: var(--ferry-warning);
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-size: 16px;
}

.countdown-note {
    color: var(--ferry-text-muted);
    font-size: 12px;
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

@media (max-width: 768px) {
    .order {
        padding: 12px;
    }

    .order-actions,
    .refund-highlight {
        align-items: flex-start;
        flex-direction: column;
    }
}
</style>
