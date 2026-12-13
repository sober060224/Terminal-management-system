import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElOption, ElSelect } from 'element-plus'
import { beforeEach, describe, expect, it } from 'vitest'
import PresetPassengerSelect from './PresetPassengerSelect.vue'
import { DEFAULT_PRESETS, STORAGE_KEY } from '../utils/presetPassengers'

// 真实操作里 el-select 先 update:modelValue 再 change；测试里两个都要发，否则 v-model 不会更新
function pick(select, id) {
    select.vm.$emit('update:modelValue', id)
    select.vm.$emit('change', id)
}

describe('PresetPassengerSelect 只读选择器', () => {
    beforeEach(() => {
        window.localStorage.clear()
    })

    it('列出全部常用乘客，选择后抛出 fill 事件并附上结果回调', async () => {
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
        const [preset, done] = wrapper.emitted('fill')[0]
        expect(preset.id).toBe(first.id)
        expect(typeof done).toBe('function')
    })

    it('父组件回填成功时选中项保留，被拒绝时回到占位符', async () => {
        const wrapper = mount(PresetPassengerSelect, {
            global: { plugins: [ElementPlus] }
        })
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const first = DEFAULT_PRESETS[0]

        pick(select, first.id)
        // 父组件说填成功了：控件里仍然显示选中的名字
        wrapper.emitted('fill')[0][1](true)
        await flushPromises()
        expect(select.props('modelValue')).toBe(first.id)

        // 再选一个，父组件说被拒绝：控件回到占位符
        pick(select, DEFAULT_PRESETS[1].id)
        await flushPromises()
        wrapper.emitted('fill')[1][1](false)
        await flushPromises()
        expect(select.props('modelValue')).toBe('')
    })

    it('删掉刚填的乘客行之后，再点同一个人仍然会触发 fill', async () => {
        const wrapper = mount(PresetPassengerSelect, {
            global: { plugins: [ElementPlus] }
        })
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const first = DEFAULT_PRESETS[0]

        // 第一次选：填进乘客行，父组件确认成功，控件保留选中项
        pick(select, first.id)
        await flushPromises()
        wrapper.emitted('fill')[0][1](true)
        await flushPromises()
        expect(select.props('modelValue')).toBe(first.id)

        // 用户把刚填的那一行删了，再展开下拉框点同一个人：
        // 展开时清空选中项，change 才会再次触发，否则这个人就填不回去
        select.vm.$emit('visible-change', true)
        await flushPromises()
        expect(select.props('modelValue')).toBe('')
        select.vm.$emit('visible-change', false)
        await flushPromises()

        pick(select, first.id)
        await flushPromises()
        expect(wrapper.emitted('fill').length).toBe(2)
        expect(wrapper.emitted('fill')[1][0].id).toBe(first.id)
    })

    it('每次展开下拉框都重读 storage，管理页在别处改过也不会停在旧数据', async () => {
        const wrapper = mount(PresetPassengerSelect, {
            global: { plugins: [ElementPlus] }
        })
        await flushPromises()
        expect(wrapper.findAllComponents(ElOption).length).toBe(DEFAULT_PRESETS.length)

        // 另一个标签页改了列表
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ v: 2, list: [{ id: 'new', name: '新乘客', idCard: DEFAULT_PRESETS[0].idCard, phone: DEFAULT_PRESETS[0].phone }] }))

        const select = wrapper.findComponent(ElSelect)
        select.vm.$emit('visible-change', true)
        await flushPromises()
        const options = wrapper.findAllComponents(ElOption)
        expect(options.length).toBe(1)
        expect(options[0].props('label')).toBe('新乘客')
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
            JSON.stringify({ v: 2, list: [{ id: 'x1', name: '自存乘客', idCard: DEFAULT_PRESETS[0].idCard, phone: DEFAULT_PRESETS[0].phone }] })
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
