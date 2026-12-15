import { nextTick, reactive } from 'vue'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
    route: null,
    push: vi.fn(),
    login: vi.fn(),
    role: 'PASSENGER'
}))

vi.mock('vue-router', () => ({
    useRoute: () => mocks.route,
    useRouter: () => ({ push: mocks.push })
}))

vi.mock('../router', () => ({
    LANDING: {
        ADMIN: '/admin',
        SELLER: '/seller',
        PASSENGER: '/'
    }
}))

vi.mock('../store/user', () => ({
    useUserStore: () => ({
        login: mocks.login,
        get role() {
            return mocks.role
        }
    })
}))

import LoginView from './LoginView.vue'

let wrapper

function mountPage() {
    wrapper = mount(LoginView, {
        attachTo: document.body,
        global: {
            plugins: [ElementPlus],
            stubs: { RouterLink: RouterLinkStub }
        }
    })
    return wrapper
}

async function fillForm(username = 'demo_user', password = 'secret123') {
    await wrapper.find('input[autocomplete="username"]').setValue(username)
    await wrapper.find('input[autocomplete="current-password"]').setValue(password)
}

async function submitForm() {
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    await nextTick()
}

describe('LoginView', () => {
    beforeEach(() => {
        vi.clearAllMocks()
        mocks.route = reactive({ query: {} })
        mocks.role = 'PASSENGER'
        mocks.login.mockResolvedValue({})
        vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
    })

    afterEach(() => {
        wrapper?.unmount()
        wrapper = undefined
        vi.restoreAllMocks()
    })

    it('显示新标题、副标题与三条运营航线', async () => {
        mountPage()
        await flushPromises()

        expect(wrapper.find('h1').text()).toBe('欢迎登录')
        expect(wrapper.text()).toContain('请输入账号和密码进入客运系统')
        expect(wrapper.text()).toContain('广州港 ↔ 香港港')
        expect(wrapper.text()).toContain('广州港 ↔ 澳门港')
        expect(wrapper.text()).toContain('深圳港 ↔ 珠海港')
    })

    it('读取数组 query 用户名后回填并聚焦密码框，并在 query 变化时重复应用', async () => {
        mocks.route.query.username = [' demo_user ', 'ignored']
        mountPage()
        await flushPromises()
        await nextTick()

        expect(wrapper.find('input[autocomplete="username"]').element.value).toBe('demo_user')
        expect(document.activeElement).toBe(
            wrapper.find('input[autocomplete="current-password"]').element
        )

        mocks.route.query.username = 'changed_user'
        await nextTick()
        await flushPromises()
        await nextTick()

        expect(wrapper.find('input[autocomplete="username"]').element.value).toBe('changed_user')
        expect(document.activeElement).toBe(
            wrapper.find('input[autocomplete="current-password"]').element
        )
    })

    it('纯空格密码被校验拦截，不调用登录', async () => {
        mountPage()
        await flushPromises()
        await fillForm('demo_user', '   ')
        await submitForm()

        expect(mocks.login).not.toHaveBeenCalled()
        expect(wrapper.text()).toContain('请输入密码')
    })

    it('登录成功后优先按 redirect 回跳', async () => {
        mocks.route.query.redirect = '/my-orders'
        mountPage()
        await flushPromises()
        await fillForm()
        await submitForm()

        expect(mocks.login).toHaveBeenCalledWith({
            username: 'demo_user',
            password: 'secret123',
            rememberMe: false
        })
        expect(mocks.push).toHaveBeenCalledWith('/my-orders')
    })

    it('从根路径 redirect=/ 登录时，管理员与售票员落回各自工作台而非乘客页', async () => {
        mocks.route.query.redirect = '/'
        mocks.role = 'ADMIN'
        mountPage()
        await flushPromises()
        await fillForm('admin', 'admin123')
        await submitForm()
        expect(mocks.push).toHaveBeenLastCalledWith('/admin')

        mocks.role = 'SELLER'
        await submitForm()
        expect(mocks.push).toHaveBeenLastCalledWith('/seller')
    })

    it('管理员携带明确管理端深链 redirect 时按深链回跳', async () => {
        mocks.route.query.redirect = '/admin/reports'
        mocks.role = 'ADMIN'
        mountPage()
        await flushPromises()
        await fillForm('admin', 'admin123')
        await submitForm()
        expect(mocks.push).toHaveBeenCalledWith('/admin/reports')
    })

    it('登录失败时展示错误 alert', async () => {
        mocks.login.mockRejectedValue(new Error('账号或密码错误'))
        mountPage()
        await flushPromises()
        await fillForm()
        await submitForm()

        expect(wrapper.find('.el-alert').exists()).toBe(true)
        expect(wrapper.text()).toContain('账号或密码错误')
    })
})
