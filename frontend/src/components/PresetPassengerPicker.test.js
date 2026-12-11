import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElSelect } from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import PresetPassengerPicker from './PresetPassengerPicker.vue'
import SellerSell from '../views/seller/SellerSell.vue'
import SeatSelect from '../views/passenger/SeatSelect.vue'
import {
    DEFAULT_PRESETS,
    STORAGE_KEY,
    addPreset,
    deletePreset,
    isValidIdCard,
    loadPresets,
    resetPresets,
    updatePreset,
    validatePreset,
} from '../utils/presetPassengers'

// 预置的身份证校验位已按 GB 11643 核算
const ID_OK = '440100199001011018'
const ID_OTHER = '440100198811225099'
const PHONE_OK = '13800138001'

const api = vi.hoisted(() => ({
    list: vi.fn(),
    seats: vi.fn(),
    create: vi.fn(),
}))
vi.mock('../api', () => ({
    scheduleApi: { list: api.list, seats: api.seats },
    sellerOrderApi: { create: api.create },
    orderApi: { create: api.create },
}))
vi.mock('vue-router', () => ({
    useRouter: () => ({ push: vi.fn() }),
    useRoute: () => ({ params: { id: '1' } }),
}))

const S1 = { id: 1, routeName: '广州—海口', shipName: '椰香公主号', departTime: '2099-01-01 08:00', price: '100.00' }

describe('常用乘客 store', () => {
    beforeEach(() => {
        window.localStorage.clear()
    })

    it('storage 为空时回落到默认的 8 条常用乘客', () => {
        const list = loadPresets()
        expect(list).toHaveLength(8)
        expect(list.map(p => p.name)).toEqual(DEFAULT_PRESETS.map(p => p.name))
    })

    it('默认 8 条的身份证号都能通过 GB 11643 校验，手机号格式合法', () => {
        for (const p of DEFAULT_PRESETS) {
            expect(isValidIdCard(p.idCard)).toBe(true)
            expect(p.phone).toMatch(/^1[3-9][0-9]{9}$/)
        }
    })

    it('新增一条会立刻落盘，刷新后仍在', () => {
        const before = loadPresets().length
        addPreset({ name: '测试乘客', idCard: ID_OTHER, phone: PHONE_OK })
        expect(loadPresets()).toHaveLength(before + 1)
        const raw = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        expect(raw.some(p => p.name === '测试乘客')).toBe(true)
    })

    it('编辑一条会立刻落盘', () => {
        const target = loadPresets()[0]
        updatePreset(target.id, { name: '改过的名字' })
        const saved = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        expect(saved.find(p => p.id === target.id).name).toBe('改过的名字')
    })

    it('删除一条会立刻落盘', () => {
        const target = loadPresets()[0]
        deletePreset(target.id)
        const saved = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        expect(saved.find(p => p.id === target.id)).toBeUndefined()
    })

    it('storage 内容损坏时退回默认，不抛错', () => {
        window.localStorage.setItem(STORAGE_KEY, '{ 坏掉的 JSON')
        expect(() => loadPresets()).not.toThrow()
        expect(loadPresets()).toHaveLength(8)
    })

    it('resetPresets 恢复成默认 8 条', () => {
        addPreset({ name: '临时', idCard: ID_OTHER, phone: PHONE_OK })
        resetPresets()
        expect(loadPresets()).toHaveLength(8)
        expect(loadPresets().some(p => p.name === '临时')).toBe(false)
    })
})

describe('常用乘客校验', () => {
    it('校验位算错的身份证被拒绝', () => {
        const broken = ID_OK.slice(0, 17) + (ID_OK[17] === '1' ? '2' : '1')
        expect(isValidIdCard(broken)).toBe(false)
        const checked = validatePreset({ name: '张三', idCard: broken, phone: PHONE_OK })
        expect(checked.error).toContain('身份证号')
        expect(checked.value).toBeUndefined()
    })

    it('姓名为空、手机号格式错、身份证重复都会被拒绝', () => {
        expect(validatePreset({ name: '  ', idCard: ID_OK, phone: PHONE_OK }).error).toContain('姓名')
        expect(validatePreset({ name: '张三', idCard: ID_OK, phone: '12345' }).error).toContain('手机号')
        expect(
            validatePreset({ name: '张三', idCard: ID_OK, phone: PHONE_OK }, [{ idCard: ID_OK }]).error
        ).toContain('身份证号')
    })

    it('小写 x 的校验位视为合法并被转成大写', () => {
        const lower = ID_OK.slice(0, 17) + ID_OK[17].toLowerCase()
        const checked = validatePreset({ name: '张三', idCard: lower, phone: PHONE_OK })
        expect(checked.value.idCard).toBe(ID_OK.slice(0, 17) + ID_OK[17].toUpperCase())
    })
})

