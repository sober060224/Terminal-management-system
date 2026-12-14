<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useUserStore } from '../store/user'
import {
    filterPresets,
    groupPresets,
    loadPresets,
    maskIdCard,
    normalizeIdCard,
    presetOptionsFor
} from '../utils/presetPassengers'

// 购票流程里的只读选择器：只能挑人，不能增删改；
// 增删改在「常用乘客」页面（frontend/src/views/passenger/PresetPassengers.vue）里做。
const props = defineProps({
    disabledIdCards: { type: Array, default: () => [] }
})
const emit = defineEmits(['fill'])

const userStore = useUserStore()
const presets = ref([])
const selected = ref('')
const filterKeyword = ref('')
const presetOptions = computed(() => presetOptionsFor(userStore.profile))
const disabledSet = computed(
    () => new Set(props.disabledIdCards.map(normalizeIdCard).filter(Boolean))
)
const groupedOptions = computed(() =>
    groupPresets(filterPresets(filterKeyword.value, presets.value))
)

// 每次展开下拉框都重读一次：管理页在另一个标签页改过列表后，这里不会还停在旧数据上
function reload() {
    presets.value = loadPresets(presetOptions.value).map(p => ({ ...p }))
    // 选中的那条已被删掉：回到占位符，别留一个指向不存在条目的值
    if (selected.value && !presets.value.some(p => p.id === selected.value)) selected.value = ''
}

onMounted(reload)
watch(
    [() => userStore.profile?.username, () => userStore.profile?.role],
    () => {
        selected.value = ''
        filterKeyword.value = ''
        reload()
    }
)

function onVisibleChange(open) {
    filterKeyword.value = ''
    if (!open) return
    // 先清掉已选项再展开：el-select 只在值变化时发 change，
    // 否则删掉刚填好的那一行、再点同一个人，change 不会再触发（人就填不回去）
    selected.value = ''
    reload()
}

function onFilter(query) {
    filterKeyword.value = query || ''
}

function isDisabled(preset) {
    return disabledSet.value.has(normalizeIdCard(preset.idCard))
}

function onChange(id) {
    const preset = presets.value.find(p => p.id === id)
    if (!preset || isDisabled(preset)) {
        selected.value = ''
        return
    }
    // 父组件填成功就保留选中项；被拒绝（没有空行 / 身份证已在其他行）时父组件回调 done(false)，回到占位符
    emit('fill', preset, ok => {
        if (!ok) selected.value = ''
    })
}
</script>

<template>
    <el-select
        v-model="selected"
        placeholder="选择常用乘客"
        size="small"
        filterable
        style="width: 260px"
        :filter-method="onFilter"
        @change="onChange"
        @visible-change="onVisibleChange"
    >
        <el-option-group
            v-for="group in groupedOptions"
            :key="group.label"
            :label="group.label"
        >
            <el-option
                v-for="p in group.options"
                :key="p.id"
                :label="p.name"
                :value="p.id"
                :disabled="isDisabled(p)"
            >
                <span class="preset-option">
                    <span>{{ p.name }}</span>
                    <span class="preset-idcard">
                        {{ maskIdCard(p.idCard) }}{{ isDisabled(p) ? ' 已选' : '' }}
                    </span>
                </span>
            </el-option>
        </el-option-group>
    </el-select>
</template>

<style scoped>
.preset-option {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
}

.preset-idcard {
    color: #909399;
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
    font-size: 12px;
}
</style>
