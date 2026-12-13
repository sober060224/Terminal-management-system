import { describe, it, expect, beforeEach, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import request from './request'
import { useUserStore } from '../store/user'

// 拦截器行为只有通过真实发请求才看得见：用假 adapter 记录请求顺序，
// 不碰网络。
describe('CSRF 令牌拦截器', () => {
    let calls
    let csrfToken

    beforeEach(() => {
        calls = []
        csrfToken = 'token-' + Math.random().toString(36).slice(2)
        request.defaults.adapter = async (config) => {
            calls.push(`${config.method} ${config.url}`)
            return {
                data: { success: true, message: '操作成功', data: { token: csrfToken, ready: true } },
                status: 200,
                statusText: 'OK',
                headers: {},
                config
            }
        }
        clearCookies()
        vi.restoreAllMocks()
    })

    function clearCookies() {
        document.cookie.split(';').forEach((c) => {
            const name = c.split('=')[0].trim()
            if (name) document.cookie = `${name}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`
        })
    }

    function setCsrfCookie() {
        document.cookie = `XSRF-TOKEN=${csrfToken}; path=/`
    }

    it('没有 XSRF-TOKEN Cookie 时，写操作前先取一次令牌', async () => {
        await request.post('/auth/login', {})
        expect(calls).toEqual(['get /auth/csrf', 'post /auth/login'])
    })

    it('已有 Cookie 时不重复取令牌', async () => {
        setCsrfCookie()
        await request.post('/auth/login', {})
        await request.post('/auth/logout', {})
        expect(calls).toEqual(['post /auth/login', 'post /auth/logout'])
    })

    it('登出删掉 Cookie 后再登录，必须重新取令牌', async () => {
        setCsrfCookie()
        await request.post('/auth/login', {})
        // 后端登出会 deleteCookies(XSRF-TOKEN)
        clearCookies()
        await request.post('/auth/login', {})
        // 关键断言：第二次不能再复用上一次已完成的 token 请求
        expect(calls).toEqual(['post /auth/login', 'get /auth/csrf', 'post /auth/login'])
    })

    it('并发的写操作只取一次令牌', async () => {
        await Promise.all([request.post('/a', {}), request.post('/b', {})])
        expect(calls.filter((c) => c === 'get /auth/csrf')).toHaveLength(1)
    })

    it('GET 请求不触发令牌获取', async () => {
        await request.get('/auth/current')
        expect(calls).toEqual(['get /auth/current'])
    })
    // 响应体原样返回：页面都按 res.data 取业务数据，这里提前拆掉 data 会让
    // 所有列表读成 undefined，显示「暂无数据」。
    it('成功响应原样返回统一响应体（页面按 res.data 取数据）', async () => {
        const res = await request.get('/auth/csrf')
        expect(res).toEqual({ success: true, message: '操作成功', data: { token: csrfToken, ready: true } })
    })

    it('业务失败按后端 message 拒绝，并带上状态码', async () => {
        setCsrfCookie()
        request.defaults.adapter = async (config) => ({
            data: { success: false, message: '用户名已存在' },
            status: 409,
            statusText: 'Conflict',
            headers: {},
            config
        })
        const err = await request.post('/auth/register', {}).catch((e) => e)
        expect(String(err)).toContain('用户名已存在')
        expect(err.status).toBe(409)
    })
})

describe('401 重定向标志位复位', () => {
    function unauthorizedAdapter(config) {
        const err = new Error('Request failed with status code 401')
        err.config = config
        err.response = {
            status: 401,
            data: { success: false, message: '请先登录', code: 'NOT_LOGGED_IN' }
        }
        return Promise.reject(err)
    }

    beforeEach(() => {
        setActivePinia(createPinia())
        window.location.hash = '#/'
        request.defaults.adapter = unauthorizedAdapter
    })

    it('并发 401 只保留首个 redirect，离开登录页后再次 401 仍会跳回登录页', async () => {
        const store = useUserStore()
        store.profile = { id: 1, role: 'PASSENGER' }
        store.loaded = true
        window.location.hash = '#/orders'

        await Promise.all([
            request.get('/orders/a').catch((e) => e),
            request.get('/orders/b').catch((e) => e)
        ])
        await Promise.resolve()

        expect(store.profile).toBeNull()
        expect(store.checked).toBe(true)
        expect(window.location.hash).toBe('#/login?redirect=%2Forders')

        // 仍在登录页时收到迟到 401，不应覆盖原 redirect 参数
        await request.get('/orders/late').catch((e) => e)
        expect(window.location.hash).toBe('#/login?redirect=%2Forders')

        // 模拟重新登录并进入其他页面后再次会话过期
        store.profile = { id: 1, role: 'PASSENGER' }
        store.loaded = true
        window.location.hash = '#/profile'
        window.dispatchEvent(new HashChangeEvent('hashchange'))

        await request.get('/auth/current').catch((e) => e)
        await Promise.resolve()

        expect(store.profile).toBeNull()
        expect(window.location.hash).toBe('#/login?redirect=%2Fprofile')
    })
})