describe('常用乘客选择器', () => {
    beforeEach(() => {
        window.localStorage.clear()
        vi.clearAllMocks()
    })

    it('打开时列出全部常用乘客', async () => {
        const wrapper = mount(PresetPassengerPicker, {
            props: { modelValue: true },
            global: { plugins: [ElementPlus] },
        })
        await flushPromises()
        const rows = wrapper.findAll('.el-table__body tbody tr')
        expect(rows).toHaveLength(8)
        expect(wrapper.text()).toContain(DEFAULT_PRESETS[0].name)
    })

    it('校验位错误的身份证保存时被拒绝，不会进列表', async () => {
        const error = vi.spyOn(ElMessage, 'error').mockImplementation(() => {})
        const wrapper = mount(PresetPassengerPicker, {
            props: { modelValue: true },
            global: { plugins: [ElementPlus] },
        })
        await flushPromises()
        // 打开新增表单
        const addBtn = wrapper.findAll('button').find(b => b.text() === '新增乘客')
        await addBtn.trigger('click')
        const broken = ID_OK.slice(0, 17) + (ID_OK[17] === '1' ? '2' : '1')
        wrapper.vm.form.name = '校验错的人'
        wrapper.vm.form.idCard = broken
        wrapper.vm.form.phone = PHONE_OK
        wrapper.vm.saveForm()
        await flushPromises()
        expect(error).toHaveBeenCalled()
        expect(loadPresets()).toHaveLength(8)
        error.mockRestore()
    })

    it('新增一条合法乘客后列表变长并落盘', async () => {
        const wrapper = mount(PresetPassengerPicker, {
            props: { modelValue: true },
            global: { plugins: [ElementPlus] },
        })
        await flushPromises()
        const addBtn = wrapper.findAll('button').find(b => b.text() === '新增乘客')
        await addBtn.trigger('click')
        wrapper.vm.form.name = '新增的人'
        wrapper.vm.form.idCard = ID_OTHER
        wrapper.vm.form.phone = PHONE_OK
        wrapper.vm.saveForm()
        await flushPromises()
        expect(loadPresets()).toHaveLength(9)
        expect(loadPresets().some(p => p.name === '新增的人')).toBe(true)
    })
})

describe('填入规则', () => {
    beforeEach(() => {
        window.localStorage.clear()
        vi.clearAllMocks()
        api.list.mockResolvedValue({ data: [S1] })
        api.seats.mockResolvedValue({
            data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }, { seatId: 12, seatNo: 'A2', state: '可选' }] },
        })
    })

    async function mountSeller() {
        const wrapper = mount(SellerSell, { global: { plugins: [ElementPlus] } })
        await flushPromises()
        const select = wrapper.findComponent(ElSelect)
        select.vm.$emit('update:modelValue', S1)
        select.vm.$emit('change', S1)
        await flushPromises()
        return wrapper
    }

    async function selectSeat(wrapper, seatNo) {
        const btn = wrapper.findAll('.seat-map button.seat').find(b => b.text() === seatNo)
        await btn.trigger('click')
        await flushPromises()
    }

    function pickerOf(wrapper) {
        return wrapper.findComponent(PresetPassengerPicker)
    }

    it('填入第一个全空行', async () => {
        const wrapper = await mountSeller()
        await selectSeat(wrapper, 'A1')
        await selectSeat(wrapper, 'A2')
        const done = vi.fn()
        pickerOf(wrapper).vm.$emit('fill', { name: '张三', idCard: ID_OK, phone: PHONE_OK }, done)
        await flushPromises()
        const rows = wrapper.findAll('.el-table__body tbody tr')
        const nameOf = row => row.findAll('input')[0].element.value
        expect(nameOf(rows[0])).toBe('张三')
        expect(nameOf(rows[1])).toBe('')
        expect(done).toHaveBeenCalledWith(true)
    })

    it('没有全空行时提示并什么都不填', async () => {
        const warn = vi.spyOn(ElMessage, 'warning').mockImplementation(() => {})
        const wrapper = await mountSeller()
        await selectSeat(wrapper, 'A1')
        // 把这一行填满
        const input = wrapper.find('.el-table__body tbody tr input')
        await input.setValue('李四')
        const done = vi.fn()
        pickerOf(wrapper).vm.$emit('fill', { name: '张三', idCard: ID_OK, phone: PHONE_OK }, done)
        await flushPromises()
        expect(warn).toHaveBeenCalledWith('请先点击上方座位添加乘客行')
        expect(done).toHaveBeenCalledWith(false)
        const inputs = wrapper.find('.el-table__body tbody tr').findAll('input')
        expect(inputs[0].element.value).toBe('李四')
        expect(inputs[1].element.value).toBe('')
        warn.mockRestore()
    })

    it('身份证已被别的行占用时提示并什么都不填', async () => {
        const warn = vi.spyOn(ElMessage, 'warning').mockImplementation(() => {})
        const wrapper = await mountSeller()
        await selectSeat(wrapper, 'A1')
        await selectSeat(wrapper, 'A2')
        // 第一行先填上同一个身份证
        const firstIdInput = wrapper.findAll('.el-table__body tbody tr')[0].findAll('input')[1]
        await firstIdInput.setValue(ID_OK)
        const done = vi.fn()
        pickerOf(wrapper).vm.$emit('fill', { name: '张三', idCard: ID_OK, phone: PHONE_OK }, done)
        await flushPromises()
        expect(warn).toHaveBeenCalledWith('张三 已填入其他座位')
        expect(done).toHaveBeenCalledWith(false)
        warn.mockRestore()
    })

    it('选座页的填入规则一致', async () => {
        const warn = vi.spyOn(ElMessage, 'warning').mockImplementation(() => {})
        const wrapper = mount(SeatSelect, { global: { plugins: [ElementPlus] } })
        await flushPromises()
        const done = vi.fn()
        wrapper.findComponent(PresetPassengerPicker).vm.$emit(
            'fill',
            { name: '张三', idCard: ID_OK, phone: PHONE_OK },
            done
        )
        await flushPromises()
        expect(warn).toHaveBeenCalledWith('请先点击上方座位添加乘客行')
        expect(done).toHaveBeenCalledWith(false)
        warn.mockRestore()
    })
})
