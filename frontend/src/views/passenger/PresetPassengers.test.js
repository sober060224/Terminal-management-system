import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useUserStore } from '../../store/user'
import {
    addPreset,
    DEFAULT_PRESETS,
    ensureSelfPreset,
    loadPresets,
    presetOptionsFor
} from '../../utils/presetPassengers'
import PresetPassengers from './PresetPassengers.vue'

const PASSENGER = {
    username: 'reset-page-passenger',
    role: 'PASSENGER',
    name: '当前乘客',
    idCard: '44010019900101100X',
    phone: '13800138000'
}
const ADMIN = {
    ...PASSENGER,
    username: 'reset-page-admin',
    role: 'ADMIN'
}

function mountPage(profile) {
    const pinia = createPinia()
    setActivePinia(pinia)
    useUserStore().profile = profile
    return mount(PresetPassengers, {
        global: { plugins: [ElementPlus, pinia] }
    })
}

function findButton(wrapper, text) {
    return wrapper.findAll('button').find(button => button.text().trim() === text)
}

describe('PresetPassengers 恢复默认', () => {
    let confirmSpy

    beforeEach(() => {
        window.localStorage.clear()
        vi.clearAllMocks()
        confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm')
        vi.spyOn(ElMessage, 'success').mockImplementation(() => {})
        vi.spyOn(ElMessage, 'warning').mockImplementation(() => {})
    })

    afterEach(() => {
        vi.restoreAllMocks()
    })

    it('乘客确认文案不含默认人数，确认后立即仅保留本人一条', async () => {
        const options = presetOptionsFor(PASSENGER)
        ensureSelfPreset(PASSENGER)
        addPreset({
            name: '自定义家人',
            idCard: DEFAULT_PRESETS[0].idCard,
            phone: DEFAULT_PRESETS[0].phone,
            category: '家人'
        }, options)
        const wrapper = mountPage(PASSENGER)
        await flushPromises()
        expect(wrapper.findAll('tbody tr')).toHaveLength(2)

        const button = findButton(wrapper, '恢复默认')
        expect(button).toBeTruthy()
        await button.trigger('click')
        await flushPromises()
        await nextTick()

        expect(confirmSpy).toHaveBeenCalledTimes(1)
        expect(confirmSpy.mock.calls[0][0]).toBe(
            '确认恢复默认吗？将清空自定义条目并仅保留本人信息。'
        )
        expect(confirmSpy.mock.calls[0][0]).not.toContain('8 位')
        const list = loadPresets(options)
        expect(list).toHaveLength(1)
        expect(list[0]).toMatchObject({
            id: 'self',
            name: PASSENGER.name,
            category: '自己'
        })
        const rows = wrapper.findAll('tbody tr')
        expect(rows).toHaveLength(1)
        expect(rows[0].text()).toContain(PASSENGER.name)
        expect(rows[0].text()).toContain('自己')
    })

    it('管理员确认文案含默认人数，确认后立即恢复默认八人并置顶本人', async () => {
        ensureSelfPreset(ADMIN)
        const wrapper = mountPage(ADMIN)
        await flushPromises()

        const button = findButton(wrapper, '恢复默认')
        expect(button).toBeTruthy()
        await button.trigger('click')
        await flushPromises()
        await nextTick()

        expect(confirmSpy).toHaveBeenCalledTimes(1)
        expect(confirmSpy.mock.calls[0][0]).toBe(
            '确认恢复为默认的 8 位常用乘客并保留本人信息吗？当前自定义条目会被覆盖。'
        )
        const list = loadPresets(presetOptionsFor(ADMIN))
        expect(list).toHaveLength(9)
        expect(list[0]).toMatchObject({
            id: 'self',
            name: ADMIN.name,
            category: '自己'
        })
        expect(list.slice(1).map(p => p.id)).toEqual(DEFAULT_PRESETS.map(p => p.id))
        const rows = wrapper.findAll('tbody tr')
        expect(rows).toHaveLength(9)
        expect(rows[0].text()).toContain(ADMIN.name)
        expect(rows[0].text()).toContain('自己')
    })
})
