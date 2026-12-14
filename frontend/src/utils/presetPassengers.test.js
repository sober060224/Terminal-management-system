import { beforeEach, describe, expect, it } from 'vitest'
import {
    addPreset,
    applyPresetFill,
    canBeSelfPreset,
    checksumOf,
    createIdCardRules,
    createPhoneRules,
    DEFAULT_CATEGORY,
    DEFAULT_PRESETS,
    deletePreset,
    ensureSelfPreset,
    filterPresets,
    groupPresets,
    isValidIdCard,
    loadPresets,
    maskIdCard,
    normalizeCategory,
    normalizeIdCard,
    normalizePhone,
    PRESET_CATEGORIES,
    presetOptionsFor,
    resetPresets,
    SELF_CATEGORY,
    sortPresets,
    STORAGE_KEY,
    storageKeyFor,
    syncSelfPreset,
    updatePreset,
    validatePreset
} from './presetPassengers'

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

const VALID_ID = DEFAULT_PRESETS[0].idCard
const OTHER_ID = DEFAULT_PRESETS[1].idCard
const VALID_PHONE = DEFAULT_PRESETS[0].phone
const VALID_USER = {
    username: 'self-owner',
    role: 'PASSENGER',
    name: '本人甲',
    idCard: '44010019900101100x',
    phone: '13800138000'
}

function makeUser(overrides = {}) {
    return { ...VALID_USER, ...overrides }
}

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

function seedV3(list, selfDismissed = false, options = {}) {
    window.localStorage.setItem(
        storageKeyFor(options.owner),
        JSON.stringify({ v: 3, selfDismissed, list })
    )
}

function readV3(options = {}) {
    return JSON.parse(window.localStorage.getItem(storageKeyFor(options.owner)))
}

describe('基础工具与分类', () => {
    it('提供固定分类与缺省回落', () => {
        expect(PRESET_CATEGORIES).toEqual(['自己', '家人', '朋友', '其他'])
        expect(SELF_CATEGORY).toBe('自己')
        expect(DEFAULT_CATEGORY).toBe('其他')
        expect(normalizeCategory('家人')).toBe('家人')
        expect(normalizeCategory('同事')).toBe('其他')
        expect(normalizeCategory(undefined, '家人')).toBe('家人')
    })

    it('按固定分类顺序返回新数组并保持同组顺序', () => {
        const source = [
            { id: 'o1', category: '其他' },
            { id: 'f1', category: '朋友' },
            { id: 'h1', category: '家人' },
            { id: 's1', category: '自己' },
            { id: 'h2', category: '家人' },
            { id: 'o2' }
        ]
        const sorted = sortPresets(source)
        expect(sorted.map(p => p.id)).toEqual(['s1', 'h1', 'h2', 'f1', 'o1', 'o2'])
        expect(sorted).not.toBe(source)
        expect(source.map(p => p.id)).toEqual(['o1', 'f1', 'h1', 's1', 'h2', 'o2'])
    })

    it('脱敏身份证并保留末位大写到展示串', () => {
        expect(maskIdCard(' 44010019900101100x ')).toBe('4401**********100X')
        expect(maskIdCard(' abc ')).toBe('ABC')
    })

    it('按账号生成稳定存储键与选项', () => {
        expect(storageKeyFor(' Alice ')).toBe('ferry.presetPassengers.v3:alice')
        expect(storageKeyFor('alice')).toBe(storageKeyFor(' ALICE '))
        expect(storageKeyFor()).toBe('ferry.presetPassengers.v3:__default__')
        expect(storageKeyFor('   ')).toBe('ferry.presetPassengers.v3:__default__')
        expect(presetOptionsFor({ username: 'alice', role: 'PASSENGER' })).toEqual({
            owner: 'alice',
            defaultEmpty: true
        })
        expect(presetOptionsFor({ username: 'admin', role: 'ADMIN' })).toEqual({
            owner: 'admin',
            defaultEmpty: false
        })
        expect(presetOptionsFor(null)).toEqual({ owner: undefined, defaultEmpty: false })
    })

    it('本人建档要求用户名、姓名、合法身份证与手机号同时存在', () => {
        expect(canBeSelfPreset(VALID_USER)).toBe(true)
        expect(canBeSelfPreset({ ...VALID_USER, username: '  ' })).toBe(false)
        expect(canBeSelfPreset({ ...VALID_USER, name: '' })).toBe(false)
        expect(canBeSelfPreset({ ...VALID_USER, idCard: 'bad' })).toBe(false)
        expect(canBeSelfPreset({ ...VALID_USER, phone: '12012345678' })).toBe(false)
    })
})

