import { describe, it, expect } from 'vitest'
import router, { checkAccess, LANDING } from './index'

// 直接测 router/index.js 里真正被 beforeEach 调用的那个纯函数，
// 不用复制一份逻辑进来（复制品改起来会和真身漂移）。
function to(fullPath, meta = {}) {
    return { fullPath, meta }
}

function store(role, checked = true) {
    return { isLogin: !!role, role, checked }
}

describe('checkAccess', () => {
    it('未登录跳登录页并带 redirect', () => {
        const r = checkAccess(to('/admin'), store(null))
        expect(r).toEqual({ path: '/login', query: { redirect: '/admin' } })
    })

    it('身份尚未确认时保留当前路由，不误判未登录', () => {
        const r = checkAccess(to('/admin'), store(null, false))
        expect(r).toBe(true)
    })

    it('管理员可以进 admin', () => {
        expect(checkAccess(to('/admin', { roles: ['ADMIN'] }), store('ADMIN'))).toBe(true)
    })

    it('售票员不能进 admin，被弹回自己的首页', () => {
        const r = checkAccess(to('/admin', { roles: ['ADMIN'] }), store('SELLER'))
        expect(r.path).toBe(LANDING.SELLER)
    })

    it('乘客不能进 seller', () => {
        const r = checkAccess(to('/seller', { roles: ['SELLER', 'ADMIN'] }), store('PASSENGER'))
        expect(r.path).toBe(LANDING.PASSENGER)
    })

    it('管理员也能进 seller 和 passenger', () => {
        expect(checkAccess(to('/seller', { roles: ['SELLER', 'ADMIN'] }), store('ADMIN'))).toBe(true)
        expect(checkAccess(to('/', { roles: ['PASSENGER', 'ADMIN'] }), store('ADMIN'))).toBe(true)
    })

    it('没有 roles 限制的页面，任何已登录角色都能进', () => {
        expect(checkAccess(to('/'), store('PASSENGER'))).toBe(true)
    })

    it('乘客的落点是根路径 /', () => {
        expect(LANDING.PASSENGER).toBe('/')
    })
})

describe('模块四检票路由', () => {
    it('注册检票核验与检票记录，并限制 SELLER / ADMIN', () => {
        for (const name of ['seller-check-in', 'seller-check-ins']) {
            const route = router.getRoutes().find(item => item.name === name)
            expect(route).toBeTruthy()
            expect(route.meta.roles).toHaveLength(2)
            expect(route.meta.roles).toEqual(expect.arrayContaining(['SELLER', 'ADMIN']))
            expect(checkAccess(to(route.path, route.meta), store('SELLER'))).toBe(true)
            expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)
            const blocked = checkAccess(to(route.path, route.meta), store('PASSENGER'))
            expect(blocked.path).toBe(LANDING.PASSENGER)
            const guest = checkAccess(to(route.path, route.meta), store(null))
            expect(guest).toEqual({ path: '/login', query: { redirect: route.path } })
        }
    })

    it('售票端根路径仍默认重定向至代售开票', () => {
        const sellerRoot = router.getRoutes().find(item => item.path === '/seller' && item.redirect)
        expect(sellerRoot?.redirect).toBe('/seller/sell')
    })
})

describe('模块五报表路由', () => {
    it('管理端统计报表仅允许 ADMIN，并保持 /admin 默认重定向', () => {
        const route = router.getRoutes().find(item => item.name === 'admin-reports')
        expect(route).toBeTruthy()
        expect(route.path).toBe('/admin/reports')
        expect(route.meta.roles).toEqual(['ADMIN'])
        expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)

        const sellerBlocked = checkAccess(to(route.path, route.meta), store('SELLER'))
        expect(sellerBlocked.path).toBe('/seller')
        const passengerBlocked = checkAccess(to(route.path, route.meta), store('PASSENGER'))
        expect(passengerBlocked.path).toBe('/')
        const guest = checkAccess(to(route.path, route.meta), store(null))
        expect(guest).toEqual({ path: '/login', query: { redirect: '/admin/reports' } })

        const adminRoot = router.getRoutes().find(item => item.path === '/admin' && item.redirect)
        expect(adminRoot?.redirect).toBe('/admin/users')
    })

    it('售票端个人业绩允许 SELLER / ADMIN，并保持 /seller 默认重定向', () => {
        const route = router.getRoutes().find(item => item.name === 'seller-performance')
        expect(route).toBeTruthy()
        expect(route.path).toBe('/seller/performance')
        expect(route.meta.roles).toEqual(expect.arrayContaining(['SELLER', 'ADMIN']))
        expect(checkAccess(to(route.path, route.meta), store('SELLER'))).toBe(true)
        expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)

        const passengerBlocked = checkAccess(to(route.path, route.meta), store('PASSENGER'))
        expect(passengerBlocked.path).toBe('/')
        const guest = checkAccess(to(route.path, route.meta), store(null))
        expect(guest).toEqual({ path: '/login', query: { redirect: '/seller/performance' } })

        const sellerRoot = router.getRoutes().find(item => item.path === '/seller' && item.redirect)
        expect(sellerRoot?.redirect).toBe('/seller/sell')
    })
})

