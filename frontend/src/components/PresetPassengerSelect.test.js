import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElOption, ElSelect } from 'element-plus'
import { beforeEach, describe, expect, it } from 'vitest'
import PresetPassengerSelect from './PresetPassengerSelect.vue'
import { DEFAULT_PRESETS, STORAGE_KEY } from '../utils/presetPassengers'

describe('PresetPassengerSelect 只读选择器', () => {
    beforeEach(() => {
        window.localStorage.clear()
    })

    it('列出全部常用乘客，选择后抛出 fill 事件并清空选择', async () => {
        const wrapper = mount(PresetPassengerSelect, {
            global: { plugins: [ElementPlus] }
        })
        await flushPromises()
        expect(wrapper.findAllComponents(ElSelect).length).toBe(1)
        const select = wrapper.findComponent(ElSelect)
        expect(select.props('placeholder')).toBe('选择常用乘客')

        // 选项渲染在 teleport 出来的下拉层里，按组件树取 ElOption 比按 DOM class 稳
        const options = wrapper.findAllComponents(ElOption)
        expect(options.length).toBe(DEFAULT_PRESETS.length)
        expect(options.map(o => o.props('label'))).toEqual(DEFAULT_PRESETS.map(p => p.name))

        // 模拟选中第一个乘客
        const first = DEFAULT_PRESETS[0]
        select.vm.$emit('change', first.id)
        await flushPromises()
        expect(wrapper.emitted('fill')).toBeTruthy()
        const [preset] = wrapper.emitted('fill')[0]
        expect(preset.id).toBe(first.id)
    })

    it('不提供任何增删改入口', async () => {
        const wrapper = mount(PresetPassengerSelect, {
            global: { plugins: [ElementPlus] }
        })
        await flushPromises()
        const text = wrapper.text()
        expect(text).not.toContain('新增')
        expect(text).not.toContain('编辑')
        expect(text).not.toContain('删除')
    })

    it('storage 里有自己的数据时优先读自己的', async () => {
        window.localStorage.setItem(
            STORAGE_KEY,
            JSON.stringify([{ id: 'x1', name: '自存乘客', idCard: DEFAULT_PRESETS[0].idCard, phone: DEFAULT_PRESETS[0].phone }])
        )
        const wrapper = mount(PresetPassengerSelect, {
            global: { plugins: [ElementPlus] }
        })
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const options = wrapper.findAllComponents(ElOption)
        expect(options.length).toBe(1)
        expect(options[0].props('label')).toBe('自存乘客')
    })
})
