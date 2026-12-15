<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { scheduleApi, sellerOrderApi } from '../../api'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'
import { useUserStore } from '../../store/user'
import {
    PHONE_PATTERN,
    addPreset,
    applyPresetFill,
    isValidIdCard,
    loadPresets,
    normalizeIdCard,
    normalizePhone,
    presetOptionsFor
} from '../../utils/presetPassengers'
import { formatDateTime, formatMoney, formatMoneyNumber, formatRouteParts, formatRouteTitle } from '../../utils/format'
import SeatMap from '../../components/SeatMap.vue'

const router = useRouter()
const userStore = useUserStore()

const MAX_SEATS = 5
const SAVE_CATEGORIES = ['家人', '朋友', '其他']
const ID_CARD_INVALID_MESSAGE = '身份证号格式不正确，请核对前 17 位、出生日期与校验位'
const PHONE_INVALID_MESSAGE = '手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9'

const schedules = ref([])
const target = ref(null)
const seats = ref([])
const seatsLoading = ref(false)
// 座位请求序号：只有最后一次选班次的响应才允许落地
let seatRequestSeq = 0
// 每位乘客一行，座位与乘客信息绑在同一行：删行即取消该座位。
const passengers = ref([])
const knownIdCards = ref(new Set())
const submitting = ref(false)
const confirmVisible = ref(false)

const selectedSeats = computed(() =>
    passengers.value.map(p => ({ seatId: p.seatId, seatNo: p.seatNo }))
)

const disabledIdCards = computed(() =>
    passengers.value.map(p => normalizeIdCard(p.idCard)).filter(Boolean)
)

const totalAmount = computed(() =>
    (Number(target.value?.price) || 0) * passengers.value.length
)

const currentStep = computed(() => {
    if (confirmVisible.value) return 3
    return target.value ? 2 : 1
})

const selectedSeatText = computed(() =>
    passengers.value.length ? passengers.value.map(p => p.seatNo).join('、') : '未选择'
)

function refreshKnownIdCards() {
    const list = loadPresets(presetOptionsFor(userStore.profile))
    knownIdCards.value = new Set(
        list.map(preset => normalizeIdCard(preset.idCard)).filter(Boolean)
    )
}

function scheduleLabel(schedule) {
    const title = formatRouteTitle(schedule.startPort, schedule.endPort, schedule.routeName)
    const shipInfo = schedule.shipType ? `${schedule.shipName || '—'}·${schedule.shipType}` : (schedule.shipName || '—')
    const remain = schedule.remainingSeats != null ? ` · 余 ${schedule.remainingSeats} 座` : ''
    return `${title} · ${formatDateTime(schedule.departTime)} · ${shipInfo} · ¥${formatMoneyNumber(schedule.price)}${remain}`
}

async function loadSchedules() {
    const res = await scheduleApi.list()
    schedules.value = res.data || []
}

async function onPickSchedule(s) {
    target.value = s
    passengers.value = []
    await loadSeats()
}

// 只刷新座位图、不动已填的乘客行：下单失败后用它把已被占的座位标出来
async function loadSeats() {
    const seq = ++seatRequestSeq
    // 先清空旧座位：请求返回前不能显示上一班次的座位图，也不能让「暂无座位」先闪一下
    seats.value = []
    seatsLoading.value = true
    try {
        const res = await scheduleApi.seats(target.value.id)
        // 连切两个班次时，慢的那次响应不能覆盖后选的那个
        if (seq === seatRequestSeq) {
            seats.value = (res.data && res.data.seats) || []
        }
    } catch (e) {
        if (seq === seatRequestSeq) {
            ElMessage.error(e.message || '加载座位失败')
        }
    } finally {
        if (seq === seatRequestSeq) {
            seatsLoading.value = false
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
        phone: '',
        idCardTouched: false,
        phoneTouched: false,
        manualEntry: true,
        saveToPreset: false,
        presetCategory: '其他'
    })
}

