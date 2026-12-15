import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it, vi } from 'vitest'
import PortShipMap from './PortShipMap.vue'

const SAMPLE_ROUTES = [
    { id: 1, routeName: '广州-香港', startPort: '广州港', endPort: '香港港', durationMin: 120, status: '正常' },
    { id: 2, routeName: '香港-广州', startPort: '香港港', endPort: '广州港', durationMin: 120, status: '正常' },
    { id: 3, routeName: '停运线', startPort: '广州港', endPort: '澳门港', durationMin: 90, status: '停运' }
]

const SAMPLE_PORTS = [
    {
        port: '广州港',
        idleCount: 1,
        idleShips: [{ id: 1, shipName: '粤港01', shipType: '高速船', totalSeats: 120, status: '正常', idle: true }],
        busyShips: []
    },
    { port: '香港港', idleCount: 0, idleShips: [], busyShips: [] }
]

const SAMPLE_TRANSIT = [
    {
        scheduleId: 101,
        id: 2,
        shipName: '粤港02',
        shipType: '普通船',
        totalSeats: 100,
        routeId: 1,
        routeName: '广州-香港',
        startPort: '广州港',
        endPort: '香港港',
        departTime: '2026-12-15T14:00:00',
        arriveTime: '2026-12-15T16:00:00',
        progressPercent: 0
    },
    {
        scheduleId: 102,
        id: 3,
        shipName: '粤澳01',
        shipType: '豪华船',
        totalSeats: 80,
        routeId: 1,
        routeName: '广州-香港',
        startPort: '广州港',
        endPort: '香港港',
        departTime: '2026-12-15T13:00:00',
        arriveTime: '2026-12-15T15:00:00',
        progressPercent: 100
    }
]

describe('PortShipMap', () => {
    it('格式化 asOf 去除纳秒，默认隐藏停运航线，双向航线错位渲染且 0%/100% 船不压港口', () => {
        const wrapper = mount(PortShipMap, {
            props: {
                mode: 'ADMIN',
                ports: SAMPLE_PORTS,
                routes: SAMPLE_ROUTES,
                inTransit: SAMPLE_TRANSIT,
                asOf: '2026-12-15T15:18:54.5698646',
                showSuspended: false
            },
            global: { plugins: [ElementPlus] }
        })

        expect(wrapper.text()).toContain('2026-12-15 15:18:54')
        expect(wrapper.text()).not.toContain('5698646')
        expect(wrapper.text()).not.toContain('停运线')
        expect(wrapper.text()).toContain('已默认隐藏 1 条停运航线')

        // 两条双向航线路径不同（错位曲线）
        const paths = wrapper.findAll('svg path[stroke="#2C86AE"]').map(p => p.attributes('d'))
        expect(paths).toHaveLength(2)
        expect(paths[0]).not.toBe(paths[1])

        // 0% 和 100% 在途船坐标均远离港口圆心（广州港 356,118；香港港 766,418）
        const transitGs = wrapper.findAll('svg g.svg-clickable').filter(g => g.text().includes('粤港02') || g.text().includes('粤澳01'))
        expect(transitGs.length).toBeGreaterThanOrEqual(2)
        for (const g of transitGs) {
            const tr = g.attributes('transform') || ''
            const m = /translate\((\d+),(\d+)\)/.exec(tr)
            expect(m).not.toBeNull()
            const x = Number(m[1])
            const y = Number(m[2])
            expect(Math.hypot(x - 330, y - 108)).toBeGreaterThan(50)
            expect(Math.hypot(x - 784, y - 434)).toBeGreaterThan(50)
        }

        // 图例保留回归断言关键字
        const legend = wrapper.find('.legend').text()
        expect(legend).toContain('空闲可排班')
        expect(legend).toContain('在途')
        wrapper.unmount()
    })

    it('按当前实际时间每秒走字并实时推进在途船进度，到港后触发 need-sync', async () => {
        vi.useFakeTimers()
        try {
            const wrapper = mount(PortShipMap, {
                props: {
                    mode: 'PASSENGER',
                    ports: SAMPLE_PORTS,
                    routes: SAMPLE_ROUTES,
                    inTransit: [
                        {
                            scheduleId: 201,
                            id: 2,
                            shipName: '粤港02',
                            shipType: '高速船',
                            totalSeats: 120,
                            routeId: 1,
                            routeName: '广州-香港',
                            startPort: '广州港',
                            endPort: '香港港',
                            departTime: '2026-12-15T14:00:00',
                            arriveTime: '2026-12-15T15:00:00',
                            progressPercent: 50
                        }
                    ],
                    asOf: '2026-12-15T14:59:58'
                },
                global: { plugins: [ElementPlus] }
            })
            expect(wrapper.text()).toContain('2026-12-15 14:59:58')
            await vi.advanceTimersByTimeAsync(3000)
            await nextTick()
            expect(wrapper.text()).toContain('2026-12-15 15:00:01')
            expect(wrapper.emitted('need-sync')).toBeTruthy()
            wrapper.unmount()
        } finally {
            vi.useRealTimers()
        }
    })

    it('点击在途船卡片展开详情并触发管理员班次跳转事件', async () => {
        const wrapper = mount(PortShipMap, {
            props: {
                mode: 'ADMIN',
                ports: SAMPLE_PORTS,
                routes: SAMPLE_ROUTES,
                inTransit: SAMPLE_TRANSIT,
                asOf: '2026-12-15T15:00:00'
            },
            global: { plugins: [ElementPlus] }
        })

        await wrapper.findAll('.transit-card')[0].trigger('click')
        expect(wrapper.text()).toContain('查看班次详情')
        await wrapper.findAll('button').find(b => b.text() === '查看班次详情').trigger('click')
        expect(wrapper.emitted('action')?.[0]?.[0]).toEqual({ type: 'admin-schedule', scheduleId: 101 })
        wrapper.unmount()
    })
})
