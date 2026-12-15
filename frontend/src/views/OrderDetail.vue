<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { orderApi } from '../api'
import TicketQrDialog from '../components/TicketQrDialog.vue'
import { orderStatusTagType, ticketDisplayStatus } from '../utils/ticketDisplay'
import { formatDateTime, formatMoney, formatMoneyNumber, formatRouteTitle } from '../utils/format'
import { copyText } from '../utils/clipboard'
import { formatPaymentCountdown, paymentRemainingMs } from '../utils/orderCountdown'

// 三端共用：乘客 / 售票员 / 管理员都从这里看订单详情，权限由后端判。
const route = useRoute()
const router = useRouter()

const order = ref(null)
const loading = ref(false)
const qrVisible = ref(false)
const qrTicket = ref(null)
const nowMs = ref(Date.now())
let paymentTimer = null
const hasRefundTicket = computed(() =>
    Boolean(order.value?.tickets?.some(t =>
        t.status === '已退票' || t.refundAmount != null || t.refundTime || t.refundReason
    ))
)
const isPendingPayment = computed(() => order.value?.status === '待支付')
const paymentRemaining = computed(() => paymentRemainingMs(order.value?.createTime, nowMs.value))
const paymentCountdown = computed(() => formatPaymentCountdown(paymentRemaining.value))
const orderRefundAmount = computed(() => {
    const direct = order.value?.refundAmount
    if (direct !== null && direct !== undefined && direct !== '') {
        const amount = Number(direct)
        if (Number.isFinite(amount)) return amount
    }
    const tickets = Array.isArray(order.value?.tickets) ? order.value.tickets : []
    return tickets.reduce((sum, ticket) => {
        const amount = Number(ticket?.refundAmount)
        return Number.isFinite(amount) ? sum + amount : sum
    }, 0)
})

let detailController = null

function stopPaymentTimer() {
    if (paymentTimer !== null) {
        clearInterval(paymentTimer)
        paymentTimer = null
    }
}

function startPaymentTimer() {
    stopPaymentTimer()
    nowMs.value = Date.now()
    paymentTimer = setInterval(() => {
        nowMs.value = Date.now()
    }, 1000)
}

async function load() {
    detailController?.abort()
    const controller = new AbortController()
    detailController = controller
    loading.value = true
    try {
        const res = await orderApi.detail(route.params.id, { signal: controller.signal })
        if (detailController !== controller) return
        order.value = res.data
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || detailController !== controller) return
        ElMessage.error(e.message || '加载订单失败')
    } finally {
        if (detailController === controller) {
            detailController = null
            loading.value = false
        }
    }
}

function openQr(ticket) {
    qrTicket.value = ticket
    qrVisible.value = true
}

async function copyValue(value, label) {
    const copied = await copyText(value === null || value === undefined ? '' : String(value))
    if (copied) {
        ElMessage.success(`${label}已复制`)
    } else {
        ElMessage.error(`${label}复制失败，请手动复制`)
    }
}

watch(isPendingPayment, (pending) => {
    if (pending) {
        startPaymentTimer()
    } else {
        stopPaymentTimer()
    }
}, { immediate: true })

onMounted(load)
onBeforeUnmount(() => {
    detailController?.abort()
    detailController = null
    stopPaymentTimer()
})
</script>

