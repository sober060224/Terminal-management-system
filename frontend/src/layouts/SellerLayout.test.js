import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const nav = vi.hoisted(() => ({
    path: '/seller/sell',
    push: vi.fn()
}))

vi.mock('vue-router', () => ({
    useRoute: () => ({
        get path() {
            return nav.path
        }
    }),
    useRouter: () => ({
        push: nav.push
    })
}))

import SellerLayout from './SellerLayout.vue'

let wrapper = null

function mountLayout(path = '/seller/sell') {
    nav.path = path
    wrapper = mount(SellerLayout, {
        global: {
            stubs: {
                LayoutShell: {
                    name: 'LayoutShell',
                    props: ['role'],
                    template: '<div class="layout-shell-stub" :data-role="role" />'
                }
            }
        }
    })
    return wrapper
}

function pressKey(key, init = {}) {
    const event = new KeyboardEvent('keydown', { key, cancelable: true, ...init })
    window.dispatchEvent(event)
    return event
}

beforeEach(() => {
    vi.clearAllMocks()
    nav.path = '/seller/sell'
    document.body.innerHTML = ''
})

afterEach(() => {
    if (wrapper) {
        wrapper.unmount()
        wrapper = null
    }
    document.body.innerHTML = ''
})

describe('SellerLayout 全局 F3 快捷键', () => {
    it('透传 SELLER 角色并在其他售票端子页按 F3 跳转到检票台', () => {
        const mounted = mountLayout('/seller/sell')
        expect(mounted.find('.layout-shell-stub').attributes('data-role')).toBe('SELLER')

        const sellEvent = pressKey('F3')
        expect(sellEvent.defaultPrevented).toBe(true)
        expect(nav.push).toHaveBeenCalledTimes(1)
        expect(nav.push).toHaveBeenLastCalledWith('/seller/check-in')

        nav.path = '/seller/orders'
        const ordersEvent = pressKey('F3')
        expect(ordersEvent.defaultPrevented).toBe(true)
        expect(nav.push).toHaveBeenCalledTimes(2)
        expect(nav.push).toHaveBeenLastCalledWith('/seller/check-in')
    })

    it('在检票核验页与检票记录页让权给子页面自身监听', () => {
        mountLayout('/seller/check-in')
        for (const path of ['/seller/check-in', '/seller/check-ins', '/seller/check-ins/']) {
            nav.path = path
            const event = pressKey('F3')
            expect(event.defaultPrevented).toBe(false)
        }
        expect(nav.push).not.toHaveBeenCalled()
    })

    it('在已拦截事件、修饰键、连发、非 F3 键或存在可见弹窗时忽略', () => {
        mountLayout('/seller/sell')

        const prevented = new KeyboardEvent('keydown', { key: 'F3', cancelable: true })
        prevented.preventDefault()
        window.dispatchEvent(prevented)

        expect(pressKey('F3', { ctrlKey: true }).defaultPrevented).toBe(false)
        expect(pressKey('F3', { repeat: true }).defaultPrevented).toBe(false)
        expect(pressKey('F2').defaultPrevented).toBe(false)
        expect(pressKey('Enter').defaultPrevented).toBe(false)

        const overlay = document.createElement('div')
        overlay.className = 'el-overlay-dialog'
        document.body.appendChild(overlay)
        expect(pressKey('F3').defaultPrevented).toBe(false)
        expect(nav.push).not.toHaveBeenCalled()

        overlay.style.display = 'none'
        expect(pressKey('F3').defaultPrevented).toBe(true)
        expect(nav.push).toHaveBeenCalledTimes(1)
        expect(nav.push).toHaveBeenLastCalledWith('/seller/check-in')
    })

    it('卸载后移除 window 级 keydown 监听', () => {
        const mounted = mountLayout('/seller/sell')
        mounted.unmount()
        wrapper = null

        const event = pressKey('F3')
        expect(event.defaultPrevented).toBe(false)
        expect(nav.push).not.toHaveBeenCalled()
    })
})
