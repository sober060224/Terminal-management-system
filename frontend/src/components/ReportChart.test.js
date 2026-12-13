import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, ref } from 'vue'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const echarts = vi.hoisted(() => {
    const chart = {
        setOption: vi.fn(),
        resize: vi.fn(),
        dispose: vi.fn()
    }
    return {
        chart,
        init: vi.fn(() => chart),
        use: vi.fn()
    }
})

vi.mock('echarts/core', () => ({
    init: echarts.init,
    use: echarts.use
}))
vi.mock('echarts/charts', () => ({
    LineChart: {},
    BarChart: {},
    PieChart: {}
}))
vi.mock('echarts/components', () => ({
    TooltipComponent: {},
    LegendComponent: {},
    GridComponent: {}
}))
vi.mock('echarts/renderers', () => ({
    CanvasRenderer: {}
}))

import ReportChart from './ReportChart.vue'

let wrappers = []

function mountChart(props = {}) {
    const wrapper = mount(ReportChart, {
        attachTo: document.body,
        props: {
            option: { series: [{ data: [1] }] },
            ...props
        },
        global: { plugins: [ElementPlus] }
    })
    wrappers.push(wrapper)
    return wrapper
}

beforeEach(() => {
    vi.clearAllMocks()
})

afterEach(() => {
    for (const wrapper of wrappers) wrapper.unmount()
    wrappers = []
    document.body.innerHTML = ''
})

describe('ReportChart 图表组件', () => {
    it('挂载时初始化 ECharts 并使用 notMerge 写入配置', async () => {
        mountChart()
        await flushPromises()

        expect(echarts.init).toHaveBeenCalledTimes(1)
        expect(echarts.chart.setOption).toHaveBeenCalledWith(
            { series: [{ data: [1] }] },
            { notMerge: true }
        )
    })

    it('窗口尺寸变化时触发 resize', async () => {
        mountChart()
        await flushPromises()
        echarts.chart.resize.mockClear()

        window.dispatchEvent(new Event('resize'))
        expect(echarts.chart.resize).toHaveBeenCalledTimes(1)
    })

    it('空态显示占位，切回非空后重新渲染并 resize', async () => {
        const wrapper = mountChart({ empty: true })
        await flushPromises()

        expect(echarts.init).not.toHaveBeenCalled()
        expect(wrapper.text()).toContain('暂无统计数据')

        echarts.chart.resize.mockClear()
        await wrapper.setProps({ empty: false })
        await flushPromises()

        expect(echarts.init).toHaveBeenCalledTimes(1)
        expect(echarts.chart.setOption).toHaveBeenCalledWith(
            { series: [{ data: [1] }] },
            { notMerge: true }
        )
        expect(echarts.chart.resize).toHaveBeenCalled()
    })

    it('配置变化时使用 notMerge 重新写入', async () => {
        const wrapper = mountChart()
        await flushPromises()
        echarts.chart.setOption.mockClear()

        const nextOption = { series: [{ data: [2, 3] }] }
        await wrapper.setProps({ option: nextOption })
        await flushPromises()

        expect(echarts.chart.setOption).toHaveBeenCalledWith(nextOption, { notMerge: true })
    })

    it('卸载时断开监听、销毁实例且不再响应 resize', async () => {
        const wrapper = mountChart()
        await flushPromises()

        wrapper.unmount()
        wrappers = wrappers.filter(item => item !== wrapper)
        expect(echarts.chart.dispose).toHaveBeenCalledTimes(1)

        echarts.chart.resize.mockClear()
        window.dispatchEvent(new Event('resize'))
        expect(echarts.chart.resize).not.toHaveBeenCalled()
    })

    it('empty 在 nextTick 完成前重新切回 true 时不初始化图表', async () => {
        const empty = ref(true)
        let flipped = false
        const Host = defineComponent({
            setup() {
                return () => h(ReportChart, {
                    option: { series: [{ data: [1] }] },
                    empty: empty.value,
                    onVnodeUpdated() {
                        if (!flipped && !empty.value) {
                            flipped = true
                            empty.value = true
                        }
                    }
                })
            }
        })
        const wrapper = mount(Host, {
            attachTo: document.body,
            global: { plugins: [ElementPlus] }
        })
        wrappers.push(wrapper)
        await flushPromises()
        echarts.init.mockClear()

        empty.value = false
        await flushPromises()

        expect(flipped).toBe(true)
        expect(echarts.init).not.toHaveBeenCalled()
        expect(echarts.chart.setOption).not.toHaveBeenCalled()
    })

    it('切回非空后若在渲染完成前卸载，不初始化图表', async () => {
        const wrapper = mountChart({ empty: true })
        await flushPromises()
        echarts.init.mockClear()

        wrapper.setProps({ empty: false })
        wrapper.unmount()
        wrappers = wrappers.filter(item => item !== wrapper)
        await flushPromises()

        expect(echarts.init).not.toHaveBeenCalled()
        expect(echarts.chart.setOption).not.toHaveBeenCalled()
    })

    it('打印前后事件触发 resize 并在卸载后解绑', async () => {
        const wrapper = mountChart()
        await flushPromises()
        echarts.chart.resize.mockClear()

        window.dispatchEvent(new Event('beforeprint'))
        window.dispatchEvent(new Event('afterprint'))
        expect(echarts.chart.resize).toHaveBeenCalledTimes(2)

        wrapper.unmount()
        wrappers = wrappers.filter(item => item !== wrapper)
        echarts.chart.resize.mockClear()
        window.dispatchEvent(new Event('beforeprint'))
        window.dispatchEvent(new Event('afterprint'))
        expect(echarts.chart.resize).not.toHaveBeenCalled()
    })
})
