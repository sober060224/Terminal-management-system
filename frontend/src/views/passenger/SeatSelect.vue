<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { scheduleApi, orderApi } from '../../api'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'
import { useUserStore } from '../../store/user'
import {
    PHONE_PATTERN,
    SELF_CATEGORY,
    addPreset,
    applyPresetFill,
    isValidIdCard,
    loadPresets,
    normalizeIdCard,
    normalizePhone,
    presetOptionsFor
} from '../../utils/presetPassengers'
import { formatDateTime, formatMoney, formatRouteParts, formatRouteTitle } from '../../utils/format'
import SeatMap from '../../components/SeatMap.vue'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const scheduleId = Number(route.params.id)

const MAX_SEATS = 5
const SAVE_CATEGORIES = ['家人', '朋友', '其他']
const ID_CARD_INVALID_MESSAGE = '身份证号格式不正确，请核对前 17 位、出生日期与校验位'
const PHONE_INVALID_MESSAGE = '手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9'

const schedule = ref(null)
const seats = ref([])
// 每位乘客一行，座位与乘客信息绑在同一行：删行即取消该座位。
const passengers = ref([])
const knownIdCards = ref(new Set())
const loading = ref(false)
const submitting = ref(false)
const confirmVisible = ref(false)

const selectedSeats = computed(() =>
    passengers.value.map(p => ({ seatId: p.seatId, seatNo: p.seatNo }))
)

const disabledIdCards = computed(() =>
    passengers.value.map(p => normalizeIdCard(p.idCard)).filter(Boolean)
)

const totalAmount = computed(() =>
    (Number(schedule.value?.price) || 0) * passengers.value.length
)

const currentStep = computed(() => confirmVisible.value ? 3 : 2)
const selectedSeatText = computed(() =>
    passengers.value.length ? passengers.value.map(p => p.seatNo).join('、') : '未选择'
)

let loadController = null

function refreshKnownIdCards() {
    const list = loadPresets(presetOptionsFor(userStore.profile))
    knownIdCards.value = new Set(
        list.map(preset => normalizeIdCard(preset.idCard)).filter(Boolean)
    )
}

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

function selfPresetFromProfile() {
    const profile = userStore.profile
    const name = typeof profile?.name === 'string' ? profile.name.trim() : ''
    const idCard = normalizeIdCard(profile?.idCard)
    const phone = normalizePhone(profile?.phone)
    if (!name || !isValidIdCard(idCard) || !PHONE_PATTERN.test(phone)) return null
    return { name, idCard, phone }
}

function fillSelf() {
    const selfPreset = loadPresets(presetOptionsFor(userStore.profile))
        .find(preset => preset.category === SELF_CATEGORY)
    const self = selfPreset || selfPresetFromProfile()
    if (!self) {
        ElMessage.warning('请先在个人资料中补全姓名、有效身份证号和手机号')
        return
    }
    const result = applyPresetFill(passengers.value, self)
    if (!result.ok) {
        ElMessage.warning(result.message)
        return
    }
    markFilledRow(self)
}

function validate() {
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
        await orderApi.create({
            scheduleId,
            seats: passengers.value.map(p => ({
                seatNo: p.seatNo,
                passengerName: p.passengerName.trim(),
                idCard: normalizeIdCard(p.idCard),
                phone: normalizePhone(p.phone)
            }))
        })
        archiveSelectedPassengers()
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

onMounted(() => {
    refreshKnownIdCards()
    load()
})
onBeforeUnmount(() => {
    loadController?.abort()
    loadController = null
})
</script>

<template>
    <div class="card ticket-page" v-loading="loading">
        <div class="head">
            <h2 class="page-title">选座购票</h2>
            <el-button plain @click="router.push('/')">返回班次</el-button>
        </div>

        <div class="step-guide" aria-label="购票流程">
            <span class="step-item" :class="{ done: currentStep > 1 }">1. 选择班次</span>
            <span class="step-arrow" aria-hidden="true">→</span>
            <span class="step-item" :class="{ active: currentStep === 2 }">2. 选座与乘船人</span>
            <span class="step-arrow" aria-hidden="true">→</span>
            <span class="step-item" :class="{ active: currentStep === 3 }">3. 确认并支付</span>
        </div>

        <section v-if="schedule" class="trip-summary">
            <div class="trip-route">
                <div class="trip-endpoints">
                    <strong>{{ formatRouteParts(schedule.startPort, schedule.endPort, schedule.routeName).from }}</strong>
                    <span v-if="formatRouteParts(schedule.startPort, schedule.endPort, schedule.routeName).to">→</span>
                    <strong v-if="formatRouteParts(schedule.startPort, schedule.endPort, schedule.routeName).to">{{ formatRouteParts(schedule.startPort, schedule.endPort, schedule.routeName).to }}</strong>
                </div>
                <div class="trip-policy">开航前 >2h 免手续费退票 · ≤2h 扣 20% · >1h 可改签</div>
            </div>
            <div class="trip-facts">
                <div class="trip-fact">
                    <span>执航船舶</span>
                    <strong>{{ schedule.shipName || '—' }}</strong>
                </div>
                <div class="trip-fact">
                    <span>发船时间</span>
                    <strong>{{ formatDateTime(schedule.departTime) }}</strong>
                </div>
                <div v-if="schedule.arriveTime" class="trip-fact">
                    <span>到达时间</span>
                    <strong>{{ formatDateTime(schedule.arriveTime) }}</strong>
                </div>
                <div class="trip-fact">
                    <span>票价</span>
                    <strong class="trip-price">{{ formatMoney(schedule.price) }}</strong>
                </div>
                <div class="trip-fact">
                    <span>余票</span>
                    <strong>{{ schedule.remainingSeats ?? '—' }}</strong>
                </div>
            </div>
        </section>

        <!-- 座位还在加载时先不渲染座位图：空数组会被 SeatMap 误判成「该班次暂无座位」 -->
        <div class="seat-map-shell">
            <SeatMap v-if="!loading" :seats="seats" :selected="selectedSeats" @select="onSelect" />
        </div>

        <div class="section-title">乘客信息（最多 5 张票）</div>
        <div class="preset-bar">
            <el-button class="self-fill-btn" plain @click="fillSelf">一键填入本人</el-button>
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
            <el-descriptions v-if="schedule" :column="2" border size="small" class="dialog-summary">
                <el-descriptions-item label="航线">{{ schedule.routeName || '—' }}</el-descriptions-item>
                <el-descriptions-item label="船舶">{{ schedule.shipName || '—' }}</el-descriptions-item>
                <el-descriptions-item label="发船时间">{{ formatDateTime(schedule.departTime) }}</el-descriptions-item>
                <el-descriptions-item label="票价">{{ formatMoney(schedule.price) }}</el-descriptions-item>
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
.ticket-page {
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

.trip-summary {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
    flex-wrap: wrap;
    padding: 15px 18px;
    border-radius: 10px;
    color: #F8FCFF;
    background: linear-gradient(125deg, #0B4F6C 0%, #126E82 100%);
    box-shadow: 0 4px 14px rgba(11, 79, 108, 0.16);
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

.trip-policy {
    margin-top: 6px;
    font-size: 12px;
    color: rgba(255, 255, 255, 0.88);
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

.self-fill-btn {
    color: #074764;
    border-color: #B7D9E8;
    background: #E6F4FA;
    font-weight: 600;
}

.self-fill-btn:hover,
.self-fill-btn:focus-visible {
    color: #074764;
    border-color: #68B4D2;
    background: #D5ECF4;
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
    .head {
        align-items: flex-start;
        flex-wrap: wrap;
    }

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
