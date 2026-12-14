import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElSelect } from 'element-plus'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'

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
    sellerOrderApi: { create: api.create }
}))

import SellerSell from './SellerSell.vue'

const S1 = { id: 1, routeName: '广州—海口', shipName: '椰香公主号', departTime: '2099-01-01 08:00', price: '100.00' }
const S2 = { id: 2, routeName: '广州—海口', shipName: '椰香公主号', departTime: '2099-01-02 08:00', price: '120.00' }

function mountPage() {
    return mount(SellerSell, { global: { plugins: [ElementPlus, createPinia()] } })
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
    api.list.mockResolvedValue({ data: [S1, S2] })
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
