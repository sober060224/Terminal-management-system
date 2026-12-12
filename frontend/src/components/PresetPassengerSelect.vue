<script setup>
import { onMounted, ref } from 'vue'
import { loadPresets } from '../utils/presetPassengers'

// 购票流程里的只读选择器：只能挑人，不能增删改；
// 增删改在「常用乘客」页面（frontend/src/views/passenger/PresetPassengers.vue）里做。
const emit = defineEmits(['fill'])

const presets = ref([])
const selected = ref('')

onMounted(() => {
    presets.value = loadPresets().map(p => ({ ...p }))
})

function onChange(id) {
    const preset = presets.value.find(p => p.id === id)
    selected.value = ''
    if (preset) emit('fill', preset)
}
</script>

<template>
    <el-select
        v-model="selected"
        placeholder="选择常用乘客"
        size="small"
        style="width: 200px"
        @change="onChange"
    >
        <el-option
            v-for="p in presets"
            :key="p.id"
            :label="p.name"
            :value="p.id"
        />
    </el-select>
</template>
