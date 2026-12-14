import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElDrawer, ElMessage, ElSelect } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const routeState = vi.hoisted(() => ({ params: { id: '42' } }))
const routerPush = vi.hoisted(() => vi.fn())
const routerBack = vi.hoisted(() => vi.fn())

vi.mock('vue-router', () => ({
    useRoute: () => routeState,
    useRouter: () => ({ push: routerPush, back: routerBack })
}))

const api = vi.hoisted(() => ({
    adminRouteApi: { list: vi.fn(), detail: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() },
    adminShipApi: { list: vi.fn(), detail: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() },
    adminScheduleApi: {
        list: vi.fn(), detail: vi.fn(), create: vi.fn(), update: vi.fn(),
        batchCreate: vi.fn(), publish: vi.fn(), cancel: vi.fn(), remove: vi.fn()
    },
    orderApi: { detail: vi.fn() },
    scheduleApi: { list: vi.fn(), seats: vi.fn() }
}))

vi.mock('./api', () => api)

import ScheduleSearch from './views/passenger/ScheduleSearch.vue'
import AdminRoutes from './views/admin/AdminRoutes.vue'
import AdminShips from './views/admin/AdminShips.vue'
import AdminSchedules from './views/admin/AdminSchedules.vue'
import OrderDetail from './views/OrderDetail.vue'
import RebookDialog from './components/RebookDialog.vue'

function deferred() {
    let resolve
    let reject
    const promise = new Promise((res, rej) => {
        resolve = res
        reject = rej
    })
    return { promise, resolve, reject }
}

function canceledError() {
    return Object.assign(new Error('canceled'), { code: 'ERR_CANCELED' })
}

const wrappers = []
let errSpy

function trackMount(component, props = {}) {
    const w = mount(component, {
        props,
        global: { plugins: [ElementPlus] }
    })
    wrappers.push(w)
    return w
}

function buttonsByText(wrapper, text) {
    return wrapper.findAll('button').filter(b => b.text() === text)
}

beforeEach(() => {
    vi.clearAllMocks()
    routeState.params = { id: '42' }
    errSpy = vi.spyOn(ElMessage, 'error').mockImplementation(() => {})
})

afterEach(() => {
    while (wrappers.length) {
        wrappers.pop().unmount()
    }
    errSpy.mockRestore()
})

