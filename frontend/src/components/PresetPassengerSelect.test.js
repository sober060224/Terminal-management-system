import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElOption, ElOptionGroup, ElSelect } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import PresetPassengerSelect from './PresetPassengerSelect.vue'
import { useUserStore } from '../store/user'
import { DEFAULT_PRESETS, storageKeyFor } from '../utils/presetPassengers'

function pick(select, id) {
    select.vm.$emit('update:modelValue', id)
    select.vm.$emit('change', id)
}

function seedV3(list, options = {}) {
    window.localStorage.setItem(
        storageKeyFor(options.owner),
        JSON.stringify({ v: 3, selfDismissed: false, list })
    )
}

function mountSelect(props = {}, profile = null) {
    const pinia = createPinia()
    setActivePinia(pinia)
    const store = useUserStore()
    store.profile = profile
    const wrapper = mount(PresetPassengerSelect, {
        props,
        global: { plugins: [pinia, ElementPlus] }
    })
    return { wrapper, store }
}

describe('PresetPassengerSelect 只读选择器', () => {
    beforeEach(() => {
        window.localStorage.clear()
        setActivePinia(createPinia())
    })

    it('列出全部常用乘客，选择后抛出 fill 事件并附上结果回调', async () => {
        const { wrapper } = mountSelect()
        await flushPromises()
        expect(wrapper.findAllComponents(ElSelect).length).toBe(1)
        const select = wrapper.findComponent(ElSelect)
        expect(select.props('placeholder')).toBe('选择常用乘客')
        expect(select.props('filterable')).toBe(true)
        expect(select.props('filterMethod')).toBeTypeOf('function')

        const options = wrapper.findAllComponents(ElOption)
        expect(options.length).toBe(DEFAULT_PRESETS.length)
        expect(options.map(o => o.props('label'))).toEqual(DEFAULT_PRESETS.map(p => p.name))

        const first = DEFAULT_PRESETS[0]
        select.vm.$emit('change', first.id)
        await flushPromises()
        expect(wrapper.emitted('fill')).toBeTruthy()
        const [preset, done] = wrapper.emitted('fill')[0]
        expect(preset.id).toBe(first.id)
        expect(typeof done).toBe('function')
    })

    it('父组件回填成功时选中项保留，被拒绝时回到占位符', async () => {
        const { wrapper } = mountSelect()
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const first = DEFAULT_PRESETS[0]

        pick(select, first.id)
        wrapper.emitted('fill')[0][1](true)
        await flushPromises()
        expect(select.props('modelValue')).toBe(first.id)

        pick(select, DEFAULT_PRESETS[1].id)
        await flushPromises()
        wrapper.emitted('fill')[1][1](false)
        await flushPromises()
        expect(select.props('modelValue')).toBe('')
    })

    it('删掉刚填的乘客行之后，再点同一个人仍然会触发 fill', async () => {
        const { wrapper } = mountSelect()
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const first = DEFAULT_PRESETS[0]

        pick(select, first.id)
        await flushPromises()
        wrapper.emitted('fill')[0][1](true)
        await flushPromises()
        expect(select.props('modelValue')).toBe(first.id)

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
        const { wrapper } = mountSelect()
        await flushPromises()
        expect(wrapper.findAllComponents(ElOption).length).toBe(DEFAULT_PRESETS.length)

        seedV3([{
            id: 'new',
            name: '新乘客',
            idCard: DEFAULT_PRESETS[0].idCard,
            phone: DEFAULT_PRESETS[0].phone,
            category: '家人'
        }])

        const select = wrapper.findComponent(ElSelect)
        select.vm.$emit('visible-change', true)
        await flushPromises()
        const options = wrapper.findAllComponents(ElOption)
        expect(options.length).toBe(1)
        expect(options[0].props('label')).toBe('新乘客')
    })

    it('不提供任何增删改入口', async () => {
        const { wrapper } = mountSelect()
        await flushPromises()
        const text = wrapper.text()
        expect(text).not.toContain('新增')
        expect(text).not.toContain('编辑')
        expect(text).not.toContain('删除')
    })

    it('storage 里有自己的数据时优先读自己的', async () => {
        seedV3([{
            id: 'x1',
            name: '自存乘客',
            idCard: DEFAULT_PRESETS[0].idCard,
            phone: DEFAULT_PRESETS[0].phone,
            category: '其他'
        }])
        const { wrapper } = mountSelect()
        await flushPromises()
        const options = wrapper.findAllComponents(ElOption)
        expect(options.length).toBe(1)
        expect(options[0].props('label')).toBe('自存乘客')
    })

    it('按固定分类顺序渲染分组并隐藏空分组', async () => {
        const profile = { username: 'group-user', role: 'PASSENGER' }
        seedV3([
            { id: 'other', name: '其他甲', idCard: DEFAULT_PRESETS[2].idCard, phone: '13700137003', category: '其他' },
            { id: 'self', name: '本人甲', idCard: '44010019900101100X', phone: '13800138000', category: '自己' },
            { id: 'family', name: '家人甲', idCard: DEFAULT_PRESETS[0].idCard, phone: '13800138001', category: '家人' }
        ], { owner: profile.username })
        const { wrapper } = mountSelect({}, profile)
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        select.vm.$emit('visible-change', true)
        await flushPromises()

        const groups = wrapper.findAllComponents(ElOptionGroup)
        expect(groups.map(g => g.props('label'))).toEqual(['自己', '家人', '其他'])
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label')))
            .toEqual(['本人甲', '家人甲', '其他甲'])
    })

    it('自定义筛选支持姓名、关系分类与身份证后四位', async () => {
        const profile = { username: 'filter-user', role: 'PASSENGER' }
        seedV3([
            { id: 'self', name: '刘本人', idCard: '44010019900101100X', phone: '13800138000', category: '自己' },
            { id: 'family', name: '王家人', idCard: DEFAULT_PRESETS[0].idCard, phone: '13800138001', category: '家人' },
            { id: 'friend', name: '李朋友', idCard: DEFAULT_PRESETS[1].idCard, phone: '13900139002', category: '朋友' }
        ], { owner: profile.username })
        const { wrapper } = mountSelect({}, profile)
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const filter = select.props('filterMethod')

        filter('家人')
        await nextTick()
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label'))).toEqual(['王家人'])

        filter('1018')
        await nextTick()
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label'))).toEqual(['王家人'])

        filter('李朋友')
        await nextTick()
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label'))).toEqual(['李朋友'])

        select.vm.$emit('visible-change', false)
        await nextTick()
        filter('家人')
        select.vm.$emit('visible-change', true)
        await flushPromises()
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label')))
            .toEqual(['刘本人', '王家人', '李朋友'])
    })

    it('已选身份证（含小写 x）对应选项禁用且触发 change 不抛 fill', async () => {
        const profile = { username: 'disabled-user', role: 'PASSENGER' }
        seedV3([
            { id: 'mine', name: '本人甲', idCard: '44010019900101100X', phone: '13800138000', category: '自己' },
            { id: 'family', name: '家人甲', idCard: DEFAULT_PRESETS[0].idCard, phone: '13800138001', category: '家人' }
        ], { owner: profile.username })
        const { wrapper } = mountSelect(
            { disabledIdCards: [' 44010019900101100x '] },
            profile
        )
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        const options = wrapper.findAllComponents(ElOption)
        const disabled = options.find(o => o.props('label') === '本人甲')
        const enabled = options.find(o => o.props('label') === '家人甲')
        expect(disabled.props('disabled')).toBe(true)
        expect(enabled.props('disabled')).toBe(false)

        pick(select, 'mine')
        await flushPromises()
        expect(wrapper.emitted('fill')).toBeUndefined()
        expect(select.props('modelValue')).toBe('')

        pick(select, 'family')
        await flushPromises()
        expect(wrapper.emitted('fill')).toHaveLength(1)
        expect(wrapper.emitted('fill')[0][0].id).toBe('family')
    })

    it('选项显示脱敏证件号且不暴露完整 18 位', async () => {
        const profile = { username: 'mask-user', role: 'PASSENGER' }
        seedV3([
            { id: 'mine', name: '本人甲', idCard: '44010019900101100X', phone: '13800138000', category: '自己' }
        ], { owner: profile.username })
        const { wrapper } = mountSelect({}, profile)
        await flushPromises()
        const option = wrapper.findAllComponents(ElOption)[0]
        const text = option.text()
        expect(text).toContain('4401**********100X')
        expect(text).not.toContain('44010019900101100X')
    })

    it('切换登录账号时读取各自隔离的列表', async () => {
        seedV3([
            { id: 'a', name: 'Alice 乘客', idCard: DEFAULT_PRESETS[0].idCard, phone: '13800138001', category: '家人' }
        ], { owner: 'alice' })
        seedV3([
            { id: 'b', name: 'Bob 乘客', idCard: DEFAULT_PRESETS[1].idCard, phone: '13900139002', category: '朋友' }
        ], { owner: 'bob' })
        const { wrapper, store } = mountSelect({}, { username: 'alice', role: 'PASSENGER' })
        await flushPromises()
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label')))
            .toEqual(['Alice 乘客'])

        store.profile = { username: 'bob', role: 'PASSENGER' }
        await flushPromises()
        expect(wrapper.findAllComponents(ElOption).map(o => o.props('label')))
            .toEqual(['Bob 乘客'])
    })
})