<template>
    <div class="card" v-loading="loading">
        <div class="head">
            <h2 class="page-title">订单详情</h2>
            <el-button @click="router.back()">返回</el-button>
        </div>

        <el-empty v-if="!loading && !order" description="订单不存在" />

        <template v-if="order">
            <div v-if="isPendingPayment" class="payment-countdown">
                <span class="countdown-main">
                    请在 <strong>{{ paymentCountdown }}</strong> 内支付
                </span>
                <span class="countdown-note">倒计时仅供参考，超时请刷新状态</span>
            </div>

            <el-descriptions title="订单信息" :column="2" border size="small" class="order-info">
                <el-descriptions-item label="航线">
                    <span class="route-hero">{{ formatRouteTitle(order.startPort, order.endPort, order.routeName) }}</span>
                </el-descriptions-item>
                <el-descriptions-item label="船舶">{{ order.shipName }}</el-descriptions-item>
                <el-descriptions-item label="下单时间">{{ formatDateTime(order.createTime) }}</el-descriptions-item>
                <el-descriptions-item label="实收金额"><strong class="money-hero">¥{{ formatMoneyNumber(order.totalAmount) }}</strong></el-descriptions-item>
                <el-descriptions-item label="订单号">
                    <span class="inline-copy">
                        <span class="mono">{{ order.id }}</span>
                        <el-button
                            class="copy-button"
                            size="small"
                            link
                            type="primary"
                            @click="copyValue(order.id, '订单号')"
                        >复制</el-button>
                    </span>
                </el-descriptions-item>
                <el-descriptions-item label="状态">
                    <el-tag :type="orderStatusTagType(order.status)">{{ order.status }}</el-tag>
                </el-descriptions-item>
                <el-descriptions-item label="支付时间">{{ order.payTime ? formatDateTime(order.payTime) : '未支付' }}</el-descriptions-item>
                <el-descriptions-item
                    v-if="order.status === '已退票' || orderRefundAmount > 0"
                    label="退款金额"
                >
                    <strong class="refund-amount">{{ formatMoney(orderRefundAmount, '0.00 元') }}</strong>
                </el-descriptions-item>
            </el-descriptions>

            <div class="section-title">船票信息（改签过的票按各自班次显示航线、船舶与发船时间）</div>
            <el-table :data="order.tickets" border size="small">
                <el-table-column prop="id" label="票号" width="108">
                    <template #default="{ row }">
                        <span class="inline-copy">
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
                <el-table-column prop="seatNo" label="座位号" width="56" />
                <el-table-column prop="passengerName" label="乘船人" width="68" show-overflow-tooltip />
                <el-table-column prop="idCard" label="身份证号" min-width="132" show-overflow-tooltip />
                <el-table-column prop="phone" label="手机号" width="92" />
                <el-table-column prop="price" label="票价" width="72">
                    <template #default="{ row }">{{ formatMoney(row.price) }}</template>
                </el-table-column>
                <el-table-column prop="routeName" label="航线" min-width="82" show-overflow-tooltip />
                <el-table-column prop="shipName" label="船舶" width="66" show-overflow-tooltip />
                <el-table-column prop="departTime" label="发船时间" min-width="126">
                    <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                </el-table-column>
                <el-table-column prop="status" label="票状态" width="68">
                    <template #default="{ row }">
                        <el-tag size="small" :type="ticketDisplayStatus(row).type">
                            {{ ticketDisplayStatus(row).label }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column v-if="hasRefundTicket" prop="refundAmount" label="退票金额" width="82">
                    <template #default="{ row }">{{ formatMoney(row.refundAmount) }}</template>
                </el-table-column>
                <el-table-column v-if="hasRefundTicket" prop="refundReason" label="退票原因" min-width="96" show-overflow-tooltip>
                    <template #default="{ row }">{{ row.refundReason || '—' }}</template>
                </el-table-column>
                <el-table-column v-if="hasRefundTicket" prop="refundTime" label="退票时间" min-width="134">
                    <template #default="{ row }">{{ formatDateTime(row.refundTime) }}</template>
                </el-table-column>
                <el-table-column label="操作" width="72" fixed="right">
                    <template #default="{ row }">
                        <el-button size="small" plain @click="openQr(row)">电子票</el-button>
                    </template>
                </el-table-column>
            </el-table>

            <TicketQrDialog v-model="qrVisible" :ticket="qrTicket" :order="order" />
        </template>
    </div>
</template>

<style scoped>
.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 14px;
}

.order-info {
    margin-bottom: var(--ferry-space-lg);
}

.payment-countdown {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    gap: 4px 12px;
    margin-bottom: 14px;
    padding: 10px 12px;
    border: 1px solid #F3D4A4;
    border-radius: var(--ferry-radius-md);
    background: var(--ferry-warning-bg);
}

.countdown-main {
    color: var(--ferry-text-primary);
    font-weight: 600;
}

.countdown-main strong {
    color: var(--ferry-warning);
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-size: 17px;
}

.countdown-note {
    color: var(--ferry-text-muted);
    font-size: 12px;
}

.inline-copy {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    white-space: nowrap;
}

.mono {
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-variant-numeric: tabular-nums;
}

.copy-button {
    height: 22px;
    padding: 0 4px;
    font-size: 12px;
}

.refund-amount {
    color: #991B1B;
}

.section-title {
    margin: 0 0 8px;
    font-size: 16px;
    font-weight: 700;
    color: #303133;
}
</style>
