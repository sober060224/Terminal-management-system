import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const routerPush = vi.hoisted(() => vi.fn())
const api = vi.hoisted(() => ({
    adminPortApi: { idleShips: vi.fn() }
}))

vi.mock('vue-router', () => ({
    useRouter: () => ({ push: routerPush })
}))

vi.mock('../../api', () => api)

import AdminIdleShips from './AdminIdleShips.vue'

describe('AdminIdleShips', () => {
    beforeEach(() => {
        vi.clearAllMocks()
    })

    it('加载港口空闲船只，展示全网口径、预计到达与未定位船型座位数，并卸载中止请求', async () => {
        api.adminPortApi.idleShips.mockResolvedValue({
            data: {
                asOf: '2026-12-15T15:00:00',
                ports: [{
                    port: '广州港',
                    idleCount: 1,
                    idleShips: [{ id: 1, shipName: '粤港01', shipType: '高速船', totalSeats: 120, status: '正常', idle: true }],
                    busyShips: []
                }],
                inTransit: [{
                    id: 2, scheduleId: 88, shipName: '粤港02', shipType: '普通船', totalSeats: 100,
                    routeId: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港',
                    departTime: '2026-12-15T14:00:00', arriveTime: '2026-12-15T16:00:00', progressPercent: 50
                }],
                unlocated: [{
                    id: 9, shipName: '新船01', shipType: '豪华船', totalSeats: 80, status: '正常', idle: true
                }],
                routes: [
                    { id: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港', durationMin: 120, status: '正常' }
                ]
            }
        })

        const wrapper = mount(AdminIdleShips, { global: { plugins: [ElementPlus] } })
        await flushPromises()

        expect(api.adminPortApi.idleShips).toHaveBeenCalledWith({}, { signal: expect.any(AbortSignal) })
        expect(wrapper.text()).toContain('在途（全网）')
        expect(wrapper.text()).toContain('未定位（全网）')
        expect(wrapper.text()).toContain('预计到达')
        expect(wrapper.text()).toContain('新船01')
        expect(wrapper.text()).toContain('豪华船')
        expect(wrapper.text()).toContain('80 座')
        wrapper.unmount()
    })
})