describe('校验规则', () => {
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

    it('校验位错误的身份证号不能保存，小写 x 可转成大写', () => {
        const wrongCheckDigit = VALID_ID.slice(0, 17) + (VALID_ID[17] === '8' ? '7' : '8')
        const bad = validatePreset({ name: '校验错', idCard: wrongCheckDigit, phone: VALID_PHONE })
        expect(bad.error).toBe('身份证号格式不正确，请核对前 17 位、出生日期与校验位')
        expect(bad.value).toBeUndefined()

        const body = '31010119920307881'
        const x = checksumOf(body)
        const id = body + x.toLowerCase()
        const ok = validatePreset({ name: '校验对', idCard: id, phone: VALID_PHONE })
        expect(ok.error).toBeUndefined()
        expect(ok.value.idCard).toBe(body + x)
    })

    it('校验关系分类、缺省分类与唯一自己约束', () => {
        const base = { name: '乘客甲', idCard: VALID_ID, phone: VALID_PHONE }
        expect(validatePreset(base).value.category).toBe(DEFAULT_CATEGORY)
        expect(validatePreset({ ...base, category: '' }).value.category).toBe(DEFAULT_CATEGORY)
        expect(validatePreset({ ...base, category: '同事' }).error)
            .toBe('请选择有效的关系分类')

        const existing = [
            { id: 'self', name: '本人', idCard: OTHER_ID, phone: VALID_PHONE, category: SELF_CATEGORY }
        ]
        expect(validatePreset({ ...base, category: SELF_CATEGORY }, existing).error)
            .toBe('已有标记为「自己」的乘客，请先修改原条目分类')
        expect(validatePreset({ ...base, category: '家人' }, existing).value.category)
            .toBe('家人')
    })

    it('共享手机号与身份证校验规则回调，空值交给 required 规则', () => {
        const phoneRule = createPhoneRules()[1]
        expect(ruleError(phoneRule, '')).toBeUndefined()
        expect(ruleError(phoneRule, '   ')).toBeUndefined()
        expect(ruleError(phoneRule, ' 13800138000 ')).toBeUndefined()
        expect(ruleError(phoneRule, '12012345678').message)
            .toBe('手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9')

        const idCardRule = createIdCardRules()[1]
        expect(ruleError(idCardRule, '')).toBeUndefined()
        expect(ruleError(idCardRule, '   ')).toBeUndefined()
        expect(ruleError(idCardRule, ' 44010019900101100x ')).toBeUndefined()
        expect(ruleError(idCardRule, '440101199001011234').message)
            .toBe('身份证号格式不正确，请核对前 17 位、出生日期与校验位')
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
})

describe('账号隔离存储与旧版迁移', () => {
    beforeEach(() => {
        window.localStorage.clear()
    })

    it('storage 为空时回落到 8 位默认常用乘客', () => {
        const list = loadPresets()
        expect(list.length).toBe(8)
        expect(list.map(p => p.id)).toEqual(DEFAULT_PRESETS.map(p => p.id))
        expect(list.every(p => p.category === DEFAULT_CATEGORY)).toBe(true)
        expect(list.every(p => isValidIdCard(p.idCard))).toBe(true)
        expect(window.localStorage.getItem(storageKeyFor())).toBeNull()
    })

    it('v3 内容损坏时回落到默认乘客、不抛错，并把默认值写回 v3', () => {
        window.localStorage.setItem(storageKeyFor(), '{ not json')
        expect(() => loadPresets()).not.toThrow()
        expect(loadPresets().length).toBe(8)
        const repaired = readV3()
        expect(repaired.v).toBe(3)
        expect(repaired.selfDismissed).toBe(false)
        expect(repaired.list.length).toBe(8)
    })

    it('v3 结构不对时回落默认并修好', () => {
        window.localStorage.setItem(storageKeyFor(), JSON.stringify({ hello: 'world' }))
        expect(loadPresets().length).toBe(8)
        expect(readV3().list.length).toBe(8)
    })

    it('v3 版本号不对时回落默认并按当前版本写回', () => {
        seedV3([{ id: 'x', name: '未来', idCard: VALID_ID, phone: VALID_PHONE, category: '其他' }])
        const raw = JSON.parse(window.localStorage.getItem(storageKeyFor()))
        raw.v = 99
        window.localStorage.setItem(storageKeyFor(), JSON.stringify(raw))
        expect(loadPresets().length).toBe(8)
        expect(readV3().v).toBe(3)
    })

    it('旧版纯数组只读迁移且不改写或删除旧键', () => {
        const raw = JSON.stringify([
            { id: 'old-1', name: '旧乘客', idCard: VALID_USER.idCard, phone: ' 13800138000 ' }
        ])
        window.localStorage.setItem(STORAGE_KEY, raw)
        const list = loadPresets()
        expect(list).toHaveLength(1)
        expect(list[0].name).toBe('旧乘客')
        expect(list[0].idCard).toBe('44010019900101100X')
        expect(list[0].phone).toBe('13800138000')
        expect(list[0].category).toBe(DEFAULT_CATEGORY)
        expect(window.localStorage.getItem(STORAGE_KEY)).toBe(raw)
        expect(window.localStorage.getItem(storageKeyFor())).toBeNull()
    })

    it('旧版 v2 对象只读迁移，后续写入落到 v3 而旧键保持原样', () => {
        const raw = JSON.stringify({
            v: 2,
            list: [
                { id: 'old-2', name: '旧版乙', idCard: OTHER_ID, phone: VALID_PHONE },
                { id: 'old-1', name: '旧版甲', idCard: VALID_ID, phone: VALID_PHONE }
            ]
        })
        window.localStorage.setItem(STORAGE_KEY, raw)
        const migrated = loadPresets()
        expect(migrated.map(p => p.id)).toEqual(['old-2', 'old-1'])
        expect(migrated.every(p => p.category === DEFAULT_CATEGORY)).toBe(true)
        expect(window.localStorage.getItem(storageKeyFor())).toBeNull()

        addPreset({ name: '新版丙', idCard: VALID_USER.idCard, phone: VALID_PHONE, category: '家人' })
        expect(readV3().v).toBe(3)
        expect(readV3().list.some(p => p.name === '新版丙')).toBe(true)
        expect(window.localStorage.getItem(STORAGE_KEY)).toBe(raw)
    })

    it('用户自己删光（空数组）时保持为空，不塞回默认', () => {
        seedV3([], false)
        expect(loadPresets()).toEqual([])
    })

    it('有数据但一条都不合法时按坏数据回落默认', () => {
        seedV3([{ nope: 1 }, 'junk'])
        expect(loadPresets().length).toBe(8)
        expect(readV3().list.length).toBe(8)
    })

    it('规整脏数据、唯一自己并排序，同时丢掉不合法条目', () => {
        seedV3([
            { id: 'other', name: '其他甲', idCard: VALID_ID, phone: ' 13800138000 ', category: '其他' },
            { id: 'self-1', name: '本人', idCard: VALID_USER.idCard, phone: '13800138000', category: '自己' },
            { id: 'self-2', name: '重复自己', idCard: OTHER_ID, phone: '13800138002', category: '自己' },
            { id: 'friend', name: '朋友甲', idCard: DEFAULT_PRESETS[2].idCard, phone: '13700137003', category: '朋友' },
            { id: 'bad', name: '坏条目' }
        ])
        const list = loadPresets()
        expect(list.map(p => p.id)).toEqual(['self-1', 'friend', 'other', 'self-2'])
        expect(list.find(p => p.id === 'self-1').idCard).toBe('44010019900101100X')
        expect(list.find(p => p.id === 'self-2').category).toBe(DEFAULT_CATEGORY)
        expect(list.find(p => p.id === 'other').phone).toBe('13800138000')
    })

    it('新增、编辑、删除与恢复默认都写到当前账号的 v3', () => {
        const added = addPreset({
            name: '测试甲',
            idCard: VALID_USER.idCard,
            phone: ' 13800138000 ',
            category: '家人'
        })
        expect(added.persisted).toBe(true)
        expect(added.item.category).toBe('家人')
        expect(added.item.idCard).toBe('44010019900101100X')
        expect(readV3().v).toBe(3)
        expect(readV3().list[0].id).toBe(added.item.id)

        expect(updatePreset(added.item.id, {
            name: '测试甲改',
            idCard: added.item.idCard,
            phone: DEFAULT_PRESETS[1].phone,
            category: '自己'
        })).toEqual({ ok: true, persisted: true })
        expect(readV3().list[0].name).toBe('测试甲改')
        expect(readV3().list[0].category).toBe('自己')

        expect(deletePreset(added.item.id)).toEqual({ ok: true, persisted: true })
        expect(readV3().list.some(p => p.id === added.item.id)).toBe(false)

        const reset = resetPresets()
        expect(reset.ok).toBe(true)
        expect(reset.persisted).toBe(true)
        expect(reset.list.length).toBe(8)
        expect(readV3().list.length).toBe(8)
    })

    it('按账号隔离读写，用户名大小写与首尾空格归一到同一键', () => {
        const alice = addPreset(
            { name: 'Alice 家人', idCard: VALID_ID, phone: VALID_PHONE, category: '家人' },
            { owner: 'Alice ', defaultEmpty: true }
        )
        expect(alice.persisted).toBe(true)
        expect(loadPresets({ owner: ' alice ', defaultEmpty: true }).map(p => p.name))
            .toEqual(['Alice 家人'])
        expect(loadPresets({ owner: 'bob', defaultEmpty: true })).toEqual([])
        expect(loadPresets({ owner: 'visitor', defaultEmpty: true })).toEqual([])
        expect(window.localStorage.getItem(storageKeyFor('alice'))).not.toBeNull()
        expect(window.localStorage.getItem(storageKeyFor('bob'))).toBeNull()
        expect(storageKeyFor('Alice ')).toBe(storageKeyFor('alice'))
    })

    it('按不存在的 id 更新/删除返回 ok=false，不会误报成功', () => {
        expect(updatePreset('no-such-id', { name: 'x', idCard: VALID_ID, phone: VALID_PHONE }))
            .toEqual({ ok: false, persisted: false })
        expect(deletePreset('no-such-id')).toEqual({ ok: false, persisted: false })
    })
})

describe('本人自动收录与资料同步', () => {
    beforeEach(() => {
        window.localStorage.clear()
    })

    it('资料不完整时静默跳过且不创建存储', () => {
        const user = makeUser({ username: 'ensure-invalid', name: '  ' })
        expect(ensureSelfPreset(user)).toEqual({ ok: true, action: 'skipped', persisted: true })
        expect(syncSelfPreset(user)).toEqual({ ok: true, action: 'skipped', persisted: true })
        expect(window.localStorage.getItem(storageKeyFor(user.username))).toBeNull()
    })

    it('乘客仅初始化本人一条，重复调用无变化时跳过', () => {
        const user = makeUser({ username: 'ensure-passenger' })
        expect(ensureSelfPreset(user)).toEqual({ ok: true, action: 'created', persisted: true })
        const list = loadPresets(presetOptionsFor(user))
        expect(list).toHaveLength(1)
        expect(list[0].id).toBe('self')
        expect(list[0].category).toBe(SELF_CATEGORY)
        expect(list[0].idCard).toBe('44010019900101100X')
        expect(ensureSelfPreset(user)).toEqual({ ok: true, action: 'skipped', persisted: true })
    })

    it('管理端保留默认 8 人并把本人置顶', () => {
        const user = makeUser({ username: 'ensure-admin', role: 'ADMIN' })
        expect(ensureSelfPreset(user)).toEqual({ ok: true, action: 'created', persisted: true })
        const list = loadPresets(presetOptionsFor(user))
        expect(list).toHaveLength(9)
        expect(list[0].id).toBe('self')
        expect(list.slice(1).map(p => p.id)).toEqual(DEFAULT_PRESETS.map(p => p.id))
    })

    it('乘客重置清空自定义条目并清除 selfDismissed，紧接收录本人后仅剩一条', () => {
        const user = makeUser({ username: 'reset-passenger' })
        const options = presetOptionsFor(user)
        expect(ensureSelfPreset(user).action).toBe('created')
        expect(addPreset({
            name: '家人甲',
            idCard: VALID_ID,
            phone: VALID_PHONE,
            category: '家人'
        }, options).persisted).toBe(true)
        expect(deletePreset('self', options).persisted).toBe(true)
        expect(readV3(options).selfDismissed).toBe(true)
        expect(readV3(options).list).toHaveLength(1)

        expect(resetPresets(options)).toEqual({ ok: true, list: [], persisted: true })
        expect(readV3(options)).toEqual({ v: 3, selfDismissed: false, list: [] })
        expect(loadPresets(options)).toEqual([])

        expect(ensureSelfPreset(user)).toEqual({ ok: true, action: 'created', persisted: true })
        const list = loadPresets(options)
        expect(list).toHaveLength(1)
        expect(list[0]).toMatchObject({
            id: 'self',
            name: '本人甲',
            idCard: '44010019900101100X',
            category: SELF_CATEGORY
        })
    })

    it('管理端重置回默认 8 条并置顶本人', () => {
        const user = makeUser({ username: 'reset-admin', role: 'ADMIN' })
        const options = presetOptionsFor(user)
        expect(ensureSelfPreset(user).action).toBe('created')
        expect(resetPresets(options).list).toEqual(DEFAULT_PRESETS)
        expect(readV3(options).selfDismissed).toBe(false)
        expect(ensureSelfPreset(user).action).toBe('created')

        const list = loadPresets(options)
        expect(list).toHaveLength(9)
        expect(list[0]).toMatchObject({
            id: 'self',
            name: '本人甲',
            idCard: '44010019900101100X',
            category: SELF_CATEGORY
        })
        expect(list.slice(1).map(p => p.id)).toEqual(DEFAULT_PRESETS.map(p => p.id))
    })

    it('同身份证提升为自己，并按 syncFields 决定是否覆盖姓名与手机号', () => {
        const base = DEFAULT_PRESETS[0]
        const user = makeUser({
            username: 'ensure-promote',
            role: 'ADMIN',
            name: '新姓名',
            idCard: base.idCard,
            phone: '13900139000'
        })
        expect(ensureSelfPreset(user)).toEqual({ ok: true, action: 'updated', persisted: true })
        let row = loadPresets(presetOptionsFor(user)).find(p => p.id === base.id)
        expect(row.category).toBe(SELF_CATEGORY)
        expect(row.name).toBe(base.name)
        expect(row.phone).toBe(base.phone)

        expect(ensureSelfPreset(user, { syncFields: true }))
            .toEqual({ ok: true, action: 'updated', persisted: true })
        row = loadPresets(presetOptionsFor(user)).find(p => p.id === base.id)
        expect(row.name).toBe('新姓名')
        expect(row.phone).toBe('13900139000')
        expect(ensureSelfPreset(user, { syncFields: true }).action).toBe('skipped')
    })

    it('删除自己或降级后写入 dismissed，非强制调用不再回插', () => {
        const user = makeUser({ username: 'ensure-dismiss' })
        const options = presetOptionsFor(user)
        ensureSelfPreset(user)
        expect(deletePreset('self', options)).toEqual({ ok: true, persisted: true })
        expect(readV3(options).selfDismissed).toBe(true)
        expect(ensureSelfPreset(user).action).toBe('skipped')
        expect(loadPresets(options)).toEqual([])

        expect(ensureSelfPreset(user, { force: true }).action).toBe('created')
        const current = loadPresets(options)[0]
        expect(updatePreset('self', { ...current, category: '家人' }, options).persisted).toBe(true)
        expect(readV3(options).selfDismissed).toBe(true)
        expect(ensureSelfPreset(user).action).toBe('skipped')
        expect(loadPresets(options)[0].category).toBe('家人')
    })

    it('强制重新添加会把另一条不同的自己降级为其他', () => {
        const user = makeUser({ username: 'ensure-force' })
        const options = presetOptionsFor(user)
        ensureSelfPreset(user)
        deletePreset('self', options)
        const other = addPreset({
            name: '另一位',
            idCard: OTHER_ID,
            phone: VALID_PHONE,
            category: SELF_CATEGORY
        }, options)
        expect(other.persisted).toBe(true)

        expect(ensureSelfPreset(user, { force: true }).action).toBe('created')
        const list = loadPresets(options)
        expect(list[0].id).toBe('self')
        expect(list[0].idCard).toBe('44010019900101100X')
        expect(list.find(p => p.id === other.item.id).category).toBe(DEFAULT_CATEGORY)
    })

    it('资料同步只更新匹配的自己条目，并保留删除后的跳过状态', () => {
        const user = makeUser({ username: 'sync-self' })
        const options = presetOptionsFor(user)
        ensureSelfPreset(user)
        const changed = { ...user, name: '同步姓名', phone: '13900139000' }
        expect(syncSelfPreset(changed)).toEqual({ ok: true, action: 'updated', persisted: true })
        expect(loadPresets(options)[0]).toMatchObject({
            name: '同步姓名',
            phone: '13900139000',
            category: SELF_CATEGORY,
            idCard: '44010019900101100X'
        })
        expect(syncSelfPreset(changed).action).toBe('skipped')

        deletePreset('self', options)
        expect(syncSelfPreset(changed)).toEqual({ ok: true, action: 'skipped', persisted: true })
        expect(loadPresets(options)).toEqual([])
    })

    it('没有 v3 记录时资料同步不会顺手初始化列表', () => {
        const fresh = makeUser({ username: 'sync-fresh' })
        expect(syncSelfPreset(fresh)).toEqual({ ok: true, action: 'skipped', persisted: true })
        expect(window.localStorage.getItem(storageKeyFor(fresh.username))).toBeNull()
    })

    it('隐私模式下按账号隔离内存副本，所有写入正确上报未持久化', () => {
        const alice = makeUser({ username: 'privacy-alice', name: '隐私甲', idCard: VALID_USER.idCard })
        const bob = makeUser({ username: 'privacy-bob', name: '隐私乙', idCard: OTHER_ID })
        const aliceOptions = presetOptionsFor(alice)
        const bobOptions = presetOptionsFor(bob)
        withFailingStorage(() => {
            expect(addPreset({
                name: '阿甲',
                idCard: VALID_ID,
                phone: VALID_PHONE,
                category: '家人'
            }, aliceOptions).persisted).toBe(false)
            expect(addPreset({
                name: '阿乙',
                idCard: VALID_ID,
                phone: VALID_PHONE,
                category: '朋友'
            }, bobOptions).persisted).toBe(false)
            expect(loadPresets(aliceOptions).map(p => p.name)).toEqual(['阿甲'])
            expect(loadPresets(bobOptions).map(p => p.name)).toEqual(['阿乙'])

            expect(ensureSelfPreset(alice)).toEqual({ ok: true, action: 'created', persisted: false })
            expect(loadPresets(aliceOptions).map(p => p.name)).toEqual(['隐私甲', '阿甲'])
            const self = loadPresets(aliceOptions)[0]
            expect(updatePreset('self', { ...self, name: '隐私甲改' }, aliceOptions).persisted).toBe(false)
            const family = loadPresets(aliceOptions).find(p => p.name === '阿甲')
            expect(deletePreset(family.id, aliceOptions).persisted).toBe(false)
            expect(resetPresets(aliceOptions).persisted).toBe(false)
            expect(loadPresets(aliceOptions)).toEqual([])
            expect(loadPresets(bobOptions).map(p => p.name)).toEqual(['阿乙'])
        })
        resetPresets(aliceOptions)
        resetPresets(bobOptions)
    })
})

describe('过滤与分组', () => {
    const list = [
        { id: 'o', name: '周远', idCard: OTHER_ID, phone: VALID_PHONE, category: '其他' },
        { id: 'f', name: '李晓', idCard: VALID_USER.idCard, phone: VALID_PHONE, category: '朋友' },
        { id: 'h', name: '王宁', idCard: VALID_ID, phone: VALID_PHONE, category: '家人' },
        { id: 's', name: '本人', idCard: DEFAULT_PRESETS[2].idCard, phone: VALID_PHONE, category: '自己' }
    ]

    it('分类筛选、双参兼容、分类关键词检索并始终返回新数组', () => {
        const all = filterPresets('', list)
        expect(all).toEqual(list)
        expect(all).not.toBe(list)
        expect(filterPresets('', list, '家人').map(p => p.id)).toEqual(['h'])
        expect(filterPresets('朋友', list).map(p => p.id)).toEqual(['f'])
        expect(filterPresets('100X', list).map(p => p.id)).toEqual(['f'])
        expect(filterPresets('王', list, '家人').map(p => p.id)).toEqual(['h'])
        expect(filterPresets('王', list, '朋友')).toEqual([])
    })

    it('按固定顺序分组并省略空分组', () => {
        const groups = groupPresets(list)
        expect(groups.map(g => g.label)).toEqual(['自己', '家人', '朋友', '其他'])
        expect(groups.map(g => g.options.map(p => p.id))).toEqual([['s'], ['h'], ['f'], ['o']])
        const partial = groupPresets(list.filter(p => p.category === '自己' || p.category === '其他'))
        expect(partial.map(g => g.label)).toEqual(['自己', '其他'])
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

    it('idCard 缺失的行不会抛 TypeError', () => {
        const preset = DEFAULT_PRESETS[0]
        const rows = [
            { passengerName: '别人' },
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
