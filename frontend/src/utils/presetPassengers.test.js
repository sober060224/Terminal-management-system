import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
    addPreset,
    applyPresetFill,
    checksumOf,
    createIdCardRules,
    createPhoneRules,
    DEFAULT_PRESETS,
    deletePreset,
    filterPresets,
    isValidIdCard,
    loadPresets,
    normalizeIdCard,
    normalizePhone,
    resetPresets,
    STORAGE_KEY,
    updatePreset,
    validatePreset
} from './presetPassengers'

// jsdom 的 window.localStorage 是原型链上的 accessor，vi.spyOn(window.localStorage, 'setItem')
// 打不上补丁（setItem 不在实例上），mockImplementation 不会生效。用整个替换 window.localStorage
// 的方式才能真的让写入抛错。
function withFailingStorage(fn) {
    const original = Object.getOwnPropertyDescriptor(window, 'localStorage')
    Object.defineProperty(window, 'localStorage', {
        configurable: true,
        writable: true,
        value: {
            getItem: () => null,
            setItem: () => { throw new Error('quota exceeded') },
            removeItem: () => {},
            clear: () => {}
        }
    })
    try {
        return fn()
    } finally {
        if (original) Object.defineProperty(window, 'localStorage', original)
    }
}

// 用默认数据里的身份证号当合法样本，避免在测试里手写容易抄错的号码
const VALID_ID = DEFAULT_PRESETS[0].idCard
const OTHER_ID = DEFAULT_PRESETS[1].idCard
const VALID_PHONE = DEFAULT_PRESETS[0].phone

function blankRow() {
    return { passengerName: '', idCard: '', phone: '' }
}

function idWithChecksum(body17) {
    return body17 + checksumOf(body17)
}

function ruleError(rule, value) {
    let error
    rule.validator({}, value, next => { error = next })
    return error
}