describe('AUD-A3-002 原生 AbortController 取消与防乱序', () => {
    it('ScheduleSearch 连续刷新中止旧请求、忽略取消错误并丢弃迟到响应', async () => {
        const d1 = deferred()
        const d2 = deferred()
        const d3 = deferred()
        api.scheduleApi.list
            .mockReturnValueOnce(d1.promise)
            .mockReturnValueOnce(d2.promise)
            .mockReturnValueOnce(d3.promise)

        const wrapper = trackMount(ScheduleSearch)
        const s1 = api.scheduleApi.list.mock.calls[0][0].signal
        expect(s1).toBeInstanceOf(AbortSignal)

        await buttonsByText(wrapper, '刷新')[0].trigger('click')
        const s2 = api.scheduleApi.list.mock.calls[1][0].signal
        expect(s1.aborted).toBe(true)
        d1.reject(canceledError())
        await flushPromises()
        expect(errSpy).not.toHaveBeenCalled()

        wrapper.vm.load()
        expect(s2.aborted).toBe(true)
        d3.resolve({
            data: [{
                id: 2, routeName: '新航线', startPort: '甲港', endPort: '乙港',
                shipName: '新船', departTime: '2099-01-02 09:00', price: '80.00', remainingSeats: 10
            }]
        })
        await flushPromises()
        d2.resolve({
            data: [{
                id: 1, routeName: '旧航线', startPort: '甲港', endPort: '乙港',
                shipName: '旧船', departTime: '2099-01-01 08:00', price: '60.00', remainingSeats: 5
            }]
        })
        await flushPromises()

        expect(wrapper.text()).toContain('新航线')
        expect(wrapper.text()).not.toContain('旧航线')
        expect(errSpy).not.toHaveBeenCalled()
    })

    it('AdminRoutes 切换抽屉/关闭抽屉与卸载分别中止对应请求', async () => {
        const dList1 = deferred()
        const dList2 = deferred()
        const dDetail1 = deferred()
        const dDetail2 = deferred()
        const dDetail3 = deferred()
        api.adminRouteApi.list
            .mockReturnValueOnce(dList1.promise)
            .mockReturnValueOnce(dList2.promise)
        api.adminRouteApi.detail
            .mockReturnValueOnce(dDetail1.promise)
            .mockReturnValueOnce(dDetail2.promise)
            .mockReturnValueOnce(dDetail3.promise)

        const wrapper = trackMount(AdminRoutes)
        dList1.resolve({
            data: {
                items: [
                    { id: 1, routeName: '航线一', startPort: 'A', endPort: 'B', durationMin: 60, status: '正常' },
                    { id: 2, routeName: '航线二', startPort: 'C', endPort: 'D', durationMin: 90, status: '正常' }
                ],
                total: 2
            }
        })
        await flushPromises()

        const viewBtns = buttonsByText(wrapper, '查看班次')
        await viewBtns[0].trigger('click')
        await viewBtns[1].trigger('click')
        const sDetail1 = api.adminRouteApi.detail.mock.calls[0][1].signal
        const sDetail2 = api.adminRouteApi.detail.mock.calls[1][1].signal
        expect(api.adminRouteApi.detail.mock.calls[0][0]).toBe(1)
        expect(api.adminRouteApi.detail.mock.calls[1][0]).toBe(2)
        expect(sDetail1.aborted).toBe(true)
        expect(sDetail2.aborted).toBe(false)
        dDetail1.reject(canceledError())
        dDetail2.resolve({ data: { id: 2, routeName: '航线二', schedules: [] } })
        await flushPromises()

        await viewBtns[0].trigger('click')
        const sDetail3 = api.adminRouteApi.detail.mock.calls[2][1].signal
        wrapper.findComponent(ElDrawer).vm.$emit('update:modelValue', false)
        await flushPromises()
        expect(sDetail3.aborted).toBe(true)
        dDetail3.reject(canceledError())
        await flushPromises()

        await buttonsByText(wrapper, '搜索')[0].trigger('click')
        const sList2 = api.adminRouteApi.list.mock.calls[1][1].signal
        wrapper.unmount()
        expect(sList2.aborted).toBe(true)
        dList2.reject(canceledError())
        await flushPromises()
        expect(errSpy).not.toHaveBeenCalled()
    })

    it('AdminShips 重新搜索与卸载中止在途列表请求', async () => {
        const d1 = deferred()
        const d2 = deferred()
        api.adminShipApi.list.mockReturnValueOnce(d1.promise).mockReturnValueOnce(d2.promise)

        const wrapper = trackMount(AdminShips)
        const s1 = api.adminShipApi.list.mock.calls[0][1].signal
        await buttonsByText(wrapper, '搜索')[0].trigger('click')
        const s2 = api.adminShipApi.list.mock.calls[1][1].signal
        expect(s1.aborted).toBe(true)
        expect(s2.aborted).toBe(false)

        wrapper.unmount()
        expect(s2.aborted).toBe(true)
        d1.reject(canceledError())
        d2.reject(canceledError())
        await flushPromises()
        expect(errSpy).not.toHaveBeenCalled()
    })

    it('AdminSchedules 刷新列表不误伤选项请求，卸载时两者全部中止', async () => {
        const dList1 = deferred()
        const dList2 = deferred()
        const dRoute = deferred()
        const dShip = deferred()
        api.adminScheduleApi.list.mockReturnValueOnce(dList1.promise).mockReturnValueOnce(dList2.promise)
        api.adminRouteApi.list.mockReturnValueOnce(dRoute.promise)
        api.adminShipApi.list.mockReturnValueOnce(dShip.promise)

        const wrapper = trackMount(AdminSchedules)
        const sList1 = api.adminScheduleApi.list.mock.calls[0][1].signal
        const sRoute = api.adminRouteApi.list.mock.calls[0][1].signal
        const sShip = api.adminShipApi.list.mock.calls[0][1].signal
        expect(sRoute).toBe(sShip)

        await buttonsByText(wrapper, '搜索')[0].trigger('click')
        const sList2 = api.adminScheduleApi.list.mock.calls[1][1].signal
        expect(sList1.aborted).toBe(true)
        expect(sRoute.aborted).toBe(false)

        wrapper.unmount()
        expect(sList2.aborted).toBe(true)
        expect(sRoute.aborted).toBe(true)
        expect(sShip.aborted).toBe(true)
        dList1.reject(canceledError())
        dList2.reject(canceledError())
        dRoute.reject(canceledError())
        dShip.reject(canceledError())
        await flushPromises()
        expect(errSpy).not.toHaveBeenCalled()
    })

    it('OrderDetail 卸载时中止详情请求且不弹出错误提示', async () => {
        const d = deferred()
        api.orderApi.detail.mockReturnValueOnce(d.promise)

        const wrapper = trackMount(OrderDetail)
        expect(api.orderApi.detail).toHaveBeenCalledWith('42', { signal: expect.any(AbortSignal) })
        const signal = api.orderApi.detail.mock.calls[0][1].signal
        wrapper.unmount()
        expect(signal.aborted).toBe(true)
        d.reject(canceledError())
        await flushPromises()
        expect(errSpy).not.toHaveBeenCalled()
    })

    it('RebookDialog 切换目标班次与关闭弹窗中止在途请求', async () => {
        const dList1 = deferred()
        const dList2 = deferred()
        const dSeat1 = deferred()
        const dSeat2 = deferred()
        api.scheduleApi.list.mockReturnValueOnce(dList1.promise).mockReturnValueOnce(dList2.promise)
        api.scheduleApi.seats.mockReturnValueOnce(dSeat1.promise).mockReturnValueOnce(dSeat2.promise)

        const sched2 = { id: 2, routeId: 7, routeName: '粤海', shipName: '一号', departTime: '2099-01-01 08:00', price: '100.00' }
        const sched3 = { id: 3, routeId: 7, routeName: '粤海', shipName: '二号', departTime: '2099-01-01 10:00', price: '100.00' }
        const wrapper = trackMount(RebookDialog, {
            modelValue: false,
            origin: { id: 10, routeId: 7, scheduleId: 1, price: '100.00', departTime: '2099-01-01 06:00' }
        })

        await wrapper.setProps({ modelValue: true })
        await flushPromises()
        dList1.resolve({ data: [sched2, sched3] })
        await flushPromises()

        const select = wrapper.findComponent(ElSelect)
        select.vm.$emit('change', sched2)
        select.vm.$emit('change', sched3)
        await flushPromises()
        const sSeat1 = api.scheduleApi.seats.mock.calls[0][1].signal
        const sSeat2 = api.scheduleApi.seats.mock.calls[1][1].signal
        expect(sSeat1.aborted).toBe(true)
        expect(sSeat2.aborted).toBe(false)
        dSeat1.reject(canceledError())
        await flushPromises()

        await wrapper.setProps({ modelValue: false })
        await flushPromises()
        expect(sSeat2.aborted).toBe(true)
        dSeat2.reject(canceledError())
        await flushPromises()

        await wrapper.setProps({ modelValue: true })
        await flushPromises()
        const sList2 = api.scheduleApi.list.mock.calls[1][0].signal
        await wrapper.setProps({ modelValue: false })
        await flushPromises()
        expect(sList2.aborted).toBe(true)
        dList2.reject(canceledError())
        await flushPromises()
        expect(errSpy).not.toHaveBeenCalled()
    })
})