describe('管理员布局下的售票端业务路由', () => {
    const ADMIN_SELLER_ROUTES = [
        'admin-agent-orders',
        'admin-check-in',
        'admin-check-ins',
        'admin-performance'
    ]

    it('四条路由均已注册在 /admin 下且只放行 ADMIN', () => {
        for (const name of ADMIN_SELLER_ROUTES) {
            const route = router.getRoutes().find(item => item.name === name)
            expect(route, name).toBeTruthy()
            expect(route.path.startsWith('/admin/'), name).toBe(true)
            expect(route.meta.roles).toEqual(['ADMIN'])
            expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)
        }
    })

    it('售票员与乘客被弹回各自首页，未登录带 redirect', () => {
        for (const name of ADMIN_SELLER_ROUTES) {
            const route = router.getRoutes().find(item => item.name === name)
            expect(checkAccess(to(route.path, route.meta), store('SELLER')).path, name)
                .toBe(LANDING.SELLER)
            expect(checkAccess(to(route.path, route.meta), store('PASSENGER')).path, name)
                .toBe(LANDING.PASSENGER)
            expect(checkAccess(to(route.path, route.meta), store(null)), name)
                .toEqual({ path: '/login', query: { redirect: route.path } })
        }
    })

    it('售票端同名业务路由仍允许 SELLER 与 ADMIN 直访', () => {
        for (const name of ['seller-orders', 'seller-check-in', 'seller-check-ins', 'seller-performance']) {
            const route = router.getRoutes().find(item => item.name === name)
            expect(route, name).toBeTruthy()
            expect(route.meta.roles).toEqual(expect.arrayContaining(['SELLER', 'ADMIN']))
        }
    })
})

describe('三端港口航线图与票价标准路由守卫', () => {
    it('管理端港口空闲船只与票价标准仅允许 ADMIN', () => {
        for (const [name, path] of [['admin-idle-ships', '/admin/ports'], ['admin-route-fares', '/admin/route-fares']]) {
            const route = router.getRoutes().find(item => item.name === name)
            expect(route, name).toBeTruthy()
            expect(route.path).toBe(path)
            expect(route.meta.roles).toEqual(['ADMIN'])
            expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)
            expect(checkAccess(to(route.path, route.meta), store('SELLER')).path).toBe(LANDING.SELLER)
            expect(checkAccess(to(route.path, route.meta), store('PASSENGER')).path).toBe(LANDING.PASSENGER)
        }
    })

    it('售票端航线态势允许 SELLER / ADMIN，拒绝 PASSENGER', () => {
        const route = router.getRoutes().find(item => item.name === 'seller-ports')
        expect(route).toBeTruthy()
        expect(route.path).toBe('/seller/ports')
        expect(route.meta.mapRole).toBe('SELLER')
        expect(checkAccess(to(route.path, route.meta), store('SELLER'))).toBe(true)
        expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)
        expect(checkAccess(to(route.path, route.meta), store('PASSENGER')).path).toBe(LANDING.PASSENGER)
    })

    it('乘客端航线地图允许 PASSENGER / ADMIN，未登录带 redirect', () => {
        const route = router.getRoutes().find(item => item.name === 'passenger-ports')
        expect(route).toBeTruthy()
        expect(route.path).toBe('/ports')
        expect(route.meta.mapRole).toBe('PASSENGER')
        expect(checkAccess(to(route.path, route.meta), store('PASSENGER'))).toBe(true)
        expect(checkAccess(to(route.path, route.meta), store('ADMIN'))).toBe(true)
        expect(checkAccess(to(route.path, route.meta), store(null))).toEqual({
            path: '/login',
            query: { redirect: '/ports' }
        })
    })
})