function removeRow(index) {
    passengers.value.splice(index, 1)
}

function onIdCardInput(row, value) {
    row.idCard = normalizeIdCard(value)
    row.manualEntry = true
}

function onIdCardBlur(row) {
    row.idCard = normalizeIdCard(row.idCard)
    row.idCardTouched = true
}

function onPhoneBlur(row) {
    row.phone = normalizePhone(row.phone)
    row.phoneTouched = true
}

function idCardError(row) {
    if (!row.idCardTouched) return ''
    const idCard = normalizeIdCard(row.idCard)
    if (!idCard) return '请输入身份证号'
    return isValidIdCard(idCard) ? '' : ID_CARD_INVALID_MESSAGE
}

function phoneError(row) {
    if (!row.phoneTouched) return ''
    const phone = normalizePhone(row.phone)
    if (!phone) return '请输入手机号'
    return PHONE_PATTERN.test(phone) ? '' : PHONE_INVALID_MESSAGE
}

function isKnownPassenger(row) {
    const idCard = normalizeIdCard(row.idCard)
    return Boolean(idCard) && knownIdCards.value.has(idCard)
}

function canOfferPresetSave(row) {
    const idCard = normalizeIdCard(row.idCard)
    return Boolean(idCard)
        && row.manualEntry !== false
        && !knownIdCards.value.has(idCard)
}

function markFilledRow(preset) {
    const idCard = normalizeIdCard(preset.idCard)
    const row = passengers.value.find(p => normalizeIdCard(p.idCard) === idCard)
    if (row) {
        row.manualEntry = false
        row.saveToPreset = false
    }
}

function fillPreset(preset, done) {
    const result = applyPresetFill(passengers.value, preset)
    if (result.ok) {
        markFilledRow(preset)
    } else {
        ElMessage.warning(result.message)
    }
    // 告诉选择器填成功还是被拒绝：成功就保留选中项，被拒绝才回到占位符
    done(result.ok)
}

function validate() {
    if (!target.value) {
        ElMessage.warning('请选择班次')
        return false
    }
    if (!passengers.value.length) {
        ElMessage.warning('请选择座位')
        return false
    }
    for (const p of passengers.value) {
        p.idCard = normalizeIdCard(p.idCard)
        p.phone = normalizePhone(p.phone)
        p.idCardTouched = true
        p.phoneTouched = true
        if (!p.passengerName.trim()) {
            ElMessage.warning(`请填写 ${p.seatNo} 的乘船人姓名`)
            return false
        }
        if (!isValidIdCard(p.idCard)) {
            ElMessage.warning(`请填写 ${p.seatNo} 的有效 18 位身份证号`)
            return false
        }
        if (!PHONE_PATTERN.test(p.phone)) {
            ElMessage.warning(`请填写 ${p.seatNo} 的有效 11 位手机号`)
            return false
        }
    }
    return true
}

function openConfirm() {
    if (validate()) confirmVisible.value = true
}

function archiveSelectedPassengers() {
    const options = presetOptionsFor(userStore.profile)
    const existingIds = new Set(
        loadPresets(options).map(preset => normalizeIdCard(preset.idCard)).filter(Boolean)
    )
    for (const p of passengers.value) {
        if (!p.saveToPreset) continue
        const idCard = normalizeIdCard(p.idCard)
        const phone = normalizePhone(p.phone)
        if (!idCard || existingIds.has(idCard) || !isValidIdCard(idCard) || !PHONE_PATTERN.test(phone)) {
            continue
        }
        const category = SAVE_CATEGORIES.includes(p.presetCategory) ? p.presetCategory : '其他'
        const result = addPreset({
            name: p.passengerName.trim(),
            idCard,
            phone,
            category
        }, options)
        if (result.ok) existingIds.add(idCard)
    }
    refreshKnownIdCards()
}

