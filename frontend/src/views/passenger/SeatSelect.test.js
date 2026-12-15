import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElCheckbox, ElDialog, ElMessage, ElSelect } from 'element-plus'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import PresetPassengerSelect from '../../components/PresetPassengerSelect.vue'
import { useUserStore } from '../../store/user'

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
    orderApi: { create: api.create },
    authApi: {}
}))

const presetApi = vi.hoisted(() => ({
    addPreset: vi.fn()
}))
vi.mock('../../utils/presetPassengers', async importOriginal => {
    const actual = await importOriginal()
    return { ...actual, addPreset: presetApi.addPreset }
})

import SeatSelect from './SeatSelect.vue'

const SCHEDULE = {
    routeName: '广州—海口',
    startPort: '广州港',
    endPort: '海口港',
    shipName: '椰香公主号',
    departTime: '2099-01-01T08:00:00',
    arriveTime: '2099-01-01T12:30:00',
    price: '120.00',
    remainingSeats: 30
}
const SEATS = [
    { seatId: 1, seatNo: 'A1', state: '可选' },
    { seatId: 2, seatNo: 'A2', state: '已售' }
]

function mountPage(profile = null) {
    const pinia = createPinia()
    if (profile) {
        useUserStore(pinia).profile = profile
    }
    return mount(SeatSelect, {
        global: {
            plugins: [ElementPlus, pinia]
        }
    })
}

beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    presetApi.addPreset.mockReturnValue({ ok: true, persisted: true })
    api.detail.mockResolvedValue({ data: SCHEDULE })
    api.create.mockResolvedValue({})
})

