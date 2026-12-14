import { describe, expect, it } from 'vitest'
import { ADMIN_PREFIX, SELLER_PREFIX, canGoSell, layoutPath, layoutPrefix } from './layoutPaths'

describe('layoutPaths 按当前布局取跳转路径', () => {
    it('管理端路由取 /admin 前缀，售票端与未知路径取 /seller 前缀', () => {
        expect(layoutPrefix('/admin/check-in')).toBe(ADMIN_PREFIX)
        expect(layoutPrefix('/admin/agent-orders')).toBe(ADMIN_PREFIX)
        expect(layoutPrefix('/seller/check-in')).toBe(SELLER_PREFIX)
        expect(layoutPrefix('/')).toBe(SELLER_PREFIX)
        expect(layoutPrefix('')).toBe(SELLER_PREFIX)
        expect(layoutPrefix(undefined)).toBe(SELLER_PREFIX)
    })

    it('同一按钮在两个布局下落到各自的同级路由', () => {
        expect(layoutPath('/admin/check-in', '/check-ins')).toBe('/admin/check-ins')
        expect(layoutPath('/seller/check-in', '/check-ins')).toBe('/seller/check-ins')
        expect(layoutPath('/admin/agent-orders', '/orders')).toBe('/admin/orders')
        expect(layoutPath('/seller/orders', '/orders')).toBe('/seller/orders')
        expect(layoutPath('/admin/check-ins', '/check-in')).toBe('/admin/check-in')
    })

    it('代售开票只在售票端可用，管理端禁用 F2', () => {
        expect(canGoSell('/seller/check-in')).toBe(true)
        expect(canGoSell('/seller/check-ins')).toBe(true)
        expect(canGoSell('/admin/check-in')).toBe(false)
        expect(canGoSell('/admin/check-ins')).toBe(false)
    })
})
