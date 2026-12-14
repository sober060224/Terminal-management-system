<script setup>
import { ref, watch, computed, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { scheduleApi } from '../api'
import SeatMap from './SeatMap.vue'

// 改签对话框：选「同航线 + 售票中 + 距发船 1 小时以上」的目标班次，再选目标座位。
// 失败时弹窗不关、已选班次与座位保留，用户换个座位就能重试（M-11）。
const props = defineProps({
    modelValue: { type: Boolean, default: false },
    origin: { type: Object, default: null }, // 原票 { id, scheduleId, routeId, price, departTime, ... }
    // 提交回调：返回 Promise，失败请抛错，弹窗据此决定关不关
    submit: { type: Function, default: null }
})
const emit = defineEmits(['update:modelValue', 'done'])

// 与后端 OrderService 的改签窗口一致：原班次与目标班次都要距发船 1 小时以上
const ACTION_WINDOW_MS = 60 * 60 * 1000

const schedules = ref([])
const targetSchedule = ref(null)
const seats = ref([])
const picked = ref(null)
const submitting = ref(false)

const visible = computed({
    get: () => props.modelValue,
    set: (v) => emit('update:modelValue', v)
})

function farEnough(time) {
    return !!time && new Date(time).getTime() > Date.now() + ACTION_WINDOW_MS
}

// 原班次已经不足或等于 1 小时：后端必然 409，直接把候选清空并说明原因
const originTooLate = computed(() => !!props.origin?.departTime && !farEnough(props.origin.departTime))

// 同航线可改签班次（排除原班次自身，且距发船 1 小时以上）
const candidates = computed(() =>
    originTooLate.value
        ? []
        : schedules.value.filter(s =>
            s.routeId === props.origin?.routeId
            && s.id !== props.origin?.scheduleId
            && farEnough(s.departTime)
        )
)

const emptyText = computed(() =>
    originTooLate.value
        ? '原班次距发船不足或等于 1 小时，已经不能改签'
        : '没有满足条件的同航线班次（目标班次需在发船前超过 1 小时）'
)

// 「原班次」要显示航线+时间而不是裸 id。列表接口的票只带 departTime、不带航线名，
// 但本弹窗已经拉了全量班次，用 origin.scheduleId 反查即可；查不到（原班次已发船/已删）再退回时间。
const originLabel = computed(() => {
    if (!props.origin) return ''
    const s = schedules.value.find(x => x.id === props.origin.scheduleId)
    if (s) return `${s.routeName} ${s.departTime}`
    if (props.origin.routeName) return `${props.origin.routeName} ${props.origin.departTime}`
    return props.origin.departTime ? String(props.origin.departTime) : String(props.origin.scheduleId ?? '')
})

let schedulesController = null
let seatsController = null

function abortPending() {
    schedulesController?.abort()
    schedulesController = null
    seatsController?.abort()
    seatsController = null
}

// 票价解析：缺失（null / undefined / ''）或非有限数一律返回 null；
// 不能直接 Number()：Number(null) 与 Number('') 都是 0，会被误当成真实票价 0.00。
function parseMoney(value) {
    if (value === null || value === undefined || value === '') return null
    const n = Number(value)
    return Number.isFinite(n) ? n : null
}

// 金额统一两位小数；价格缺失时给「—」而不是 0.00
function money(value) {
    const n = parseMoney(value)
    return n === null ? '—' : n.toFixed(2)
}

// 差额口径与后端 OrderService.rebookTicket 一致：目标班次票价 − 原票票价（OrderService.java:344）
const diffText = computed(() => {
    if (!targetSchedule.value) return ''
    const target = parseMoney(targetSchedule.value.price)
    const origin = parseMoney(props.origin?.price)
    if (target === null || origin === null) return `目标票价 ${money(targetSchedule.value.price)} 元`
    const diff = Number((target - origin).toFixed(2))
    if (diff === 0) return `目标票价 ${money(target)} 元，与原票价相同，无需补退差额`
    return `目标票价 ${money(target)} 元，${diff > 0 ? '应补差额' : '应退差额'} ${money(Math.abs(diff))} 元`
})

watch(visible, async (open) => {
    abortPending()
    if (open) {
        targetSchedule.value = null
        picked.value = null
        seats.value = []
        await loadSchedules()
    }
})

async function loadSchedules() {
    schedulesController?.abort()
    const controller = new AbortController()
    schedulesController = controller
    try {
        const res = await scheduleApi.list({ signal: controller.signal })
        if (schedulesController !== controller) return
        schedules.value = res.data || []
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || schedulesController !== controller) return
        schedules.value = []
        ElMessage.error(e.message || '加载班次失败')
    } finally {
        if (schedulesController === controller) {
            schedulesController = null
        }
    }
}

