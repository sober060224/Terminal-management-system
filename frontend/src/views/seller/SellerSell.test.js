import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElCheckbox, ElDialog, ElMessage, ElMessageBox, ElSelect } from 'element-plus'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'
import { useUserStore } from '../../store/user'

// 代售页只在切班次时拉座位；用可控 Promise 卡住请求，复现「座位还没回来」的窗口
const push = vi.hoisted(() => vi.fn())
vi.mock('vue-router', () => ({ useRouter: () => ({ push }) }))

const api = vi.hoisted(() => ({
    list: vi.fn(),
    seats: vi.fn(),
    create: vi.fn()
}))
vi.mock('../../api', () => ({
    scheduleApi: { list: api.list, seats: api.seats },
    sellerOrderApi: { create: api.create },
    authApi: {}
}))

const presetApi = vi.hoisted(() => ({
    addPreset: vi.fn()
}))
vi.mock('../../utils/presetPassengers', async importOriginal => {
    const actual = await importOriginal()
    return { ...actual, addPreset: presetApi.addPreset }
})

import SellerSell from './SellerSell.vue'

const S1 = {
    id: 1,
    routeName: '广州—海口',
    startPort: '广州港',
    endPort: '海口港',
    shipName: '椰香公主号',
    departTime: '2099-01-01T08:00:00',
    arriveTime: '2099-01-01T12:30:00',
    price: '100.00',
    remainingSeats: 30
}
const S2 = {
    id: 2,
    routeName: '广州—海口',
    startPort: '广州港',
    endPort: '海口港',
    shipName: '椰香公主号',
    departTime: '2099-01-02T08:00:00',
    price: '120.00',
    remainingSeats: 28
}

function mountPage(profile = null) {
    const pinia = createPinia()
    if (profile) {
        useUserStore(pinia).profile = profile
    }
    return mount(SellerSell, {
        global: {
            plugins: [ElementPlus, pinia]
        }
    })
}

// el-select 选值时先同步 v-model 再抛 change，和真实交互一致
async function pick(wrapper, schedule) {
    const select = wrapper.findComponent(ElSelect)
    select.vm.$emit('update:modelValue', schedule)
    select.vm.$emit('change', schedule)
    await flushPromises()
}

beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    presetApi.addPreset.mockReturnValue({ ok: true, persisted: true })
    api.list.mockResolvedValue({ data: [S1, S2] })
    api.create.mockResolvedValue({})
})

afterEach(() => {
    vi.restoreAllMocks()
})

describe('SellerSell 代售页的座位加载态', () => {
    it('切班次后先清空旧座位：加载中不显示上一班次座位，也不闪「暂无座位」', async () => {
        let resolveSeats
        api.seats.mockReturnValue(new Promise((resolve) => { resolveSeats = resolve }))

        const wrapper = mountPage()
        await flushPromises()
        await pick(wrapper, S1)

        expect(api.seats).toHaveBeenCalledWith(1)
        expect(wrapper.text()).toContain('座位加载中')
        expect(wrapper.text()).not.toContain('该班次暂无座位')
        expect(wrapper.find('.seat-map').exists()).toBe(false)

        resolveSeats({ data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }] } })
        await flushPromises()
        expect(wrapper.text()).toContain('A1')
        expect(wrapper.findAll('.seat-map button.seat')).toHaveLength(1)
    })

    it('连切两个班次时，慢的旧响应不覆盖后选的班次', async () => {
        let resolveFirst
        api.seats.mockReturnValueOnce(new Promise((resolve) => { resolveFirst = resolve }))
        api.seats.mockResolvedValueOnce({ data: { seats: [{ seatId: 22, seatNo: 'B1', state: '可选' }] } })

        const wrapper = mountPage()
        await flushPromises()
        await pick(wrapper, S1)
        await pick(wrapper, S2)

        expect(wrapper.text()).toContain('B1')

        resolveFirst({ data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }] } })
        await flushPromises()

        expect(wrapper.text()).toContain('B1')
        expect(wrapper.text()).not.toContain('A1')
    })

    it('座位请求失败时提示错误，且不留下可点的旧座位', async () => {
        const error = vi.spyOn(ElMessage, 'error').mockImplementation(() => {})
        api.seats.mockRejectedValue(new Error('班次已关闭'))

        const wrapper = mountPage()
        await flushPromises()
        await pick(wrapper, S1)

        expect(error).toHaveBeenCalledWith('班次已关闭')
        expect(wrapper.find('.seat-map').exists()).toBe(false)
        expect(wrapper.text()).not.toContain('座位加载中')
        error.mockRestore()
    })

    it('选座并填入常用乘客后禁用该证件号，删行后清空', async () => {
        api.seats.mockResolvedValue({
            data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }] }
        })
        const wrapper = mountPage()
        await flushPromises()
        await pick(wrapper, S1)

        const seatButton = wrapper.findAll('.seat-map button.seat')
            .find(button => button.text().includes('A1'))
        expect(seatButton).toBeTruthy()
        await seatButton.trigger('click')

        wrapper.findComponent(PresetPassengerSelect).vm.$emit('fill', {
            name: '乘客甲',
            idCard: '44010019900101100X',
            phone: '13800138000'
        }, () => {})
        await flushPromises()

        expect(wrapper.findComponent(PresetPassengerSelect).props('disabledIdCards'))
            .toContain('44010019900101100X')
        const removeButton = wrapper.findAll('button')
            .find(button => button.text().trim() === '删除')
        expect(removeButton).toBeTruthy()
        await removeButton.trigger('click')
        await flushPromises()
        expect(wrapper.findComponent(PresetPassengerSelect).props('disabledIdCards')).toEqual([])
    })
})

