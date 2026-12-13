<script setup>
import { onMounted, ref } from 'vue'
import { loadPresets } from '../utils/presetPassengers'

// 购票流程里的只读选择器：只能挑人，不能增删改；
// 增删改在「常用乘客」页面（frontend/src/views/passenger/PresetPassengers.vue）里做。
const emit = defineEmits(['fill'])

const presets = ref([])
const selected = ref('')

// 每次展开下拉框都重读一次：管理页在另一个标签页改过列表后，这里不会还停在旧数据上
function reload() {
    presets.value = loadPresets().map(p => ({ ...p }))
    // 选中的那条已被删掉：回到占位符，别留一个指向不存在条目的值
    if (selected.value && !presets.value.some(p => p.id === selected.value)) selected.value = ''
}

onMounted(reload)

function onVisibleChange(open) {
    if (!open) return
    // 先清掉已选项再展开：el-select 只在值变化时发 change，
    // 否则删掉刚填好的那一行、再点同一个人，change 不会再触发（人就填不回去）
    selected.value = ''
    reload()
}

function onChange(id) {
    const preset = presets.value.find(p => p.id === id)
    if (!preset) {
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
        style="width: 200px"
        @change="onChange"
        @visible-change="onVisibleChange"
    >
        <el-option
            v-for="p in presets"
            :key="p.id"
            :label="p.name"
            :value="p.id"
        />
    </el-select>
</template>