async function onPickSchedule(s) {
    seatsController?.abort()
    const controller = new AbortController()
    seatsController = controller
    targetSchedule.value = s
    picked.value = null
    seats.value = []
    try {
        const res = await scheduleApi.seats(s.id, { signal: controller.signal })
        if (seatsController !== controller) return
        seats.value = (res.data && res.data.seats) || []
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || seatsController !== controller) return
        seats.value = []
        ElMessage.error(e.message || '加载座位失败')
    } finally {
        if (seatsController === controller) {
            seatsController = null
        }
    }
}

onBeforeUnmount(abortPending)

async function confirm() {
    if (!targetSchedule.value) {
        ElMessage.warning('请先选择目标班次')
        return
    }
    if (!picked.value) {
        ElMessage.warning('请选择目标座位')
        return
    }
    const payload = {
        ticketId: props.origin.id,
        targetScheduleId: targetSchedule.value.id,
        targetSeatId: picked.value.seatId
    }
    submitting.value = true
    try {
        if (props.submit) {
            await props.submit(payload)
        } else {
            emit('done', payload)
        }
        ElMessage.success('改签成功')
        visible.value = false
    } catch (e) {
        // 不关弹窗、不清空：用户能直接换目标班次或座位重试
        ElMessage.error(e.message || '改签失败')
    } finally {
        submitting.value = false
    }
}
</script>

<template>
    <el-dialog v-model="visible" title="改签船票" width="720px" :close-on-click-modal="false">
        <template v-if="origin">
            <el-descriptions :column="2" border size="small" style="margin-bottom: 14px">
                <el-descriptions-item label="原班次">{{ originLabel }}</el-descriptions-item>
                <el-descriptions-item label="原票价">{{ money(origin.price) }} 元</el-descriptions-item>
            </el-descriptions>

            <div class="field">
                <div class="label">选择目标班次（仅同航线，且发船前超过 1 小时）</div>
                <el-select
                    v-model="targetSchedule"
                    placeholder="请选择目标班次"
                    style="width: 100%"
                    :no-data-text="emptyText"
                    value-key="id"
                    :disabled="!candidates.length"
                    @change="onPickSchedule"
                >
                    <el-option
                        v-for="s in candidates"
                        :key="s.id"
                        :label="`${s.routeName} ${s.departTime}（${s.shipName}） 票价 ${money(s.price)} 元`"
                        :value="s"
                    />
                </el-select>
                <div v-if="!candidates.length" class="empty-tip">{{ emptyText }}</div>
                <div v-if="diffText" class="diff-tip">{{ diffText }}</div>
            </div>

            <div class="field">
                <div class="label">选择目标座位</div>
                <SeatMap
                    v-if="targetSchedule"
                    :seats="seats"
                    :selected="picked ? [picked] : []"
                    @select="(s) => (picked = s)"
                />
                <el-empty v-else description="请先选择目标班次" />
            </div>
        </template>

        <template #footer>
            <el-button @click="visible = false">取消</el-button>
            <el-button type="primary" :loading="submitting" @click="confirm">确认改签</el-button>
        </template>
    </el-dialog>
</template>

<style scoped>
.field {
    margin-bottom: 14px;
}

.label {
    font-size: 13px;
    color: #606266;
    margin-bottom: 6px;
}

.empty-tip {
    margin-top: 6px;
    font-size: 12px;
    color: #909399;
}

.diff-tip {
    margin-top: 6px;
    font-size: 13px;
    font-weight: 600;
    color: #e6a23c;
}
</style>
