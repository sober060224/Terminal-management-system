<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { init, use } from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([LineChart, BarChart, PieChart, TooltipComponent, LegendComponent, GridComponent, CanvasRenderer])

const props = defineProps({
    option: {
        type: Object,
        default: () => ({})
    },
    height: {
        type: String,
        default: '300px'
    },
    empty: {
        type: Boolean,
        default: false
    },
    emptyText: {
        type: String,
        default: '暂无统计数据'
    }
})

const chartRef = ref(null)
let chart = null
let resizeObserver = null
let unmounted = false

function ensureChart() {
    if (!chart && chartRef.value) {
        chart = init(chartRef.value)
    }
    return chart
}

function applyOption() {
    const instance = ensureChart()
    if (!instance) return
    instance.setOption(props.option, { notMerge: true })
    instance.resize()
}

function handleWindowResize() {
    chart?.resize()
}

watch(
    () => [props.option, props.empty],
    async ([, empty]) => {
        if (empty) return
        await nextTick()
        if (unmounted || props.empty) return
        applyOption()
    }
)

onMounted(() => {
    if (!props.empty) applyOption()
    window.addEventListener('resize', handleWindowResize)
    window.addEventListener('beforeprint', handleWindowResize)
    window.addEventListener('afterprint', handleWindowResize)
    if (typeof ResizeObserver !== 'undefined' && chartRef.value) {
        resizeObserver = new ResizeObserver(() => chart?.resize())
        resizeObserver.observe(chartRef.value)
    }
})

onBeforeUnmount(() => {
    unmounted = true
    resizeObserver?.disconnect()
    resizeObserver = null
    window.removeEventListener('resize', handleWindowResize)
    window.removeEventListener('beforeprint', handleWindowResize)
    window.removeEventListener('afterprint', handleWindowResize)
    chart?.dispose()
    chart = null
})
</script>

<template>
    <div class="report-chart">
        <el-empty v-if="empty" :description="emptyText" />
        <div
            v-show="!empty"
            ref="chartRef"
            class="report-chart-canvas"
            :style="{ height }"
        />
    </div>
</template>

<style scoped>
.report-chart {
    width: 100%;
    min-width: 0;
}

.report-chart-canvas {
    width: 100%;
}
</style>