async function submit() {
    submitting.value = true
    try {
        await sellerOrderApi.create({
            scheduleId: target.value.id,
            seats: passengers.value.map(p => ({
                seatNo: p.seatNo,
                passengerName: p.passengerName.trim(),
                idCard: normalizeIdCard(p.idCard),
                phone: normalizePhone(p.phone)
            }))
        })
        archiveSelectedPassengers()
        confirmVisible.value = false
        ElMessage.success('代售成功，请在 15 分钟内完成支付')
        passengers.value = []
        try {
            await onPickSchedule(target.value)
        } catch {
            seats.value = []
        }
        try {
            await ElMessageBox.confirm('是否前往代售订单查看？', '代售成功', {
                confirmButtonText: '去代售订单',
                cancelButtonText: '继续售票',
                type: 'success'
            })
            router.push('/seller/orders')
        } catch {
            // 选择继续售票，留在当前页
        }
    } catch (e) {
        ElMessage.error(e.message || '代售失败')
        // 失败多半是座位已被别人占走：先关掉确认弹窗，再重新拉一次座位图，
        // 否则弹窗会盖住刷新后的座位，看不出到底哪几个座位变了
        confirmVisible.value = false
        await loadSeats()
    } finally {
        submitting.value = false
    }
}

onMounted(() => {
    refreshKnownIdCards()
    loadSchedules()
})
</script>

