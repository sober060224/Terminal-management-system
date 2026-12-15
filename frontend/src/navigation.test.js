import { describe, it, expect } from 'vitest'
import { NAVIGATION, navigationFor } from './navigation'

const withoutRoles = items => items.map(({ path, title, icon }) => ({ path, title, icon }))

describe('navigation', () => {
    it('管理员菜单保持现有入口、标题和图标', () => {
        expect(withoutRoles(navigationFor('ADMIN'))).toEqual([
            { path: '/admin/users', title: '用户管理', icon: 'UserFilled' },
            { path: '/admin/routes', title: '航线管理', icon: 'Guide' },
            { path: '/admin/ships', title: '船舶管理', icon: 'Ship' },
            { path: '/admin/schedules', title: '班次管理', icon: 'Calendar' },
            { path: '/admin/ports', title: '港口空闲船只', icon: 'Location' },
            { path: '/admin/route-fares', title: '票价标准', icon: 'Money' },
            { path: '/admin/orders', title: '全部订单', icon: 'List' },
            { path: '/admin/reports', title: '统计报表', icon: 'DataAnalysis' },
            { path: '/admin/agent-orders', title: '代售订单', icon: 'Document' },
            { path: '/admin/check-in', title: '检票核验', icon: 'CircleCheck' },
            { path: '/admin/check-ins', title: '检票记录', icon: 'Tickets' },
            { path: '/admin/performance', title: '个人业绩', icon: 'TrendCharts' },
            { path: '/admin/presets', title: '常用乘客', icon: 'Avatar' }
        ])
    })

    it('管理员菜单不指向售票员或乘客布局', () => {
        for (const item of navigationFor('ADMIN')) {
            expect(item.path.startsWith('/seller')).toBe(false)
            expect(item.path).not.toBe('/')
        }
    })

    it('售票员只看到售票入口', () => {
        expect(withoutRoles(navigationFor('SELLER'))).toEqual([
            { path: '/seller/sell', title: '代售开票', icon: 'CirclePlus' },
            { path: '/seller/orders', title: '代售订单', icon: 'Document' },
            { path: '/seller/check-in', title: '检票核验', icon: 'CircleCheck' },
            { path: '/seller/check-ins', title: '检票记录', icon: 'Tickets' },
            { path: '/seller/performance', title: '个人业绩', icon: 'TrendCharts' },
            { path: '/seller/ports', title: '航线态势', icon: 'Location' },
            { path: '/seller/presets', title: '常用乘客', icon: 'Avatar' }
        ])
    })

    it('乘客看到查询、我的船票和航线地图', () => {
        expect(withoutRoles(navigationFor('PASSENGER'))).toEqual([
            { path: '/', title: '查询班次', icon: 'Compass' },
            { path: '/my-orders', title: '我的船票', icon: 'Document' },
            { path: '/ports', title: '航线地图', icon: 'Location' },
            { path: '/presets', title: '常用乘客', icon: 'Avatar' }
        ])
    })

    it('常用乘客是辅助入口：各角色主业务入口都排在它前面', () => {
        // 乘客端第一入口必须是「查询班次」
        expect(navigationFor('PASSENGER')[0].path).toBe('/')
        for (const role of ['ADMIN', 'SELLER', 'PASSENGER']) {
            const items = navigationFor(role)
            const presetAt = items.findIndex(i => i.path.endsWith('/presets') || i.path === '/presets')
            expect(presetAt).toBe(items.length - 1)
        }
    })

    it('未知角色没有菜单，包括对象原型属性名', () => {
        expect(navigationFor('UNKNOWN')).toEqual([])
        expect(navigationFor('toString')).toEqual([])
    })

    it('每个菜单项都有路径、标题、图标和角色限制', () => {
        for (const items of Object.values(NAVIGATION)) {
            for (const item of items) {
                expect(item.path).toBeTruthy()
                expect(item.title).toBeTruthy()
                expect(item.icon).toBeTruthy()
                expect(item.roles.length).toBeGreaterThan(0)
            }
        }
    })
})
