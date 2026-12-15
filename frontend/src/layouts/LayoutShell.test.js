import { nextTick, reactive } from 'vue'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import {
    ArrowDown,
    Avatar,
    Calendar,
    CircleCheck,
    CirclePlus,
    Compass,
    DataAnalysis,
    Document,
    Guide,
    List,
    Location,
    Menu,
    Money,
    Ship,
    Tickets,
    TrendCharts,
    UserFilled
} from '@element-plus/icons-vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const routeState = reactive({ path: '/', meta: { title: '查询班次' } })
const routerPush = vi.fn()

vi.mock('vue-router', () => ({
    useRoute: () => routeState,
    useRouter: () => ({ push: routerPush })
}))

import LayoutShell from './LayoutShell.vue'
import { useUserStore } from '../store/user'

const ICONS = {
    ArrowDown,
    Avatar,
    Calendar,
    CircleCheck,
    CirclePlus,
    Compass,
    DataAnalysis,
    Document,
    Guide,
    List,
    Location,
    Menu,
    Money,
    Ship,
    Tickets,
    TrendCharts,
    UserFilled
}

const origMatchMedia = window.matchMedia
let wrapper = null

function mockViewport(mobile) {
    let matches = mobile
    const listeners = new Set()
    window.matchMedia = vi.fn(() => ({
        get matches() {
            return matches
        },
        media: '(max-width: 768px)',
        addEventListener: (_type, fn) => listeners.add(fn),
        removeEventListener: (_type, fn) => listeners.delete(fn)
    }))
    return (nextMobile) => {
        matches = nextMobile
        for (const fn of listeners) fn({ matches })
    }
}

function mountShell(role = 'PASSENGER', mobile = false) {
    const setMobile = mockViewport(mobile)
    const pinia = createPinia()
    setActivePinia(pinia)
    const store = useUserStore()
    store.profile = { id: 1, name: '测试用户', role }
    wrapper = mount(LayoutShell, {
        props: { role },
        global: {
            plugins: [pinia, ElementPlus],
            components: ICONS,
            mocks: { $route: routeState },
            stubs: { RouterView: { template: '<div class="view-stub" />' } }
        }
    })
    return { wrapper, setMobile, store }
}

beforeEach(() => {
    routeState.path = '/'
    routeState.meta = { title: '查询班次' }
    routerPush.mockReset()
})

afterEach(() => {
    if (wrapper) {
        wrapper.unmount()
        wrapper = null
    }
    window.matchMedia = origMatchMedia
    document.body.innerHTML = ''
})

describe('AUD-A4-001 LayoutShell 响应式抽屉导航', () => {
    it('桌面端渲染固定侧栏且不显示抽屉按钮，各角色末位保持「常用乘客」', () => {
        for (const role of ['PASSENGER', 'SELLER', 'ADMIN']) {
            const { wrapper: w } = mountShell(role, false)
            expect(w.find('.aside').exists()).toBe(true)
            expect(w.find('.menu-toggle').exists()).toBe(false)
            const items = w.findAll('.aside .el-menu-item').map(i => i.text().trim())
            expect(items[items.length - 1]).toBe('常用乘客')
            w.unmount()
            wrapper = null
        }
    })

    it('窄屏隐藏固定侧栏，点击按钮切换 aria-expanded 并在切页后自动收起', async () => {
        const { wrapper: w } = mountShell('PASSENGER', true)
        expect(w.find('.aside').exists()).toBe(false)
        const toggle = w.find('.menu-toggle')
        expect(toggle.exists()).toBe(true)
        expect(toggle.attributes('aria-label')).toBe('打开导航菜单')
        expect(toggle.attributes('aria-expanded')).toBe('false')

        await toggle.trigger('click')
        await nextTick()
        expect(toggle.attributes('aria-label')).toBe('关闭导航菜单')
        expect(toggle.attributes('aria-expanded')).toBe('true')

        routeState.path = '/my-orders'
        await nextTick()
        expect(toggle.attributes('aria-expanded')).toBe('false')
    })

    it('顶栏展示角色工作台、当前页标题与用户名首字头像', () => {
        const cases = [
            { role: 'PASSENGER', workspace: '乘客工作台', roleName: '乘客' },
            { role: 'SELLER', workspace: '售票工作台', roleName: '售票员' },
            { role: 'ADMIN', workspace: '管理工作台', roleName: '系统管理员' }
        ]
        for (const item of cases) {
            const { wrapper: w } = mountShell(item.role, false)
            expect(w.find('.workspace-label').text()).toBe(item.workspace)
            expect(w.find('.crumb').text()).toBe('查询班次')
            expect(w.find('.user-name').text()).toBe('测试用户')
            expect(w.find('.user-role-tag').text()).toBe(item.roleName)
            expect(w.find('.user-avatar').text()).toBe('测')
            expect(w.find('.user-avatar').attributes('aria-hidden')).toBe('true')
            w.unmount()
            wrapper = null
        }
    })

    it('缺少用户资料时头像和名称回退为访客', async () => {
        const { wrapper: w, store } = mountShell('PASSENGER', false)
        store.profile = null
        await nextTick()
        expect(w.find('.user-name').text()).toBe('访客')
        expect(w.find('.user-avatar').text()).toBe('访')
        expect(w.find('.user-role-tag').text()).toBe('乘客')
    })
})