<template>
    <div class="card seller-page">
        <div class="head">
            <h2 class="page-title">代售开票</h2>
        </div>

        <div class="step-guide" aria-label="购票流程">
            <span class="step-item" :class="{ active: currentStep === 1 }">1. 选择班次</span>
            <span class="step-arrow" aria-hidden="true">→</span>
            <span class="step-item" :class="{ done: currentStep > 1, active: currentStep === 2 }">2. 选座与乘船人</span>
            <span class="step-arrow" aria-hidden="true">→</span>
            <span class="step-item" :class="{ active: currentStep === 3 }">3. 确认并支付</span>
        </div>

        <div class="schedule-picker">
            <span class="label">选择班次</span>
            <el-select
                v-model="target"
                class="schedule-select"
                placeholder="搜索或选择在售班次"
                value-key="id"
                filterable
                @change="onPickSchedule"
            >
                <el-option
                    v-for="s in schedules"
                    :key="s.id"
                    :label="scheduleLabel(s)"
                    :value="s"
                    :disabled="s.remainingSeats != null && Number(s.remainingSeats) <= 0"
                />
            </el-select>
        </div>

        <section class="trip-summary" :class="{ empty: !target }">
            <template v-if="target">
                <div class="trip-route">
                    <div class="trip-endpoints">
                        <strong>{{ formatRouteParts(target.startPort, target.endPort, target.routeName).from }}</strong>
                        <span v-if="formatRouteParts(target.startPort, target.endPort, target.routeName).to">→</span>
                        <strong v-if="formatRouteParts(target.startPort, target.endPort, target.routeName).to">{{ formatRouteParts(target.startPort, target.endPort, target.routeName).to }}</strong>
                    </div>
                </div>
                <div class="trip-facts">
                    <div class="trip-fact">
                        <span>执航船舶</span>
                        <strong>{{ target.shipName || '—' }}</strong>
                    </div>
                    <div class="trip-fact">
                        <span>发船时间</span>
                        <strong>{{ formatDateTime(target.departTime) }}</strong>
                    </div>
                    <div v-if="target.arriveTime" class="trip-fact">
                        <span>到达时间</span>
                        <strong>{{ formatDateTime(target.arriveTime) }}</strong>
                    </div>
                    <div class="trip-fact">
                        <span>票价</span>
                        <strong class="trip-price">{{ formatMoney(target.price) }}</strong>
                    </div>
                    <div v-if="target.remainingSeats !== undefined" class="trip-fact">
                        <span>余票</span>
                        <strong>{{ target.remainingSeats }}</strong>
                    </div>
                </div>
            </template>
            <div v-else class="trip-empty">选择班次后显示航程、发船时间与票价</div>
        </section>

        <div class="field">
            <span class="label">选择座位（最多 5 个）</span>
            <div class="seat-map-shell">
                <SeatMap v-if="target && !seatsLoading" :seats="seats" :selected="selectedSeats" @select="onSelect" />
                <el-empty v-else-if="seatsLoading" description="座位加载中" />
                <el-empty v-else description="请先选择班次" />
            </div>
        </div>

        <div class="section-title">乘客信息</div>
        <div class="preset-bar">
            <PresetPassengerSelect
                :disabled-id-cards="disabledIdCards"
                @fill="fillPreset"
            />
        </div>
        <el-table class="passenger-table" :data="passengers" border size="small" empty-text="点击上方座位开始填写">
            <el-table-column prop="seatNo" label="座位号" width="76" />
            <el-table-column label="姓名" min-width="116">
                <template #default="{ row }">
                    <el-input
                        v-model="row.passengerName"
                        placeholder="乘船人姓名"
                        @input="row.manualEntry = true"
                    />
                </template>
            </el-table-column>
            <el-table-column label="身份证号" min-width="220">
                <template #default="{ row }">
                    <el-input
                        :model-value="row.idCard"
                        placeholder="18 位身份证号"
                        maxlength="18"
                        show-word-limit
                        :class="{ 'input-invalid': Boolean(idCardError(row)) }"
                        @update:model-value="value => onIdCardInput(row, value)"
                        @blur="onIdCardBlur(row)"
                    />
                    <div v-if="idCardError(row)" class="field-error">{{ idCardError(row) }}</div>
                </template>
            </el-table-column>
            <el-table-column label="手机号" min-width="165">
                <template #default="{ row }">
                    <el-input
                        v-model="row.phone"
                        placeholder="11 位手机号"
                        maxlength="11"
                        :class="{ 'input-invalid': Boolean(phoneError(row)) }"
                        @input="row.manualEntry = true"
                        @blur="onPhoneBlur(row)"
                    />
                    <div v-if="phoneError(row)" class="field-error">{{ phoneError(row) }}</div>
                </template>
            </el-table-column>
            <el-table-column label="常用乘客" width="224">
                <template #default="{ row }">
                    <div v-if="canOfferPresetSave(row)" class="preset-save-cell">
                        <el-checkbox v-model="row.saveToPreset" size="small">保存到常用乘客</el-checkbox>
                        <el-select
                            v-model="row.presetCategory"
                            class="relation-select"
                            size="small"
                            placeholder="关系"
                            :disabled="!row.saveToPreset"
                        >
                            <el-option
                                v-for="category in SAVE_CATEGORIES"
                                :key="category"
                                :label="category"
                                :value="category"
                            />
                        </el-select>
                    </div>
                    <span v-else-if="isKnownPassenger(row)" class="preset-saved">已收录</span>
                    <span v-else-if="normalizeIdCard(row.idCard)" class="preset-saved">已填入</span>
                    <span v-else class="preset-hint">填写证件后可保存</span>
                </template>
            </el-table-column>
            <el-table-column label="操作" width="76">
                <template #default="{ $index }">
                    <el-button link type="danger" @click="removeRow($index)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div class="order-summary-bar">
            <div class="summary-seats">
                <span class="summary-label">已选座号</span>
                <strong class="summary-seat-list">{{ selectedSeatText }}</strong>
                <span class="summary-count">共 {{ passengers.length }} 张</span>
            </div>
            <div class="summary-checkout">
                <div class="summary-total">
                    <span>合计</span>
                    <strong>{{ formatMoney(totalAmount) }}</strong>
                </div>
                <el-button class="btn-cta-accent" @click="openConfirm">确认订单</el-button>
            </div>
        </div>

        <el-dialog v-model="confirmVisible" title="确认订单" width="760px" :close-on-click-modal="false">
            <el-descriptions v-if="target" :column="2" border size="small" class="dialog-summary">
                <el-descriptions-item label="航线">{{ target.routeName || '—' }}</el-descriptions-item>
                <el-descriptions-item label="船舶">{{ target.shipName || '—' }}</el-descriptions-item>
                <el-descriptions-item label="发船时间">{{ formatDateTime(target.departTime) }}</el-descriptions-item>
                <el-descriptions-item label="票价">{{ formatMoney(target.price) }}</el-descriptions-item>
                <el-descriptions-item label="座位号" :span="2">
                    {{ selectedSeatText }}
                </el-descriptions-item>
            </el-descriptions>

            <el-table :data="passengers" border size="small">
                <el-table-column prop="seatNo" label="座位号" width="90" />
                <el-table-column prop="passengerName" label="姓名" />
                <el-table-column prop="idCard" label="身份证号" width="190" />
                <el-table-column prop="phone" label="手机号" width="130" />
            </el-table>

            <div class="dialog-total">
                共 {{ passengers.length }} 张，合计 <strong>{{ formatMoney(totalAmount) }}</strong>
            </div>

            <template #footer>
                <el-button @click="confirmVisible = false">取消</el-button>
                <el-button class="btn-cta-accent" :loading="submitting" @click="submit">提交订单</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