afterEach(() => {
    vi.restoreAllMocks()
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

describe('SeatSelect 选座页 S3-5 交互', () => {
    const PROFILE = {
        username: 'passenger_order',
        role: 'PASSENGER',
        name: '账号甲',
        idCard: '44010019900101100X',
        phone: '13800138000'
    }

    async function addFirstRow(wrapper) {
        const seatButton = wrapper.findAll('.seat-map button.seat')
            .find(button => button.text().includes('A1'))
        await seatButton.trigger('click')
        await nextTick()
    }

    async function fillManualPassenger(wrapper, idCard = '44010019900101100x') {
        await wrapper.find('input[placeholder="乘船人姓名"]').setValue('乘客乙')
        await wrapper.find('input[placeholder="18 位身份证号"]').setValue(idCard)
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

    it('展示格式化航程、步骤引导、汇总条并自动规范身份证输入', async () => {
        api.seats.mockResolvedValue({ data: { seats: SEATS } })
        vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
        const wrapper = mountPage(PROFILE)
        await flushPromises()

        expect(wrapper.text()).toContain('1. 选择班次')
        expect(wrapper.text()).toContain('2. 选座与乘船人')
        expect(wrapper.text()).toContain('3. 确认并支付')
        expect(wrapper.text()).toContain('2099-01-01 08:00:00')
        expect(wrapper.text()).toContain('2099-01-01 12:30:00')
        expect(wrapper.text()).toContain('120.00 元')
        expect(wrapper.text()).not.toMatch(/\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/)

        await addFirstRow(wrapper)
        expect(wrapper.find('.order-summary-bar').text()).toContain('A1')
        expect(wrapper.find('.order-summary-bar').text()).toContain('共 1 张')
        expect(wrapper.find('.summary-total strong').text()).toBe('120.00 元')

        await wrapper.find('input[placeholder="18 位身份证号"]').setValue(' 44010019900101100x ')
        await flushPromises()
        await nextTick()
        expect(wrapper.find('input[placeholder="18 位身份证号"]').element.value)
            .toBe('44010019900101100X')
        expect(wrapper.find('.el-input__count').exists()).toBe(true)
        expect(wrapper.find('.el-input__count').text()).toContain('18')
    })

    it('一键填入本人优先使用当前账号「自己」分类的常用乘客', async () => {
        localStorage.setItem(
            `ferry.presetPassengers.v3:${PROFILE.username}`,
            JSON.stringify({
                v: 3,
                selfDismissed: false,
                list: [{
                    id: 'self',
                    name: '优先自己',
                    idCard: PROFILE.idCard,
                    phone: '13900139000',
                    category: '自己'
                }]
            })
        )
        api.seats.mockResolvedValue({ data: { seats: SEATS } })
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await addFirstRow(wrapper)

        const selfButton = wrapper.findAll('button')
            .find(button => button.text().trim() === '一键填入本人')
        await selfButton.trigger('click')
        await flushPromises()

        expect(wrapper.find('input[placeholder="乘船人姓名"]').element.value).toBe('优先自己')
        expect(wrapper.find('input[placeholder="18 位身份证号"]').element.value).toBe(PROFILE.idCard)
        expect(wrapper.find('input[placeholder="11 位手机号"]').element.value).toBe('13900139000')
    })

    it('没有自己常用乘客时从合法个人资料构造本人信息并填入首个空槽位', async () => {
        api.seats.mockResolvedValue({ data: { seats: SEATS } })
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await addFirstRow(wrapper)

        const selfButton = wrapper.findAll('button')
            .find(button => button.text().trim() === '一键填入本人')
        await selfButton.trigger('click')
        await flushPromises()

        expect(wrapper.find('input[placeholder="乘船人姓名"]').element.value).toBe('账号甲')
        expect(wrapper.find('input[placeholder="18 位身份证号"]').element.value).toBe(PROFILE.idCard)
        expect(wrapper.find('input[placeholder="11 位手机号"]').element.value).toBe(PROFILE.phone)
        expect(wrapper.find('.preset-save-cell').exists()).toBe(false)
    })

    it('下单成功后才归档勾选的手填乘客', async () => {
        api.seats.mockResolvedValue({ data: { seats: SEATS } })
        vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await addFirstRow(wrapper)
        await fillManualPassenger(wrapper)

        const saveCell = wrapper.find('.preset-save-cell')
        expect(saveCell.exists()).toBe(true)
        saveCell.findComponent(ElCheckbox).vm.$emit('update:modelValue', true)
        await nextTick()
        const relation = wrapper.findAllComponents(ElSelect)
            .find(select => select.props('placeholder') === '关系')
        relation.vm.$emit('update:modelValue', '朋友')
        await nextTick()

        await submitOrder(wrapper)

        expect(api.create).toHaveBeenCalledWith({
            scheduleId: 5,
            seats: [{
                seatNo: 'A1',
                passengerName: '乘客乙',
                idCard: '44010019900101100X',
                phone: '13800138000'
            }]
        })
        expect(presetApi.addPreset).toHaveBeenCalledWith({
            name: '乘客乙',
            idCard: '44010019900101100X',
            phone: '13800138000',
            category: '朋友'
        }, {
            owner: PROFILE.username,
            defaultEmpty: true
        })
        expect(push).toHaveBeenCalledWith('/my-orders')
    })

    it('下单失败时不归档到常用乘客', async () => {
        api.seats.mockResolvedValue({ data: { seats: SEATS } })
        api.create.mockRejectedValue(new Error('座位已被占用'))
        vi.spyOn(ElMessage, 'error').mockImplementation(() => {})
        const wrapper = mountPage(PROFILE)
        await flushPromises()
        await addFirstRow(wrapper)
        await fillManualPassenger(wrapper)

        const saveCell = wrapper.find('.preset-save-cell')
        saveCell.findComponent(ElCheckbox).vm.$emit('update:modelValue', true)
        await nextTick()
        await submitOrder(wrapper)

        expect(presetApi.addPreset).not.toHaveBeenCalled()
        expect(push).not.toHaveBeenCalled()
        expect(ElMessage.error).toHaveBeenCalledWith('座位已被占用')
    })
})