describe('SellerSell 代售页 S3-5 交互', () => {
    const PROFILE = {
        username: 'seller_order',
        role: 'SELLER',
        name: '售票员甲',
        idCard: '44010019900101100X',
        phone: '13800138000'
    }

    async function addFirstRow(wrapper) {
        const seatButton = wrapper.findAll('.seat-map button.seat')
            .find(button => button.text().includes('A1'))
        await seatButton.trigger('click')
        await nextTick()
    }

    async function fillManualPassenger(wrapper) {
        await wrapper.find('input[placeholder="乘船人姓名"]').setValue('乘客丙')
        await wrapper.find('input[placeholder="18 位身份证号"]').setValue('44010019900101100x')
        await wrapper.find('input[placeholder="11 位手机号"]').setValue('13800138000')
        await flushPromises()
        await nextTick()
    }

    async function submitOrder(wrapper) {
        const confirmButton = wrapper.findAll('button')
            .find(button => button.text().trim() === '确认订单')
        await confirmButton.trigger('click')
        await flushPromises()
        await nextTick()
        expect(wrapper.findComponent(ElDialog).props('modelValue')).toBe(true)
        const submitButton = wrapper.findAll('button')
            .find(button => button.text().trim() === '提交订单')
            || Array.from(document.body.querySelectorAll('.el-dialog button'))
                .find(button => button.textContent.trim() === '提交订单')
        expect(submitButton).toBeTruthy()
        if (typeof submitButton.trigger === 'function') {
            await submitButton.trigger('click')
        } else {
            submitButton.click()
        }
        await flushPromises()
        await nextTick()
    }

    it('展示步骤引导、航程摘要与格式化时间票价', async () => {
        api.seats.mockResolvedValue({
            data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }] }
        })
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await pick(wrapper, S1)

        expect(wrapper.text()).toContain('1. 选择班次')
        expect(wrapper.text()).toContain('2. 选座与乘船人')
        expect(wrapper.text()).toContain('3. 确认并支付')
        expect(wrapper.text()).toContain('2099-01-01 08:00:00')
        expect(wrapper.text()).toContain('2099-01-01 12:30:00')
        expect(wrapper.text()).toContain('100.00 元')
        expect(wrapper.text()).not.toMatch(/\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/)

        await addFirstRow(wrapper)
        expect(wrapper.find('.order-summary-bar').text()).toContain('A1')
        expect(wrapper.find('.order-summary-bar').text()).toContain('共 1 张')
        expect(wrapper.find('.summary-total strong').text()).toBe('100.00 元')
    })

    it('代售成功后才归档勾选的手填乘客并自动规范身份证', async () => {
        api.seats.mockResolvedValue({
            data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }] }
        })
        vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
        vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue(new Error('继续售票'))
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await pick(wrapper, S1)
        await addFirstRow(wrapper)
        await fillManualPassenger(wrapper)

        expect(wrapper.find('input[placeholder="18 位身份证号"]').element.value)
            .toBe('44010019900101100X')
        expect(wrapper.find('.el-input__count').text()).toContain('18')

        const saveCell = wrapper.find('.preset-save-cell')
        expect(saveCell.exists()).toBe(true)
        saveCell.findComponent(ElCheckbox).vm.$emit('update:modelValue', true)
        await nextTick()
        const relation = wrapper.findAllComponents(ElSelect)
            .find(select => select.props('placeholder') === '关系')
        relation.vm.$emit('update:modelValue', '家人')
        await nextTick()

        await submitOrder(wrapper)

        expect(api.create).toHaveBeenCalledWith({
            scheduleId: 1,
            seats: [{
                seatNo: 'A1',
                passengerName: '乘客丙',
                idCard: '44010019900101100X',
                phone: '13800138000'
            }]
        })
        expect(presetApi.addPreset).toHaveBeenCalledWith({
            name: '乘客丙',
            idCard: '44010019900101100X',
            phone: '13800138000',
            category: '家人'
        }, {
            owner: PROFILE.username,
            defaultEmpty: false
        })
    })

    it('代售失败时不归档到常用乘客', async () => {
        api.seats.mockResolvedValue({
            data: { seats: [{ seatId: 11, seatNo: 'A1', state: '可选' }] }
        })
        api.create.mockRejectedValue(new Error('座位已售'))
        vi.spyOn(ElMessage, 'error').mockImplementation(() => {})
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await pick(wrapper, S1)
        await addFirstRow(wrapper)
        await fillManualPassenger(wrapper)

        const saveCell = wrapper.find('.preset-save-cell')
        saveCell.findComponent(ElCheckbox).vm.$emit('update:modelValue', true)
        await nextTick()
        await submitOrder(wrapper)

        expect(presetApi.addPreset).not.toHaveBeenCalled()
        expect(push).not.toHaveBeenCalled()
        expect(ElMessage.error).toHaveBeenCalledWith('座位已售')
    })
})