describe('presetPassengers store', () => {
    beforeEach(() => {
        window.localStorage.clear()
    })

    it('storage 为空时回落到 8 位默认常用乘客', () => {
        const list = loadPresets()
        expect(list.length).toBe(8)
        expect(list.map(p => p.id)).toEqual(DEFAULT_PRESETS.map(p => p.id))
        expect(list.every(p => p.name && p.idCard && p.phone)).toBe(true)
        expect(list.every(p => isValidIdCard(p.idCard))).toBe(true)
    })

    it('storage 内容损坏时回落到默认乘客、不抛错，并把默认值写回去', () => {
        window.localStorage.setItem(STORAGE_KEY, '{ not json')
        expect(() => loadPresets()).not.toThrow()
        expect(loadPresets().length).toBe(8)
        // 坏数据被修好：之后即使只读 storage 也是完整的 8 人
        const repaired = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        expect(repaired.v).toBe(2)
        expect(repaired.list.length).toBe(8)
    })

    it('结构不对（不是数组也不是带版本的对象）时回落默认并修好', () => {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ hello: 'world' }))
        expect(loadPresets().length).toBe(8)
        expect(JSON.parse(window.localStorage.getItem(STORAGE_KEY)).list.length).toBe(8)
    })

    it('版本号不对时回落默认并按新版本写回', () => {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ v: 99, list: [{ id: 'x', name: '未来', idCard: VALID_ID, phone: VALID_PHONE }] }))
        expect(loadPresets().length).toBe(8)
        expect(JSON.parse(window.localStorage.getItem(STORAGE_KEY)).v).toBe(2)
    })

    it('c6298a3 起的旧结构（不带版本的纯数组）照常读出，不把本机已有乘客清掉', () => {
        window.localStorage.setItem(
            STORAGE_KEY,
            JSON.stringify([{ id: 'old-1', name: '旧乘客', idCard: VALID_ID, phone: VALID_PHONE }])
        )
        const list = loadPresets()
        expect(list.length).toBe(1)
        expect(list[0].name).toBe('旧乘客')
        // 读旧结构不改写 storage：只有坏数据才修
        expect(Array.isArray(JSON.parse(window.localStorage.getItem(STORAGE_KEY)))).toBe(true)
    })

    it('用户自己删光（空数组）时保持为空，不塞回默认', () => {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ v: 2, list: [] }))
        expect(loadPresets().length).toBe(0)
    })

    it('有数据但一条都不合法时按坏数据回落默认', () => {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ v: 2, list: [{ nope: 1 }, 'junk'] }))
        expect(loadPresets().length).toBe(8)
        expect(JSON.parse(window.localStorage.getItem(STORAGE_KEY)).list.length).toBe(8)
    })

    it('合法记录里夹着坏条目时只丢掉坏的那条', () => {
        window.localStorage.setItem(
            STORAGE_KEY,
            JSON.stringify({ v: 2, list: [{ id: 'keep', name: '留着', idCard: VALID_ID, phone: VALID_PHONE }, { id: 7 }] })
        )
        const list = loadPresets()
        expect(list.length).toBe(1)
        expect(list[0].id).toBe('keep')
    })

    it('新增后立即落盘，刷新页面仍在', () => {
        expect(addPreset({ name: '测试甲', idCard: VALID_ID, phone: VALID_PHONE }).persisted).toBe(true)
        const stored = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        expect(stored.v).toBe(2)
        expect(stored.list.length).toBe(9)
        expect(loadPresets().some(p => p.name === '测试甲')).toBe(true)
    })

    it('编辑后立即落盘', () => {
        const added = addPreset({ name: '测试乙', idCard: VALID_ID, phone: VALID_PHONE })
        const updated = updatePreset(added.item.id, { name: '测试乙改', idCard: VALID_ID, phone: DEFAULT_PRESETS[1].phone })
        expect(updated).toEqual({ ok: true, persisted: true })
        const { list: stored } = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        const row = stored.find(p => p.id === added.item.id)
        expect(row.name).toBe('测试乙改')
        expect(row.phone).toBe(DEFAULT_PRESETS[1].phone)
    })

    it('删除后立即落盘', () => {
        const added = addPreset({ name: '测试丙', idCard: VALID_ID, phone: VALID_PHONE })
        expect(deletePreset(added.item.id)).toEqual({ ok: true, persisted: true })
        const { list: stored } = JSON.parse(window.localStorage.getItem(STORAGE_KEY))
        expect(stored.some(p => p.id === added.item.id)).toBe(false)
        expect(loadPresets().length).toBe(8)
    })

    it('恢复默认会覆盖自定义条目', () => {
        addPreset({ name: '测试丁', idCard: VALID_ID, phone: VALID_PHONE })
        resetPresets()
        const list = loadPresets()
        expect(list.length).toBe(8)
        expect(list.some(p => p.name === '测试丁')).toBe(false)
    })

    it('校验位错误的身份证号不能保存', () => {
        const wrongCheckDigit = VALID_ID.slice(0, 17) + (VALID_ID[17] === '8' ? '7' : '8')
        const bad = validatePreset({ name: '校验错', idCard: wrongCheckDigit, phone: VALID_PHONE })
        expect(bad.error).toBeTruthy()
        expect(bad.value).toBeUndefined()
    })

    it('校验位正确的身份证号可以保存，末位小写 x 会转成大写', () => {
        const body = '31010119920307881'
        const x = checksumOf(body)
        const id = body + x.toLowerCase()
        const ok = validatePreset({ name: '校验对', idCard: id, phone: VALID_PHONE })
        expect(ok.error).toBeUndefined()
        expect(ok.value.idCard).toBe(body + x)
    })

    it('标准化手机号与身份证号', () => {
        expect(normalizePhone(' 13800138000 ')).toBe('13800138000')
        expect(normalizePhone(null)).toBe('')
        expect(normalizeIdCard(' 44010019900101100x ')).toBe('44010019900101100X')
        expect(normalizeIdCard(undefined)).toBe('')
    })

    it('校验身份证出生日期并允许闰年', () => {
        expect(isValidIdCard(idWithChecksum('44010020000229001'))).toBe(true)
        expect(isValidIdCard(idWithChecksum('44010020010229001'))).toBe(false)
        expect(isValidIdCard(idWithChecksum('44010019900230001'))).toBe(false)
        expect(isValidIdCard(idWithChecksum('44010019901301001'))).toBe(false)
    })

    it('拒绝明天的出生日期', () => {
        const tomorrow = new Date()
        tomorrow.setDate(tomorrow.getDate() + 1)
        const yyyy = String(tomorrow.getFullYear())
        const mm = String(tomorrow.getMonth() + 1).padStart(2, '0')
        const dd = String(tomorrow.getDate()).padStart(2, '0')
        expect(isValidIdCard(idWithChecksum('440100' + yyyy + mm + dd + '001'))).toBe(false)
    })

    it('共享手机号与身份证校验规则回调', () => {
        const phoneRule = createPhoneRules()[1]
        expect(ruleError(phoneRule, ' 13800138000 ')).toBeUndefined()
        expect(ruleError(phoneRule, '12012345678').message)
            .toBe('手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9')

        const idCardRule = createIdCardRules()[1]
        expect(ruleError(idCardRule, ' 44010019900101100x ')).toBeUndefined()
        expect(ruleError(idCardRule, '440101199001011234').message)
            .toBe('身份证号格式不正确，请核对前 17 位与校验位')
    })

    it('重复的身份证号不能保存', () => {
        const result = validatePreset(
            { name: '重复', idCard: VALID_ID, phone: VALID_PHONE },
            [{ id: 'x', name: '已有', idCard: VALID_ID, phone: VALID_PHONE }]
        )
        expect(result.error).toContain('已在常用乘客中')
    })

    it('姓名为空、手机号不合法都会被点名拒绝', () => {
        expect(validatePreset({ name: '  ', idCard: VALID_ID, phone: VALID_PHONE }).error).toContain('姓名')
        expect(validatePreset({ name: '甲', idCard: VALID_ID, phone: '11111111111' }).error).toContain('手机号')
    })

    it('按姓名或身份证号搜索', () => {
        const list = loadPresets()
        const name = list[0].name
        expect(filterPresets(name, list).some(p => p.name === name)).toBe(true)
        expect(filterPresets(list[0].idCard, list).length).toBe(1)
        expect(filterPresets('', list).length).toBe(list.length)
        expect(filterPresets('不存在的乘客', list).length).toBe(0)
    })
})

