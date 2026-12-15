import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const routeState = vi.hoisted(() => ({ meta: { mapRole: 'PASSENGER' } }))
const routerPush = vi.hoisted(() => vi.fn())
const api = vi.hoisted(() => ({
    portApi: { liveMap: vi.fn() },
    sellerPortApi: { liveMap: vi.fn() }
}))

vi.mock('vue-router', () => ({
    useRoute: () => routeState,
    useRouter: () => ({ push: routerPush })
}))

vi.mock('../api', () => api)

import PortLiveMap from './PortLiveMap.vue'

const LIVE_PAYLOAD = {
    scope: 'PASSENGER',
    asOf: '2026-12-15T15:00:00',
    routes: [{ id: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港', durationMin: 120, status: '正常' }],
    inTransit: [{
        scheduleId: 11, shipId: 1, shipName: '粤港01', shipType: '高速船', totalSeats: 120,
        routeId: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港',
        departTime: '2026-12-15T14:00:00', arriveTime: '2026-12-15T16:00:00',
        progressPercent: 50, scheduleStatus: '已发船', soldSeats: null, remainingSeats: null, checkedInCount: null
    }],
    ports: [{
        port: '广州港', dockedCount: 1,
        dockedShips: [{ shipId: 2, shipName: '粤港02', shipType: '普通船', totalSeats: 100 }],
        upcomingCount: 1,
        upcomingSchedules: [{
            scheduleId: 22, routeId: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港',
            shipId: 2, shipName: '粤港02', departTime: '2026-12-15T18:00:00', arriveTime: '2026-12-15T20:00:00',
            price: 150, totalSeats: 100, soldSeats: null, remainingSeats: 88, checkedInCount: null
        }]
    }]
}

describe('PortLiveMap', () => {
    beforeEach(() => {
        vi.clearAllMocks()
    })

    it('乘客模式调用 portApi.liveMap 并提供购票入口', async () => {
        routeState.meta = { mapRole: 'PASSENGER' }
        api.portApi.liveMap.mockResolvedValue({ data: LIVE_PAYLOAD })

        const wrapper = mount(PortLiveMap, { global: { plugins: [ElementPlus] } })
        await flushPromises()

        expect(api.portApi.liveMap).toHaveBeenCalledTimes(1)
        expect(api.sellerPortApi.liveMap).not.toHaveBeenCalled()
        expect(wrapper.text()).toContain('航线地图')
        expect(wrapper.text()).toContain('购票')
        expect(wrapper.text()).not.toContain('去检票')
        wrapper.unmount()
    })

    it('售票员模式调用 sellerPortApi.liveMap 并提供代售与检票入口', async () => {
        routeState.meta = { mapRole: 'SELLER' }
        api.sellerPortApi.liveMap.mockResolvedValue({
            data: {
                ...LIVE_PAYLOAD,
                scope: 'SELLER',
                inTransit: [{ ...LIVE_PAYLOAD.inTransit[0], soldSeats: 30, remainingSeats: 90, checkedInCount: 28 }],
                ports: [{
                    ...LIVE_PAYLOAD.ports[0],
                    upcomingSchedules: [{ ...LIVE_PAYLOAD.ports[0].upcomingSchedules[0], soldSeats: 12, checkedInCount: 2 }]
                }]
            }
        })

        const wrapper = mount(PortLiveMap, { global: { plugins: [ElementPlus] } })
        await flushPromises()

        expect(api.sellerPortApi.liveMap).toHaveBeenCalledTimes(1)
        expect(api.portApi.liveMap).not.toHaveBeenCalled()
        expect(wrapper.text()).toContain('航线态势')
        expect(wrapper.text()).toContain('代售开票')
        expect(wrapper.text()).toContain('去检票')
        wrapper.unmount()
    })
})
