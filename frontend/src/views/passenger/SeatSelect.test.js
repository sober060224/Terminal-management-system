import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'

// SeatSelect 在 onMounted 里同时拉班次详情与座位；用可控 Promise 卡住座位请求，
// 复现「座位还在加载」的窗口。路由参数与跳转都挡掉，单测不依赖真实路由。
const route = vi.hoisted(() => ({ params: { id: '5' } }))
const push = vi.hoisted(() => vi.fn())
vi.mock('vue-router', () => ({
    useRoute: () => route,
    useRouter: () => ({ push })
}))

const api = vi.hoisted(() => ({
    detail: vi.fn(),
    seats: vi.fn(),
    create: vi.fn()
}))
vi.mock('../../api', () => ({
    scheduleApi: { detail: api.detail, seats: api.seats },
    orderApi: { create: api.create }
}))

import SeatSelect from './SeatSelect.vue'

const SCHEDULE = {
    routeName: '广州—海口',
    shipName: '椰香公主号',
    departTime: '2099-01-01 08:00',
    price: '120.00',
    remainingSeats: 30
}
const SEATS = [
    { seatId: 1, seatNo: 'A1', state: '可选' },
    { seatId: 2, seatNo: 'A2', state: '已售' }
]

function mountPage() {
    return mount(SeatSelect, { global: { plugins: [ElementPlus, createPinia()] } })
}

beforeEach(() => {
    vi.clearAllMocks()
    api.detail.mockResolvedValue({ data: SCHEDULE })
})

describe('SeatSelect 选座页的座位加载态', () => {
    it('座位请求未返回时不显示「该班次暂无座位」', async () => {
        let resolveSeats
        api.seats.mockReturnValue(new Promise((resolve) => { resolveSeats = resolve }))

        const wrapper = mountPage()
        await flushPromises()
        expect(api.seats).toHaveBeenCalledWith(5, { signal: expect.any(AbortSignal) })
        expect(wrapper.text()).not.toContain('该班次暂无座位')
        expect(wrapper.find('.seat-map').exists()).toBe(false)

        resolveSeats({ data: { seats: SEATS } })
        await flushPromises()
        expect(wrapper.text()).toContain('A1')
        expect(wrapper.findAll('.seat-map button.seat')).toHaveLength(2)
    })

    it('座位确实为空时才显示「该班次暂无座位」', async () => {
        api.seats.mockResolvedValue({ data: { seats: [] } })

        const wrapper = mountPage()
        await flushPromises()
        expect(wrapper.text()).toContain('该班次暂无座位')
    })

    it('卸载时中止在途请求且忽略 ERR_CANCELED 错误提示', async () => {
        let rejectDetail
        let rejectSeats
        api.detail.mockReturnValue(new Promise((_, reject) => { rejectDetail = reject }))
        api.seats.mockReturnValue(new Promise((_, reject) => { rejectSeats = reject }))
        const errSpy = vi.spyOn(ElMessage, 'error').mockImplementation(() => {})
        try {
            const wrapper = mountPage()
            const detailSignal = api.detail.mock.calls[0][1].signal
            const seatsSignal = api.seats.mock.calls[0][1].signal
            expect(detailSignal).toBe(seatsSignal)
            expect(detailSignal.aborted).toBe(false)

            wrapper.unmount()
            expect(detailSignal.aborted).toBe(true)

            const canceled = Object.assign(new Error('canceled'), { code: 'ERR_CANCELED' })
            rejectDetail(canceled)
            rejectSeats(canceled)
            await flushPromises()
            expect(errSpy).not.toHaveBeenCalled()
        } finally {
            errSpy.mockRestore()
        }
    })

    it('选座并填入常用乘客后禁用该证件号，删行后清空', async () => {
        api.seats.mockResolvedValue({ data: { seats: SEATS } })
        const wrapper = mountPage()
        await flushPromises()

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