describe('applyPresetFill 填充规则', () => {
    it('只填第一条姓名、身份证号、手机号全空的行', () => {
        const preset = DEFAULT_PRESETS[0]
        const rows = [
            { passengerName: '已填', idCard: OTHER_ID, phone: VALID_PHONE },
            blankRow(),
            blankRow()
        ]
        const result = applyPresetFill(rows, preset)
        expect(result.ok).toBe(true)
        expect(rows[1].passengerName).toBe(preset.name)
        expect(rows[1].idCard).toBe(preset.idCard)
        expect(rows[2].passengerName).toBe('')
    })

    it('没有全空行时提示先添加乘客行，且不改动任何行', () => {
        const rows = [{ passengerName: '已填', idCard: OTHER_ID, phone: VALID_PHONE }]
        const result = applyPresetFill(rows, DEFAULT_PRESETS[0])
        expect(result.ok).toBe(false)
        expect(result.message).toBe('请先点击上方座位添加乘客行')
        expect(rows[0].passengerName).toBe('已填')
    })

    it('身份证号已被其他行占用时提示且不填', () => {
        const preset = DEFAULT_PRESETS[0]
        const rows = [
            { passengerName: '别人', idCard: preset.idCard, phone: VALID_PHONE },
            blankRow()
        ]
        const result = applyPresetFill(rows, preset)
        expect(result.ok).toBe(false)
        expect(result.message).toContain('已填入其他座位')
        expect(rows[1].passengerName).toBe('')
    })
})


describe('storage 不可用', () => {
    beforeEach(() => {
        window.localStorage.clear()
        resetPresets() // 清掉上一条用例可能留下的内存副本
    })

    it('写不进 storage 时在内存里照常增删，读到的也是最新结果', () => {
        withFailingStorage(() => {
            const added = addPreset({ name: '离线甲', idCard: VALID_ID, phone: VALID_PHONE })
            expect(added.item.id).toBeTruthy()
            expect(loadPresets().some(p => p.name === '离线甲')).toBe(true)
            deletePreset(added.item.id)
            expect(loadPresets().some(p => p.name === '离线甲')).toBe(false)
        })
        resetPresets()
        expect(loadPresets().length).toBe(8)
    })

    it('写不进 storage 时四个写操作都报告 persisted=false，页面才能给 warning', () => {
        withFailingStorage(() => {
            expect(addPreset({ name: '离线乙', idCard: VALID_ID, phone: VALID_PHONE }).persisted).toBe(false)

            const first = loadPresets()[0]
            expect(updatePreset(first.id, { name: '离线丙', idCard: first.idCard, phone: first.phone }).persisted).toBe(false)
            expect(deletePreset(first.id).persisted).toBe(false)
            expect(resetPresets().persisted).toBe(false)
        })
        resetPresets()
    })

    it('storage 可用时四个写操作都报告 persisted=true', () => {
        window.localStorage.clear()
        const added = addPreset({ name: '在线甲', idCard: VALID_ID, phone: VALID_PHONE })
        expect(added.persisted).toBe(true)
        expect(updatePreset(added.item.id, { name: '在线甲改', idCard: VALID_ID, phone: VALID_PHONE }).persisted).toBe(true)
        expect(deletePreset(added.item.id).persisted).toBe(true)
        expect(resetPresets().persisted).toBe(true)
    })

    it('按不存在的 id 更新/删除返回 ok=false，不会误报成功', () => {
        window.localStorage.clear()
        expect(updatePreset('no-such-id', { name: 'x', idCard: VALID_ID, phone: VALID_PHONE }))
            .toEqual({ ok: false, persisted: false })
        expect(deletePreset('no-such-id')).toEqual({ ok: false, persisted: false })
    })
})

describe('applyPresetFill 防御', () => {
    it('idCard 缺失的行不会抛 TypeError', () => {
        const preset = DEFAULT_PRESETS[0]
        const rows = [
            { passengerName: '别人' },           // 没有 idCard 字段
            { passengerName: '', idCard: '', phone: '' }
        ]
        expect(() => applyPresetFill(rows, preset)).not.toThrow()
        expect(rows[1].passengerName).toBe(preset.name)
    })

    it('只含空白的行也算空行', () => {
        const preset = DEFAULT_PRESETS[0]
        const rows = [{ passengerName: '   ', idCard: '  ', phone: ' ' }]
        const result = applyPresetFill(rows, preset)
        expect(result.ok).toBe(true)
        expect(rows[0].passengerName).toBe(preset.name)
    })
})