.seller-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
}

.head .page-title {
    margin: 0;
}

.step-guide {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
    padding: 10px 14px;
    border: 1px solid #D3E3EC;
    border-radius: 10px;
    background: #F6FAFC;
    color: #526071;
    font-size: 13px;
}

.step-item {
    padding: 4px 9px;
    border-radius: 999px;
}

.step-item.done {
    color: #0F766E;
}

.step-item.active {
    color: #074764;
    background: #E6F4FA;
    font-weight: 700;
}

.step-arrow {
    color: #94A3B8;
}

.schedule-picker {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.schedule-select {
    width: min(560px, 100%);
}

.label {
    color: #334155;
    font-size: 13px;
    font-weight: 600;
}

.trip-summary {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
    flex-wrap: wrap;
    min-height: 76px;
    padding: 15px 18px;
    border-radius: 10px;
    color: #F8FCFF;
    background: linear-gradient(125deg, #0B4F6C 0%, #126E82 100%);
    box-shadow: 0 4px 14px rgba(11, 79, 108, 0.16);
}

.trip-summary.empty {
    align-items: center;
    justify-content: flex-start;
    border: 1px dashed #B9D1DF;
    color: #526071;
    background: #F6FAFC;
    box-shadow: none;
}

.trip-empty {
    font-size: 13px;
}

.trip-endpoints {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 19px;
}

.trip-endpoints span {
    color: #9FE3F2;
    font-weight: 700;
}

.trip-route-name {
    margin-top: 4px;
    color: rgba(248, 252, 255, 0.72);
    font-size: 12px;
}

.trip-facts {
    display: flex;
    align-items: center;
    gap: 18px;
    flex-wrap: wrap;
}

.trip-fact {
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 84px;
}

.trip-fact span {
    color: rgba(248, 252, 255, 0.68);
    font-size: 12px;
}

.trip-fact strong {
    color: #FFFFFF;
    font-size: 13px;
    font-weight: 600;
}

.trip-fact .trip-price {
    color: #FDE68A;
    font-size: 16px;
}

.field {
    display: flex;
    flex-direction: column;
    gap: 8px;
}

.seat-map-shell :deep(.seat-map) {
    border: 1px solid #C8D9E4;
    border-radius: 10px;
    background: #F7FAFC;
    padding: 14px;
}

.seat-map-shell :deep(.legend) {
    gap: 18px;
    color: #334155;
}

.seat-map-shell :deep(.dot.available) {
    background: #0B6E99;
}

.seat-map-shell :deep(.dot.locked) {
    background: #B45309;
}

.seat-map-shell :deep(.dot.sold) {
    background: #64748B;
}

.seat-map-shell :deep(.dot.picked) {
    background: #074764;
}

.seat-map-shell :deep(.row-label) {
    color: #526071;
}

.seat-map-shell :deep(.seat) {
    width: 44px;
    height: 36px;
    border: 1px solid #AFC3D0;
    border-radius: 6px;
    background: #FFFFFF;
    color: #334155;
    font-weight: 600;
    transition: background-color 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

.seat-map-shell :deep(.seat.s-可选) {
    border-color: #68B4D2;
    background: #E6F4FA;
    color: #074764;
}

.seat-map-shell :deep(.seat.s-可选:hover:not(:disabled)) {
    border-color: #0B6E99;
    background: #D5ECF4;
    box-shadow: 0 0 0 2px rgba(11, 110, 153, 0.12);
}

.seat-map-shell :deep(.seat.picked) {
    border-color: #074764;
    background: #0B6E99;
    color: #FFFFFF;
    box-shadow: 0 0 0 2px rgba(11, 110, 153, 0.22);
    font-weight: 700;
}

.seat-map-shell :deep(.seat.s-锁定) {
    border-color: #E7C182;
    background: #FEF3C7;
    color: #92400E;
}

.seat-map-shell :deep(.seat.s-已售) {
    border-color: #CBD5E1;
    background: #F1F5F9;
    color: #64748B;
}

.seat-map-shell :deep(.seat.s-不可用) {
    border-color: #FBC4C4;
    background: #FEF0F0;
    color: #C45656;
}

.section-title {
    margin: 2px 0 0;
    color: #334155;
    font-size: 14px;
    font-weight: 600;
}

.preset-bar {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.field-error {
    margin-top: 3px;
    color: #DC2626;
    font-size: 12px;
    line-height: 1.35;
}

.input-invalid :deep(.el-input__wrapper) {
    box-shadow: 0 0 0 1px #DC2626 inset;
}

.preset-save-cell {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 6px;
}

.relation-select {
    width: 92px;
}

.preset-saved {
    display: inline-flex;
    padding: 2px 8px;
    border-radius: 999px;
    color: #0F766E;
    background: #CCFBF1;
    font-size: 12px;
    font-weight: 600;
}

.preset-hint {
    color: #64748B;
    font-size: 12px;
}

.order-summary-bar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    flex-wrap: wrap;
    margin-top: 2px;
    padding: 14px 16px;
    border: 1px solid #CFDDE7;
    border-radius: 10px;
    background: linear-gradient(90deg, #F6FAFC 0%, #FFFFFF 100%);
}

.summary-seats,
.summary-checkout {
    display: flex;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
}

.summary-label {
    color: #526071;
    font-size: 12px;
}

.summary-seat-list {
    color: #0F172A;
    font-size: 14px;
}

.summary-count {
    padding: 2px 8px;
    border-radius: 999px;
    color: #0B6E99;
    background: #E6F4FA;
    font-size: 12px;
    font-weight: 600;
}

.summary-total {
    display: flex;
    align-items: baseline;
    gap: 8px;
    color: #526071;
    font-size: 13px;
}

.summary-total strong {
    color: #B45309;
    font-size: 23px;
    font-weight: 800;
    line-height: 1;
}

.dialog-summary {
    margin-bottom: 14px;
}

.dialog-total {
    margin-top: 12px;
    text-align: right;
    color: #526071;
}

.dialog-total strong {
    color: #B45309;
    font-size: 18px;
}

@media (max-width: 768px) {
    .trip-summary {
        align-items: flex-start;
        flex-direction: column;
    }

    .order-summary-bar {
        align-items: flex-start;
        flex-direction: column;
    }

    .summary-checkout {
        width: 100%;
        justify-content: space-between;
    }
}

@media (prefers-reduced-motion: reduce) {
    .seat-map-shell :deep(.seat) {
        transition: none;
    }
}
</style>
