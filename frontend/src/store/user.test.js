import { describe, it, expect, beforeEach, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useUserStore } from './user'
import { authApi } from '../api'
import { deletePreset, loadPresets, presetOptionsFor, SELF_CATEGORY } from '../utils/presetPassengers'

vi.mock('../api', () => ({
    authApi: {
        current: vi.fn(),
        login: vi.fn(),
        logout: vi.fn(),
        register: vi.fn(),
        csrf: vi.fn()
    }
}))

describe('user store', () => {
    beforeEach(() => {
        setActivePinia(createPinia())
        vi.clearAllMocks()
        window.localStorage.clear()
    })

    it('load() 会向服务端确认身份', async () => {
        authApi.current.mockResolvedValue({ success: true, message: 'ok', data: { id: 1, username: 'admin', role: 'ADMIN' } })
        const store = useUserStore()
        await store.load()
        expect(store.isLogin).toBe(true)
        expect(store.isAdmin).toBe(true)
    })

    it('401 视为确定未登录，缓存否定结果', async () => {
        const err = new Error('请先登录')
        err.status = 401
        authApi.current.mockRejectedValue(err)
        const store = useUserStore()
        await store.load()
        expect(store.isLogin).toBe(false)
        expect(store.checked).toBe(true)
        // 第二次不应再请求
        await store.load()
        expect(authApi.current).toHaveBeenCalledTimes(1)
    })

    it('网络故障不当成未登录，还要再试一次', async () => {
        const err = new Error('网络异常')
        err.status = 500
        authApi.current.mockRejectedValue(err)
        const store = useUserStore()
        await store.load()
        expect(store.checked).toBe(false)
        authApi.current.mockResolvedValue({ success: true, message: 'ok', data: { id: 2, username: 'seller1', role: 'SELLER' } })
        await store.load()
        expect(store.isLogin).toBe(true)
    })

    it('登录时把 rememberMe 原样传给接口', async () => {
        authApi.login.mockResolvedValue({ success: true, message: 'ok', data: { id: 1, username: 'admin', role: 'ADMIN' } })
        const store = useUserStore()
        const form = { username: 'admin', password: 'secret', rememberMe: true }

        await store.login(form)

        expect(authApi.login).toHaveBeenCalledWith(form)
    })

    it('登录失败会清掉旧快照', async () => {
        const store = useUserStore()
        authApi.current.mockResolvedValue({ success: true, message: 'ok', data: { id: 1, username: 'admin', role: 'ADMIN' } })
        await store.load()
        expect(store.isLogin).toBe(true)

        authApi.login.mockRejectedValue(new Error('用户名或密码错误'))
        await expect(store.login({ username: 'admin', password: 'x' })).rejects.toThrow()
        expect(store.isLogin).toBe(false)
    })

    it('clear() 让后续 load 不再空转', async () => {
        const store = useUserStore()
        authApi.current.mockResolvedValue({ success: true, message: 'ok', data: { id: 1, username: 'admin', role: 'ADMIN' } })
        await store.load()
        store.clear()
        expect(store.loaded).toBe(false)
        expect(store.isLogin).toBe(false)
    })

    it('login() 返回合法资料时自动写入当前账号置顶的自己', async () => {
        const profile = {
            id: 9,
            username: 'login_self',
            role: 'PASSENGER',
            name: '登录本人',
            idCard: '44010019900101100X',
            phone: '13800138000'
        }
        authApi.login.mockResolvedValue({ success: true, message: 'ok', data: profile })
        const store = useUserStore()

        await store.login({ username: profile.username, password: '123456' })

        const list = loadPresets(presetOptionsFor(profile))
        expect(list).toHaveLength(1)
        expect(list[0]).toMatchObject({
            id: 'self',
            name: '登录本人',
            idCard: '44010019900101100X',
            category: SELF_CATEGORY
        })
    })

    it('load() 自动收录本人，删除自己后再次加载不会重复回插', async () => {
        const profile = {
            id: 10,
            username: 'load_self',
            role: 'PASSENGER',
            name: '加载本人',
            idCard: '44010019900101100X',
            phone: '13800138000'
        }
        authApi.current.mockResolvedValue({ success: true, message: 'ok', data: profile })
        const store = useUserStore()
        await store.load()
        expect(loadPresets(presetOptionsFor(profile))[0].name).toBe('加载本人')
        expect(deletePreset('self', presetOptionsFor(profile)).persisted).toBe(true)

        setActivePinia(createPinia())
        const nextStore = useUserStore()
        await nextStore.load()
        expect(loadPresets(presetOptionsFor(profile))).toEqual([])
    })
})
