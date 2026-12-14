<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { scheduleApi, orderApi } from '../../api'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'
import { applyPresetFill } from '../../utils/presetPassengers'
import SeatMap from '../../components/SeatMap.vue'

const route = useRoute()
const router = useRouter()
const scheduleId = Number(route.params.id)

const MAX_SEATS = 5
const cardPattern = /^\d{17}[\dXx]$/
const phonePattern = /^1[3-9]\d{9}$/

const schedule = ref(null)
const seats = ref([])
// 每位乘客一行，座位与乘客信息绑在同一行：删行即取消该座位。
const passengers = ref([])
const loading = ref(false)
const submitting = ref(false)
const confirmVisible = ref(false)

const selectedSeats = computed(() =>
    passengers.value.map(p => ({ seatId: p.seatId, seatNo: p.seatNo }))
)

const totalAmount = computed(() => {
    if (!schedule.value) return '0.00'
    return (Number(schedule.value.price) * passengers.value.length).toFixed(2)
})

let loadController = null

async function load() {
    loadController?.abort()
    const controller = new AbortController()
    loadController = controller
    loading.value = true
    try {
        const [sRes, seatsRes] = await Promise.all([
            scheduleApi.detail(scheduleId, { signal: controller.signal }),
            scheduleApi.seats(scheduleId, { signal: controller.signal })
        ])
        if (loadController !== controller) return
        schedule.value = sRes.data
        seats.value = (seatsRes.data && seatsRes.data.seats) || []
    } catch (e) {
        if (e?.code === 'ERR_CANCELED' || loadController !== controller) return
        ElMessage.error(e.message || '加载班次失败')
    } finally {
        if (loadController === controller) {
            loadController = null
            loading.value = false
        }
    }
}

function onSelect(seat) {
    const index = passengers.value.findIndex(p => p.seatId === seat.seatId)
    if (index >= 0) {
        passengers.value.splice(index, 1)
        return
    }
    if (passengers.value.length >= MAX_SEATS) {
        ElMessage.warning('最多选择 5 张票')
        return
    }
    passengers.value.push({
        seatId: seat.seatId,
        seatNo: seat.seatNo,
        passengerName: '',
        idCard: '',
        phone: ''
    })
}

function removeRow(index) {
    passengers.value.splice(index, 1)
}

function fillPreset(preset, done) {
    const result = applyPresetFill(passengers.value, preset)
    if (!result.ok) {
        ElMessage.warning(result.message)
    }
    // 告诉选择器填成功还是被拒绝：成功就保留选中项，被拒绝才回到占位符
    done(result.ok)
}

function validate() {
    if (!passengers.value.length) {
        ElMessage.warning('请选择座位')
        return false
    }
    for (const p of passengers.value) {
        if (!p.passengerName.trim()) {
            ElMessage.warning(`请填写 ${p.seatNo} 的乘船人姓名`)
            return false
        }
        if (!cardPattern.test(p.idCard.trim())) {
            ElMessage.warning(`请填写 ${p.seatNo} 的 18 位身份证号`)
            return false
        }
        if (!phonePattern.test(p.phone.trim())) {
            ElMessage.warning(`请填写 ${p.seatNo} 的 11 位手机号`)
            return false
        }
    }
    return true
}

function openConfirm() {
    if (validate()) confirmVisible.value = true
}

async function submit() {
    submitting.value = true
    try {
        await orderApi.create({
            scheduleId,
            seats: passengers.value.map(p => ({
                seatNo: p.seatNo,
                passengerName: p.passengerName.trim(),
                idCard: p.idCard.trim(),
                phone: p.phone.trim()
            }))
        })
        confirmVisible.value = false
        ElMessage.success('下单成功，请在 15 分钟内完成支付')
        router.push('/my-orders')
    } catch (e) {
        ElMessage.error(e.message || '下单失败')
        // 失败多半是座位已被别人占走：先关掉确认弹窗，再重新拉一次座位图，
        // 否则弹窗会盖住刷新后的座位，看不出到底哪几个座位变了
        confirmVisible.value = false
        await load()
    } finally {
        submitting.value = false
    }
}

onMounted(load)
onBeforeUnmount(() => {
    loadController?.abort()
    loadController = null
})
</script>

