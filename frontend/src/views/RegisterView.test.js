import { nextTick } from 'vue'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
    push: vi.fn(),
    register: vi.fn(),
    ensure: vi.fn()
}))

vi.mock('vue-router', () => ({
    useRouter: () => ({ push: mocks.push })
}))

vi.mock('../api', () => ({
    authApi: { register: mocks.register }
}))

vi.mock('../utils/presetPassengers', async importOriginal => {
    const actual = await importOriginal()
    return { ...actual, ensureSelfPreset: mocks.ensure }
})

import RegisterView from './RegisterView.vue'

let wrapper

function mountPage() {
    wrapper = mount(RegisterView, {
        global: {
            plugins: [ElementPlus],
            stubs: { RouterLink: RouterLinkStub }
        }
    })
    return wrapper
}

async function fillValidForm() {
    await wrapper.find('input[placeholder="4-20 字符，用于登录"]').setValue('form_user')
    const passwords = wrapper.findAll('input[type="password"]')
    await passwords[0].setValue('Abcd1234')
    await passwords[1].setValue('Abcd1234')
    await wrapper.find('input[placeholder="真实姓名"]').setValue('张三')
    await wrapper.find('input[placeholder="11 位手机号"]').setValue('13800138000')
    await wrapper.find('input[placeholder="18 位身份证号"]').setValue('44010019900101100X')
}

async function submitForm() {
    await wrapper.find('.submit-btn').trigger('click')
    await flushPromises()
    await nextTick()
    await flushPromises()
}

describe('RegisterView', () => {
    beforeEach(() => {
        vi.clearAllMocks()
        mocks.register.mockResolvedValue({
            data: {
                username: 'server_user',
                role: 'PASSENGER',
                name: '张三',
                phone: '13800138000',
                idCard: '44010019900101100X'
            }
        })
        mocks.ensure.mockReturnValue({ action: 'created', persisted: true })
        vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
        vi.spyOn(ElMessage, 'warning').mockImplementation(() => {})
    })

    afterEach(() => {
        wrapper?.unmount()
        wrapper = undefined
        vi.restoreAllMocks()
    })

    it('密码强度条按弱、中、强逐档点亮并更新标签', async () => {
        mountPage()
        await flushPromises()
        const password = wrapper.findAll('input[type="password"]')[0]

        await password.setValue('abc')
        await nextTick()
        expect(wrapper.findAll('.strength-segment').filter(item => item.classes('active'))).toHaveLength(1)
        expect(wrapper.find('.strength-label').text()).toBe('弱')
        expect(wrapper.find('.strength-meter').attributes('data-level')).toBe('1')

        await password.setValue('abcdef1234')
        await nextTick()
        expect(wrapper.findAll('.strength-segment').filter(item => item.classes('active'))).toHaveLength(2)
        expect(wrapper.find('.strength-label').text()).toBe('中')
        expect(wrapper.find('.strength-meter').attributes('data-level')).toBe('2')

        await password.setValue('Abcdef12!x')
        await nextTick()
        expect(wrapper.findAll('.strength-segment').filter(item => item.classes('active'))).toHaveLength(3)
        expect(wrapper.find('.strength-label').text()).toBe('强')
        expect(wrapper.find('.strength-meter').attributes('data-level')).toBe('3')
    })

    it('身份证号保留十八位上限并显示字数统计', async () => {
        mountPage()
        await flushPromises()
        const idInput = wrapper.find('input[placeholder="18 位身份证号"]')

        expect(idInput.attributes('maxlength')).toBe('18')
        expect(wrapper.find('.el-input__count').exists()).toBe(true)
        expect(wrapper.find('.el-input__count').text()).toContain('18')

        await idInput.setValue('44010019900101100X')
        await nextTick()
        expect(wrapper.find('.el-input__count').text()).toContain('18')
    })

    it('注册成功调用 ensureSelfPreset 并携带返回用户名跳转登录页', async () => {
        mountPage()
        await flushPromises()
        await fillValidForm()
        await submitForm()

        expect(mocks.register).toHaveBeenCalledWith({
            username: 'form_user',
            password: 'Abcd1234',
            name: '张三',
            phone: '13800138000',
            idCard: '44010019900101100X'
        })
        expect(mocks.ensure).toHaveBeenCalledWith(
            expect.objectContaining({ username: 'server_user', role: 'PASSENGER' }),
            { force: true }
        )
        expect(mocks.push).toHaveBeenCalledWith({
            path: '/login',
            query: { username: 'server_user' }
        })
    })

    it('接口未返回用户名时使用表单用户名收录本人并跳转登录页', async () => {
        mocks.register.mockResolvedValue({
            data: {
                role: 'PASSENGER',
                name: '张三',
                phone: '13800138000',
                idCard: '44010019900101100X'
            }
        })
        mountPage()
        await flushPromises()
        await fillValidForm()
        await submitForm()

        expect(mocks.ensure).toHaveBeenCalledWith(
            expect.objectContaining({ username: 'form_user', role: 'PASSENGER' }),
            { force: true }
        )
        expect(mocks.push).toHaveBeenCalledWith({
            path: '/login',
            query: { username: 'form_user' }
        })
    })
})
