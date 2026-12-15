import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
    adminRouteFareApi: {
        list: vi.fn(),
        save: vi.fn(),
        remove: vi.fn()
    }
}))

vi.mock('../../api', () => api)

import AdminRouteFares from './AdminRouteFares.vue'

describe('AdminRouteFares', () => {
    beforeEach(() => {
        vi.clearAllMocks()
    })

    it('一次性完整加载全网航线票价标准并以醒目大字展示航线与价格汇总', async () => {
        api.adminRouteFareApi.list.mockResolvedValue({
            data: {
                total: 2,
                page: 1,
                size: 100,
                items: [
                    {
                        routeId: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港',
                        durationMin: 120, basePrice: 100, extraFee: 50, standardPrice: 150, priced: true
                    },
                    {
                        routeId: 2, routeName: '深圳-珠海', startPort: '深圳港', endPort: '珠海港',
                        durationMin: 150, basePrice: null, extraFee: null, standardPrice: null, priced: false
                    }
                ]
            }
        })

        const wrapper = mount(AdminRouteFares, { global: { plugins: [ElementPlus] } })
        await flushPromises()

        expect(api.adminRouteFareApi.list).toHaveBeenCalledWith({ page: 1, size: 100 }, { signal: expect.any(AbortSignal) })
        expect(wrapper.findAll('.route-hero')[0].text().replace(/\s+/g, '')).toBe('广州→香港')
        expect(wrapper.text()).toContain('¥150.00')
        expect(wrapper.text()).toContain('未定价')
        expect(wrapper.text()).toContain('共展示全部 2 条航线')
        wrapper.unmount()
    })
})
