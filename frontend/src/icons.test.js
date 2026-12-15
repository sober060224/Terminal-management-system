import mainSrc from './main.js?raw'
import layoutShellSrc from './layouts/LayoutShell.vue?raw'
import { afterEach, describe, expect, it } from 'vitest'
import { NAVIGATION } from './navigation'
import request from './api/request'
import {
    adminPortApi,
    adminRouteApi,
    adminRouteFareApi,
    adminScheduleApi,
    adminShipApi,
    orderApi,
    portApi,
    scheduleApi,
    sellerPortApi
} from './api'

describe('AUD-A3-001 图标白名单注册', () => {
    it('main.js 仅显式导入并注册 navigation.js 与 LayoutShell.vue 使用的 17 个图标', () => {
        expect(mainSrc).not.toMatch(/import\s+\*\s+as\s+\w+\s+from\s+['"]@element-plus\/icons-vue['"]/)

        const importMatch = mainSrc.match(/import\s*\{([^}]+)\}\s*from\s*['"]@element-plus\/icons-vue['"]/)
        expect(importMatch).not.toBeNull()
        const imported = importMatch[1].split(',').map(s => s.trim()).filter(Boolean).sort()

        const regMatch = mainSrc.match(/const\s+REGISTERED_ICONS\s*=\s*\{([^}]+)\}/)
        expect(regMatch).not.toBeNull()
        const registered = regMatch[1].split(',').map(s => s.trim()).filter(Boolean).sort()

        const shellIcons = [...layoutShellSrc.matchAll(/<el-icon[^>]*>\s*<([A-Z][A-Za-z0-9]*)\s*\/?>/g)]
            .map(match => match[1])
        expect(shellIcons.length).toBeGreaterThanOrEqual(2)

        const expected = [...new Set([
            ...Object.values(NAVIGATION).flat().map(item => item.icon),
            ...shellIcons
        ])].sort()

        expect(expected).toHaveLength(17)
        expect(imported).toEqual(expected)
        expect(registered).toEqual(expected)
    })
})

describe('AUD-A3-002 只读 GET API 透传 AbortSignal', () => {
    const originalAdapter = request.defaults.adapter

    afterEach(() => {
        request.defaults.adapter = originalAdapter
    })

    it('13 个目标只读接口均透传 signal 与原有 params', async () => {
        const seen = []
        request.defaults.adapter = async (config) => {
            seen.push({ url: config.url, params: config.params, signal: config.signal })
            return {
                data: { success: true, message: 'ok', data: [] },
                status: 200,
                statusText: 'OK',
                headers: {},
                config
            }
        }
        const controller = new AbortController()
        const { signal } = controller

        await scheduleApi.list({ signal })
        await scheduleApi.detail(5, { signal })
        await scheduleApi.seats(5, { signal })
        await orderApi.detail(42, { signal })
        await adminRouteApi.list({ page: 1, size: 10 }, { signal })
        await adminRouteApi.detail(7, { signal })
        await adminShipApi.list({ page: 2, size: 20 }, { signal })
        await adminScheduleApi.list({ page: 1, size: 10, status: '售票中' }, { signal })
        await adminPortApi.idleShips({ port: '广州港' }, { signal })
        await sellerPortApi.liveMap({ port: '广州港' }, { signal })
        await portApi.liveMap({ port: '广州港' }, { signal })
        await adminRouteFareApi.list({ page: 1, size: 10 }, { signal })
        await adminRouteFareApi.lookup(1, { signal })

        expect(seen).toHaveLength(13)
        for (const item of seen) {
            expect(item.signal).toBe(signal)
        }
        expect(seen[4].params).toEqual({ page: 1, size: 10 })
        expect(seen[6].params).toEqual({ page: 2, size: 20 })
        expect(seen[7].params).toEqual({ page: 1, size: 10, status: '售票中' })
        expect(seen[8].params).toEqual({ port: '广州港' })
        expect(seen[11].params).toEqual({ page: 1, size: 10 })
    })
})
