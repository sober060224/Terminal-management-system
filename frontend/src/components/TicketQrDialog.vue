<script setup>
import { computed } from 'vue'
import {
    QR_MATRIX_SIZE,
    buildTicketQrPayload,
    generateQrMatrix,
    isScheduleCancelledRefund,
    ticketDisplayStatus
} from '../utils/ticketDisplay'
import { formatDateTime, formatRouteTitle } from '../utils/format'

const props = defineProps({
    modelValue: { type: Boolean, default: false },
    ticket: { type: Object, default: () => null },
    order: { type: Object, default: () => null },
    loading: { type: Boolean, default: false }
})

const emit = defineEmits(['update:modelValue'])

const viewSize = QR_MATRIX_SIZE + 4
const displayStatus = computed(() => ticketDisplayStatus(props.ticket || {}))
const qrMatrix = computed(() => generateQrMatrix(buildTicketQrPayload(props.ticket || {}, props.order)))
const qrCells = computed(() => qrMatrix.value.flatMap((row, y) =>
    row.flatMap((dark, x) => dark ? [{ x, y, key: `${y}-${x}` }] : [])
))
const refundDescription = computed(() =>
    props.ticket?.refundAmount != null ? `实退金额：${props.ticket.refundAmount} 元` : undefined
)
</script>

<template>
    <el-dialog
        title="电子票详情"
        width="460px"
        :model-value="modelValue"
        @update:model-value="emit('update:modelValue', $event)"
    >
        <div v-if="ticket" v-loading="loading" class="ticket-detail">
            <el-alert
                v-if="isScheduleCancelledRefund(ticket)"
                class="cancel-refund-alert"
                type="info"
                :closable="false"
                show-icon
                title="班次已取消，已全额退款"
                :description="refundDescription"
            />

            <div class="qr-wrap">
                <svg
                    class="ticket-qr-svg"
                    :viewBox="`0 0 ${viewSize} ${viewSize}`"
                    width="180"
                    height="180"
                    role="img"
                    :aria-label="`电子票 ${ticket.id ?? ''} 核验占位码`"
                >
                    <rect x="0" y="0" :width="viewSize" :height="viewSize" fill="#ffffff" />
                    <rect
                        v-for="cell in qrCells"
                        :key="cell.key"
                        :x="cell.x + 2"
                        :y="cell.y + 2"
                        width="1"
                        height="1"
                        fill="#111827"
                    />
                </svg>
                <p class="qr-caption">演示占位二维码，检票时请出示票号或订单号</p>
            </div>

            <el-descriptions :column="2" border size="small">
                <el-descriptions-item label="票号">{{ ticket.id ?? '—' }}</el-descriptions-item>
                <el-descriptions-item label="订单号">{{ ticket.orderId ?? order?.id ?? '—' }}</el-descriptions-item>
                <el-descriptions-item label="航线">
                    <span class="route-hero">{{ formatRouteTitle(ticket.startPort || order?.startPort, ticket.endPort || order?.endPort, ticket.routeName || order?.routeName) }}</span>
                </el-descriptions-item>
                <el-descriptions-item label="船舶">{{ ticket.shipName || order?.shipName || '—' }}</el-descriptions-item>
                <el-descriptions-item label="发船时间">
                    {{ formatDateTime(ticket.departTime || order?.departTime) }}
                </el-descriptions-item>
                <el-descriptions-item label="座位号">{{ ticket.seatNo || '—' }}</el-descriptions-item>
                <el-descriptions-item label="乘船人">{{ ticket.passengerName || '—' }}</el-descriptions-item>
                <el-descriptions-item label="状态">
                    <el-tag size="small" :type="displayStatus.type">{{ displayStatus.label }}</el-tag>
                </el-descriptions-item>
            </el-descriptions>
        </div>

        <template #footer>
            <el-button @click="emit('update:modelValue', false)">关闭</el-button>
        </template>
    </el-dialog>
</template>

<style scoped>
.ticket-detail {
    min-height: 160px;
}

.cancel-refund-alert {
    margin-bottom: 14px;
}

.qr-wrap {
    display: flex;
    flex-direction: column;
    align-items: center;
    margin-bottom: 14px;
}

.ticket-qr-svg {
    display: block;
    padding: 6px;
    border: 1px solid #e5e7eb;
    border-radius: 8px;
    background: #fff;
}

.qr-caption {
    margin: 8px 0 0;
    color: #909399;
    font-size: 12px;
}
</style>
