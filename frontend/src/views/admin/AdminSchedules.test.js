import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const routerPush = vi.hoisted(() => vi.fn())
const api = vi.hoisted(() => ({
    adminScheduleApi: { list: vi.fn(), create: vi.fn(), update: vi.fn(), batchCreate: vi.fn(), publish: vi.fn(), cancel: vi.fn(), remove: vi.fn() },
    adminRouteApi: { list: vi.fn() },
    adminShipApi: { list: vi.fn() },
    adminRouteFareApi: { lookup: vi.fn() }
}))

vi.mock('vue-router', () => ({
    useRouter: () => ({ push: routerPush })
}))

vi.mock('../../api', () => api)

import AdminSchedules from './AdminSchedules.vue'

describe('AdminSchedules 票价标准自动带入与异常兜底', () => {
    beforeEach(() => {
        vi.clearAllMocks()
        api.adminScheduleApi.list.mockResolvedValue({ data: { items: [], total: 0 } })
        api.adminRouteApi.list.mockResolvedValue({
            data: {
                items: [
                    { id: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港', durationMin: 120, status: '正常' },
                    { id: 2, routeName: '深圳-珠海', startPort: '深圳港', endPort: '珠海港', durationMin: 150, status: '正常' }
                ]
            }
        })
        api.adminShipApi.list.mockResolvedValue({ data: { items: [] } })
    })

    it('选航线自动带入标准价并传 AbortSignal；后续查价失败清空旧自动带入价并提示', async () => {
        api.adminRouteFareApi.lookup
            .mockResolvedValueOnce({
                data: { routeId: 1, priced: true, basePrice: 100, extraFee: 50, standardPrice: 150, durationMin: 120 }
            })
            .mockRejectedValueOnce(new Error('network error'))

        const wrapper = mount(AdminSchedules, { global: { plugins: [ElementPlus] } })
        await flushPromises()

        const createBtn = wrapper.findAll('button').find(b => b.text() === '新增班次')
        await createBtn.trigger('click')
        await nextTick()

        wrapper.vm.$.setupState.form.routeId = 1
        await flushPromises()

        expect(api.adminRouteFareApi.lookup).toHaveBeenNthCalledWith(1, 1, { signal: expect.any(AbortSignal) })
        expect(wrapper.vm.$.setupState.form.price).toBe(150)
        expect(wrapper.vm.$.setupState.priceHint).toContain('标准价')

        // 切换航线 B 且查价失败：必须清空旧的自动带入价 150 并提示手工确认
        wrapper.vm.$.setupState.form.routeId = 2
        await flushPromises()

        expect(wrapper.vm.$.setupState.form.price).toBeNull()
        expect(wrapper.vm.$.setupState.priceHint).toContain('获取航线票价标准失败')
        wrapper.unmount()
    })
})
