<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { orderApi } from '../api'
import TicketQrDialog from '../components/TicketQrDialog.vue'
import { orderStatusTagType, ticketDisplayStatus } from '../utils/ticketDisplay'
import { formatDateTime, formatMoney } from '../utils/format'

// 三端共用：乘客 / 售票员 / 管理员都从这里看订单详情，权限由后端判。
const route = useRoute()
const router = useRouter()

const order = ref(null)
const loading = ref(false)
const qrVisible = ref(false)
const qrTicket = ref(null)
const hasRefundTicket = computed(() =>
    Boolean(order.value?.tickets?.some(t =>
        t.status === '已退票' || t.refundAmount != null || t.refundTime || t.refundReason
    ))
)

let detailController = null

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

onMounted(load)
onBeforeUnmount(() => {
    detailController?.abort()
    detailController = null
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
            <el-descriptions title="订单信息" :column="2" border size="small" class="order-info">
                <el-descriptions-item label="航线">{{ order.routeName }}</el-descriptions-item>
                <el-descriptions-item label="船舶">{{ order.shipName }}</el-descriptions-item>
                <el-descriptions-item label="下单时间">{{ formatDateTime(order.createTime) }}</el-descriptions-item>
                <el-descriptions-item label="实收金额">{{ formatMoney(order.totalAmount) }}</el-descriptions-item>
                <el-descriptions-item label="订单号">{{ order.id }}</el-descriptions-item>
                <el-descriptions-item label="状态">
                    <el-tag :type="orderStatusTagType(order.status)">{{ order.status }}</el-tag>
                </el-descriptions-item>
                <el-descriptions-item label="支付时间">{{ order.payTime ? formatDateTime(order.payTime) : '未支付' }}</el-descriptions-item>
            </el-descriptions>

            <div class="section-title">船票信息（改签过的票按各自班次显示航线、船舶与发船时间）</div>
            <el-table :data="order.tickets" border size="small">
                <el-table-column prop="id" label="票号" width="56" />
                <el-table-column prop="seatNo" label="座位号" width="64" />
                <el-table-column prop="passengerName" label="乘船人" width="74" show-overflow-tooltip />
                <el-table-column prop="idCard" label="身份证号" min-width="145" show-overflow-tooltip />
                <el-table-column prop="phone" label="手机号" width="104" />
                <el-table-column prop="price" label="票价" width="74">
                    <template #default="{ row }">{{ formatMoney(row.price) }}</template>
                </el-table-column>
                <el-table-column prop="routeName" label="航线" min-width="96" show-overflow-tooltip />
                <el-table-column prop="shipName" label="船舶" width="78" show-overflow-tooltip />
                <el-table-column prop="departTime" label="发船时间" min-width="134">
                    <template #default="{ row }">{{ formatDateTime(row.departTime) }}</template>
                </el-table-column>
                <el-table-column prop="status" label="票状态" width="72">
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
                <el-table-column label="操作" width="62" fixed="right">
                    <template #default="{ row }">
                        <el-button size="small" type="info" link @click="openQr(row)">电子票</el-button>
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

.section-title {
    margin: 0 0 8px;
    font-size: 16px;
    font-weight: 700;
    color: #303133;
}
</style>