<template>
    <div class="card" v-loading="loading">
        <div class="head">
            <h2 class="page-title">选座购票</h2>
            <el-button @click="router.push('/')">返回班次</el-button>
        </div>

        <el-descriptions v-if="schedule" :column="3" border size="small" style="margin-bottom: 14px">
            <el-descriptions-item label="航线">{{ schedule.routeName }}</el-descriptions-item>
            <el-descriptions-item label="船舶">{{ schedule.shipName }}</el-descriptions-item>
            <el-descriptions-item label="发船时间">{{ schedule.departTime }}</el-descriptions-item>
            <el-descriptions-item label="票价">{{ schedule.price }} 元</el-descriptions-item>
            <el-descriptions-item label="余票">{{ schedule.remainingSeats }}</el-descriptions-item>
            <el-descriptions-item label="已选座位">
                {{ passengers.length ? passengers.map(p => p.seatNo).join('、') : '未选择' }}
            </el-descriptions-item>
        </el-descriptions>

        <!-- 座位还在加载时先不渲染座位图：空数组会被 SeatMap 误判成「该班次暂无座位」 -->
        <SeatMap v-if="!loading" :seats="seats" :selected="selectedSeats" @select="onSelect" />

        <div class="section-title">乘客信息（最多 5 张票）</div>
        <div class="preset-bar">
            <PresetPassengerSelect
                :disabled-id-cards="passengers.map(p => p.idCard)"
                @fill="fillPreset"
            />
        </div>
        <el-table :data="passengers" border size="small" empty-text="点击上方座位开始填写">
            <el-table-column prop="seatNo" label="座位号" width="90" />
            <el-table-column label="姓名">
                <template #default="{ row }">
                    <el-input v-model="row.passengerName" placeholder="乘船人姓名" />
                </template>
            </el-table-column>
            <el-table-column label="身份证号">
                <template #default="{ row }">
                    <el-input v-model="row.idCard" placeholder="18 位身份证号" maxlength="18" />
                </template>
            </el-table-column>
            <el-table-column label="手机号">
                <template #default="{ row }">
                    <el-input v-model="row.phone" placeholder="11 位手机号" maxlength="11" />
                </template>
            </el-table-column>
            <el-table-column label="操作" width="80">
                <template #default="{ $index }">
                    <el-button link type="danger" @click="removeRow($index)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div class="footer">
            <span class="total">合计 {{ totalAmount }} 元</span>
            <el-button type="primary" @click="openConfirm">确认订单</el-button>
        </div>

        <el-dialog v-model="confirmVisible" title="确认订单" width="760px" :close-on-click-modal="false">
            <el-descriptions v-if="schedule" :column="2" border size="small" style="margin-bottom: 14px">
                <el-descriptions-item label="航线">{{ schedule.routeName }}</el-descriptions-item>
                <el-descriptions-item label="船舶">{{ schedule.shipName }}</el-descriptions-item>
                <el-descriptions-item label="发船时间">{{ schedule.departTime }}</el-descriptions-item>
                <el-descriptions-item label="座位号">
                    {{ passengers.map(p => p.seatNo).join('、') }}
                </el-descriptions-item>
            </el-descriptions>

            <el-table :data="passengers" border size="small">
                <el-table-column prop="seatNo" label="座位号" width="90" />
                <el-table-column prop="passengerName" label="姓名" />
                <el-table-column prop="idCard" label="身份证号" width="190" />
                <el-table-column prop="phone" label="手机号" width="130" />
            </el-table>

            <div class="total dialog-total">共 {{ passengers.length }} 张，合计 {{ totalAmount }} 元</div>

            <template #footer>
                <el-button @click="confirmVisible = false">取消</el-button>
                <el-button type="primary" :loading="submitting" @click="submit">提交订单</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 14px;
}

.section-title {
    margin: 16px 0 8px;
    font-size: 14px;
    color: #606266;
}

.footer {
    margin-top: 14px;
    display: flex;
    align-items: center;
    justify-content: flex-end;
    gap: 16px;
}

.total {
    color: #e6a23c;
    font-weight: 600;
}

.dialog-total {
    margin-top: 12px;
    text-align: right;
}
.preset-bar {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 8px;
}

</style>
