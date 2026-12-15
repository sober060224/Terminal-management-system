<script setup>
import { computed } from 'vue'

// 座位号规则（database.sql CHECK）：1-2 个大写字母 + 1-4 数字，如 A1 / AB4。
// 按排（字母）分组，每排内按座位号排序，渲染成带船头/靠窗/过道标示的 12306 风格座舱网格。
const props = defineProps({
    seats: { type: Array, required: true }, // [{ seatId, seatNo, state }]
    selected: { type: Array, default: () => [] }, // 选中的 [{ seatId, seatNo }]
    disabled: { type: Boolean, default: false },
    // 管理员的船级座位配置：每个座位都能点击，在「可选 / 不可用」之间切换
    configurable: { type: Boolean, default: false }
})
const emit = defineEmits(['select', 'toggle'])

const rows = computed(() => {
    const map = new Map()
    for (const s of props.seats) {
        const row = s.seatNo.replace(/[0-9]+$/, '')
        if (!map.has(row)) map.set(row, [])
        map.get(row).push(s)
    }
    return [...map.entries()]
        .sort((a, b) => a[0].localeCompare(b[0]))
        .map(([row, list]) => ({
            row,
            seats: list.sort((a, b) => Number(a.seatNo.match(/\d+$/)[0]) - Number(b.seatNo.match(/\d+$/)[0]))
        }))
})

const counts = computed(() => {
    const c = { 可选: 0, 锁定: 0, 已售: 0, 不可用: 0 }
    for (const s of props.seats) {
        if (c[s.state] !== undefined) c[s.state] += 1
    }
    return c
})

function isSelected(seat) {
    return props.selected.some(s => s.seatId === seat.seatId)
}

// 普通模式只有「可选」允许点；配置模式点击用于切换可用/不可用，不执行选座。
function selectable(seat) {
    if (props.disabled) return false
    if (props.configurable) return true
    return seat.state === '可选'
}

function onClick(seat) {
    if (!selectable(seat)) return
    if (props.configurable) {
        emit('toggle', { seatId: seat.seatId, seatNo: seat.seatNo, state: seat.state })
        return
    }
    emit('select', { seatId: seat.seatId, seatNo: seat.seatNo })
}
</script>

<template>
    <div class="seat-map" v-if="rows.length">
        <div class="cabin-head">
            <span class="bow-indicator">▲ 船头方向</span>
            <div class="legend">
                <span class="lg"><i class="dot available" />可选 <strong>{{ counts['可选'] }}</strong></span>
                <span class="lg"><i class="dot locked" />锁定 <strong>{{ counts['锁定'] }}</strong></span>
                <span class="lg"><i class="dot sold" />已售 <strong>{{ counts['已售'] }}</strong></span>
                <span class="lg"><i class="dot unavailable" />不可用 <strong>{{ counts['不可用'] }}</strong></span>
                <span class="lg"><i class="dot picked" />已选 <strong>{{ selected.length }}</strong></span>
            </div>
        </div>
        <div class="col-header" aria-hidden="true">
            <span class="row-label" />
            <span class="col-tag win">靠窗</span>
            <span class="col-tag">2</span>
            <span class="aisle-label">过道</span>
            <span class="col-tag">3</span>
            <span class="col-tag win">靠窗</span>
        </div>
        <div class="grid">
            <div class="row" v-for="r in rows" :key="r.row">
                <span class="row-label">{{ r.row }}排</span>
                <template v-for="(s, idx) in r.seats" :key="s.seatId">
                    <span v-if="idx === 2" class="aisle-gap" aria-hidden="true" />
                    <button
                        type="button"
                        class="seat"
                        :class="[`s-${s.state}`, { picked: isSelected(s) }]"
                        :disabled="!selectable(s)"
                        @click="onClick(s)"
                    >{{ s.seatNo }}</button>
                </template>
            </div>
        </div>
    </div>
    <el-empty v-else description="该班次暂无座位" />
</template>

<style scoped>
.seat-map {
    max-height: 460px;
    overflow: auto;
    background: #F8FBFD;
    border: 1px solid #D8E4EC;
    border-radius: 10px;
    padding: 12px 14px;
}

.cabin-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
    margin-bottom: 10px;
    padding-bottom: 8px;
    border-bottom: 1px dashed #D8E4EC;
}

.bow-indicator {
    padding: 2px 10px;
    border-radius: 999px;
    background: #E6F4FA;
    color: #074764;
    font-size: 12px;
    font-weight: 700;
}

.legend {
    display: flex;
    gap: 14px;
    font-size: 12px;
    color: #334155;
    flex-wrap: wrap;
}

.lg {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    font-variant-numeric: tabular-nums;
}

.dot {
    display: inline-block;
    width: 10px;
    height: 10px;
    border-radius: 3px;
}

.dot.available { background: #0F766E; }
.dot.locked { background: #D97706; }
.dot.sold { background: #CBD5E1; }
.dot.unavailable { background: #F56C6C; }
.dot.picked { background: #0B6E99; }

.col-header {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 6px;
    font-size: 11px;
    color: #526071;
}

.col-tag {
    width: 44px;
    text-align: center;
    font-weight: 600;
}

.col-tag.win {
    color: #0B6E99;
}

.aisle-label {
    width: 28px;
    text-align: center;
    color: #94A3B8;
    font-size: 11px;
}

.aisle-gap {
    display: inline-block;
    width: 28px;
    flex-shrink: 0;
}

.row {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 6px;
}

.row-label {
    width: 42px;
    font-size: 12px;
    font-weight: 600;
    color: #526071;
    flex-shrink: 0;
}

.seat {
    width: 44px;
    height: 34px;
    border: 1px solid #CBD5E1;
    border-radius: 6px;
    background: #FFFFFF;
    cursor: pointer;
    font-size: 12px;
    font-weight: 600;
    color: #334155;
    transition: all 0.12s ease;
}

.seat.s-可选 {
    border-color: #99E6D8;
    background: #ECFEFA;
    color: #0F766E;
}

.seat.s-可选:hover {
    border-color: #0B6E99;
    background: #E6F4FA;
}

.seat.s-锁定,
.seat.s-已售 {
    cursor: not-allowed;
    color: #94A3B8;
}

.seat.s-锁定 {
    background: #FEF3C7;
    border-color: #FDE68A;
    color: #B45309;
}

.seat.s-已售 {
    background: #F1F5F9;
    border-color: #E2E8F0;
}

.seat.s-不可用 {
    background: #fef0f0;
    border-color: #fbc4c4;
    color: #c45656;
}

.seat.s-不可用:disabled {
    cursor: not-allowed;
}

.seat.picked {
    background: #0B6E99;
    border-color: #0B6E99;
    color: #FFFFFF;
    font-weight: 700;
}

.seat:disabled {
    opacity: 1;
}
</style>
