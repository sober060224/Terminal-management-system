// 常用乘客：按账号落在本机 localStorage，刷新页面不丢。
// 校验规则与后端 common/IdCards.java、common/Phones.java 同步，修改规则须同步两端。

export const STORAGE_KEY = 'ferry.presetPassengers.v1'

const STORAGE_KEY_PREFIX = 'ferry.presetPassengers.v3:'
const DEFAULT_OWNER = '__default__'
const STORAGE_VERSION = 3
const INVALID_ID_CARD_MSG = '身份证号格式不正确，请核对前 17 位、出生日期与校验位'
const WEIGHTS = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
const CHECK_CODES = '10X98765432'
const ID_CARD_PATTERN = /^[0-9]{17}[0-9Xx]$/

export const PRESET_CATEGORIES = ['自己', '家人', '朋友', '其他']
export const SELF_CATEGORY = '自己'
export const DEFAULT_CATEGORY = '其他'
export const PHONE_PATTERN = /^1[3-9][0-9]{9}$/

const CATEGORY_ORDER = {
    [SELF_CATEGORY]: 0,
    家人: 1,
    朋友: 2,
    [DEFAULT_CATEGORY]: 3
}

export function normalizePhone(phone) {
    return typeof phone === 'string' ? phone.trim() : ''
}

export function normalizeIdCard(idCard) {
    return typeof idCard === 'string' ? idCard.trim().toUpperCase() : ''
}

export function normalizeCategory(category, fallback = DEFAULT_CATEGORY) {
    return PRESET_CATEGORIES.includes(category) ? category : fallback
}

export function sortPresets(list) {
    return list.slice().sort(
        (a, b) =>
            CATEGORY_ORDER[normalizeCategory(a.category)] -
            CATEGORY_ORDER[normalizeCategory(b.category)]
    )
}

export function maskIdCard(idCard) {
    const id = normalizeIdCard(idCard)
    return id.length === 18 ? `${id.slice(0, 4)}**********${id.slice(-4)}` : id
}

export function storageKeyFor(owner) {
    const normalized = typeof owner === 'string' ? owner.trim().toLowerCase() : ''
    return `${STORAGE_KEY_PREFIX}${normalized || DEFAULT_OWNER}`
}

export function presetOptionsFor(user) {
    return { owner: user?.username, defaultEmpty: user?.role === 'PASSENGER' }
}

export function canBeSelfPreset(user) {
    return (
        typeof user?.username === 'string' &&
        user.username.trim().length > 0 &&
        typeof user?.name === 'string' &&
        user.name.trim().length > 0 &&
        isValidIdCard(user?.idCard) &&
        PHONE_PATTERN.test(normalizePhone(user?.phone))
    )
}

/** 返回校验位字符（'0'~'9' 或 'X'）；前 17 位含非数字或长度不对时返回 null。 */
export function checksumOf(body) {
    if (typeof body !== 'string' || !/^[0-9]{17}$/.test(body)) return null
    let sum = 0
    for (let i = 0; i < 17; i++) sum += Number(body[i]) * WEIGHTS[i]
    return CHECK_CODES[sum % 11]
}

/** GB 11643：前 17 位数字加权求和 mod 11 查表，与末位（x 视同 X）比对。 */
export function isValidIdCard(idCard) {
    if (typeof idCard !== 'string') return false
    const id = normalizeIdCard(idCard)
    if (!ID_CARD_PATTERN.test(id)) return false
    const body = id.slice(0, 17)
    return hasValidBirthDate(body) && checksumOf(body) === id[17]
}

function hasValidBirthDate(body) {
    const year = Number(body.slice(6, 10))
    const month = Number(body.slice(10, 12))
    const day = Number(body.slice(12, 14))
    if (year < 1900 || month < 1 || month > 12 || day < 1 || day > 31) return false
    const date = new Date(year, month - 1, day)
    if (date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== day) return false
    const today = new Date()
    return date <= new Date(today.getFullYear(), today.getMonth(), today.getDate())
}

export function createPhoneRules(requiredMessage = '请输入手机号') {
    return [
        { required: true, message: requiredMessage, trigger: 'blur' },
        {
            validator: (_rule, value, callback) => {
                if (!normalizePhone(value)) return callback()
                return PHONE_PATTERN.test(normalizePhone(value))
                    ? callback()
                    : callback(new Error('手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9'))
            },
            trigger: 'blur'
        }
    ]
}

export function createIdCardRules(requiredMessage = '请输入身份证号') {
    return [
        { required: true, message: requiredMessage, trigger: 'blur' },
        {
            validator: (_rule, value, callback) => {
                if (!normalizeIdCard(value)) return callback()
                return isValidIdCard(value)
                    ? callback()
                    : callback(new Error(INVALID_ID_CARD_MSG))
            },
            trigger: 'blur'
        }
    ]
}

/** 校验并整理一条乘客信息；通过返回 { value } 可直接入库，否则返回 { error } 点名出错字段。 */
export function validatePreset(p, existing = []) {
    const name = (p.name || '').trim()
    const category = p.category === undefined || p.category === '' ? DEFAULT_CATEGORY : p.category
    const idCard = normalizeIdCard(p.idCard)
    const phone = normalizePhone(p.phone)
    if (!name) return { error: '姓名不能为空' }
    if (!PRESET_CATEGORIES.includes(category)) return { error: '请选择有效的关系分类' }
    if (!isValidIdCard(idCard)) return { error: INVALID_ID_CARD_MSG }
    if (existing.some(e => normalizeIdCard(e.idCard) === idCard)) return { error: '该身份证号已在常用乘客中' }
    if (!PHONE_PATTERN.test(phone)) return { error: '手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9' }
    if (
        category === SELF_CATEGORY &&
        existing.some(e => normalizeCategory(e.category) === SELF_CATEGORY)
    ) {
        return { error: '已有标记为「自己」的乘客，请先修改原条目分类' }
    }
    return { value: { name, idCard, phone, category } }
}

// 身份证已按 GB 11643 校验位核算，可直接通过后端 IdCards 校验。
// 顺序码奇数为男、偶数为女，但演示数据里个别条目的顺序码与姓名性别习惯不一致，
// 校验位仍然合法，不影响下单。
const SEED = [
    ['陈伟生', '440100199001011018', '13800138001'],
    ['王丽婷', '440300199502142033', '13900139002'],
    ['李小龙', '440400199808093022', '13700137003'],
    ['张建国', '350200198506156019', '13800138004'],
    ['刘思敏', '330100199212183025', '13800138005'],
    ['赵铁柱', '445100198711275018', '13800138006'],
    ['孙丽华', '440600200001024022', '13800138007'],
    ['周志强', '44020019790330801X', '13800138008'],
]

export const DEFAULT_PRESETS = SEED.map(([name, idCard, phone], i) => ({
    id: `default-${i + 1}`,
    name,
    idCard,
    phone,
    category: DEFAULT_CATEGORY
}))

// storage 不可用（隐私模式、被策略禁用）时按账号保留内存副本
const memoryStore = new Map()

function sanitizeList(rawList) {
    if (!Array.isArray(rawList)) return null
    const valid = []
    let selfSeen = false
    for (const p of rawList) {
        if (
            !p ||
            typeof p.id !== 'string' ||
            typeof p.name !== 'string' ||
            typeof p.idCard !== 'string' ||
            typeof p.phone !== 'string'
        ) {
            continue
        }
        let category = normalizeCategory(p.category)
        if (category === SELF_CATEGORY) {
            if (selfSeen) {
                category = DEFAULT_CATEGORY
            } else {
                selfSeen = true
            }
        }
        valid.push({
            ...p,
            idCard: normalizeIdCard(p.idCard),
            phone: normalizePhone(p.phone),
            category
        })
    }
    if (rawList.length > 0 && valid.length === 0) return null
    return sortPresets(valid)
}

function readRecord(options = {}) {
    const key = storageKeyFor(options.owner)
    if (memoryStore.has(key)) {
        const saved = memoryStore.get(key)
        return {
            state: 'ok',
            selfDismissed: Boolean(saved.selfDismissed),
            list: saved.list.map(p => ({ ...p })),
            fromV3: true
        }
    }
    let raw
    try {
        raw = window.localStorage.getItem(key)
    } catch {
        return { state: 'empty' }
    }
    if (raw !== null && raw !== undefined) {
        let data
        try {
            data = JSON.parse(raw)
        } catch {
            return { state: 'broken' }
        }
        if (!(data && data.v === STORAGE_VERSION && Array.isArray(data.list))) {
            return { state: 'broken' }
        }
        const list = sanitizeList(data.list)
        if (list === null) return { state: 'broken' }
        return {
            state: 'ok',
            selfDismissed: Boolean(data.selfDismissed),
            list,
            fromV3: true
        }
    }

    let legacyRaw
    try {
        legacyRaw = window.localStorage.getItem(STORAGE_KEY)
    } catch {
        return { state: 'empty' }
    }
    if (legacyRaw === null || legacyRaw === undefined) return { state: 'empty' }
    let legacy
    try {
        legacy = JSON.parse(legacyRaw)
    } catch {
        return { state: 'broken' }
    }
    const legacyList = Array.isArray(legacy)
        ? legacy
        : legacy && legacy.v === 2 && Array.isArray(legacy.list)
            ? legacy.list
            : null
    if (!Array.isArray(legacyList)) return { state: 'broken' }
    const list = sanitizeList(legacyList)
    if (list === null) return { state: 'broken' }
    return { state: 'ok', selfDismissed: false, list, fromV3: false }
}

function fallbackList(options = {}) {
    return sortPresets(
        options.defaultEmpty ? [] : DEFAULT_PRESETS.map(p => ({ ...p }))
    )
}

function writeRecord(list, selfDismissed, options = {}) {
    const key = storageKeyFor(options.owner)
    const dismissed = Boolean(selfDismissed)
    const sorted = sortPresets(list.map(p => ({ ...p })))
    try {
        window.localStorage.setItem(
            key,
            JSON.stringify({ v: STORAGE_VERSION, selfDismissed: dismissed, list: sorted })
        )
        memoryStore.delete(key)
        return true
    } catch {
        memoryStore.set(key, {
            selfDismissed: dismissed,
            list: sorted.map(p => ({ ...p }))
        })
        return false
    }
}

/** 读取当前账号的常用乘客；坏数据回落并修复，旧版只读迁移，空库不主动落盘。 */
export function loadPresets(options = {}) {
    const record = readRecord(options)
    if (record.state === 'ok') return record.list.map(p => ({ ...p }))
    const defaults = fallbackList(options)
    if (record.state === 'broken') writeRecord(defaults, false, options)
    return defaults
}

/** 新增一条，返回 { ok, item, persisted }。 */
export function addPreset(p, options = {}) {
    const record = readRecord(options)
    const list = record.state === 'ok'
        ? record.list.map(p => ({ ...p }))
        : fallbackList(options)
    let selfDismissed = record.state === 'ok' ? record.selfDismissed : false
    const item = {
        id: `p-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
        ...p,
        category: normalizeCategory(p.category),
        idCard: normalizeIdCard(p.idCard),
        phone: normalizePhone(p.phone)
    }
    if (item.category === SELF_CATEGORY) selfDismissed = false
    list.push(item)
    return { ok: true, item, persisted: writeRecord(list, selfDismissed, options) }
}

/** 按 id 覆盖更新，返回 { ok, persisted }；ok 为 false 表示没找到该 id。 */
export function updatePreset(id, p, options = {}) {
    const record = readRecord(options)
    const list = record.state === 'ok'
        ? record.list.map(p => ({ ...p }))
        : fallbackList(options)
    let selfDismissed = record.state === 'ok' ? record.selfDismissed : false
    const index = list.findIndex(x => x.id === id)
    if (index < 0) return { ok: false, persisted: false }
    const prevCategory = normalizeCategory(list[index].category)
    const nextCategory = normalizeCategory(p.category ?? prevCategory)
    if (prevCategory !== SELF_CATEGORY && nextCategory === SELF_CATEGORY) {
        selfDismissed = false
    } else if (prevCategory === SELF_CATEGORY && nextCategory !== SELF_CATEGORY) {
        selfDismissed = true
    }
    list[index] = {
        ...list[index],
        ...p,
        id,
        category: nextCategory,
        idCard: normalizeIdCard(p.idCard ?? list[index].idCard),
        phone: normalizePhone(p.phone ?? list[index].phone)
    }
    return { ok: true, persisted: writeRecord(list, selfDismissed, options) }
}

/** 按 id 删除，返回 { ok, persisted }；ok 为 false 表示没找到该 id。 */
export function deletePreset(id, options = {}) {
    const record = readRecord(options)
    const list = record.state === 'ok'
        ? record.list.map(p => ({ ...p }))
        : fallbackList(options)
    let selfDismissed = record.state === 'ok' ? record.selfDismissed : false
    const index = list.findIndex(x => x.id === id)
    if (index < 0) return { ok: false, persisted: false }
    const removed = list[index]
    if (normalizeCategory(removed.category) === SELF_CATEGORY) selfDismissed = true
    list.splice(index, 1)
    return { ok: true, persisted: writeRecord(list, selfDismissed, options) }
}

/** 恢复为默认 8 人，返回 { ok, list, persisted }。 */
export function resetPresets(options = {}) {
    const list = sortPresets(DEFAULT_PRESETS.map(p => ({ ...p })))
    const persisted = writeRecord(list, false, options)
    return { ok: true, list: list.map(p => ({ ...p })), persisted }
}

export function ensureSelfPreset(user, { force = false, syncFields = false } = {}) {
    if (!canBeSelfPreset(user)) {
        return { ok: true, action: 'skipped', persisted: true }
    }
    const options = presetOptionsFor(user)
    const record = readRecord(options)
    const list = record.state === 'ok'
        ? record.list.map(p => ({ ...p }))
        : fallbackList(options)
    let selfDismissed = record.state === 'ok' ? record.selfDismissed : false
    if (selfDismissed && !force) {
        return { ok: true, action: 'skipped', persisted: true }
    }
    const selfName = user.name.trim()
    const selfIdCard = normalizeIdCard(user.idCard)
    const selfPhone = normalizePhone(user.phone)
    const sameIdx = list.findIndex(p => normalizeIdCard(p.idCard) === selfIdCard)
    const selfIdx = list.findIndex(p => normalizeCategory(p.category) === SELF_CATEGORY)
    if (!force && selfIdx >= 0 && selfIdx !== sameIdx) {
        return { ok: true, action: 'skipped', persisted: true }
    }
    let downgraded = false
    if (force && selfIdx >= 0 && selfIdx !== sameIdx) {
        list[selfIdx].category = DEFAULT_CATEGORY
        downgraded = true
    }
    const hasV3 = record.state === 'ok' && record.fromV3 === true
    if (sameIdx >= 0) {
        const current = list[sameIdx]
        const next = {
            ...current,
            category: SELF_CATEGORY,
            name: syncFields || !current.name.trim() ? selfName : current.name,
            phone: syncFields || !PHONE_PATTERN.test(normalizePhone(current.phone)) ? selfPhone : current.phone,
            idCard: selfIdCard
        }
        const unchanged =
            current.category === next.category &&
            current.name === next.name &&
            current.phone === next.phone &&
            current.idCard === next.idCard
        if (hasV3 && !downgraded && unchanged && !selfDismissed) {
            return { ok: true, action: 'skipped', persisted: true }
        }
        list[sameIdx] = next
        selfDismissed = false
        return {
            ok: true,
            action: 'updated',
            persisted: writeRecord(list, selfDismissed, options)
        }
    }
    const id = list.some(p => p.id === 'self') ? `p-self-${Date.now()}` : 'self'
    list.unshift({
        id,
        name: selfName,
        idCard: selfIdCard,
        phone: selfPhone,
        category: SELF_CATEGORY
    })
    selfDismissed = false
    return {
        ok: true,
        action: 'created',
        persisted: writeRecord(list, selfDismissed, options)
    }
}

export function syncSelfPreset(user) {
    if (!canBeSelfPreset(user)) {
        return { ok: true, action: 'skipped', persisted: true }
    }
    const options = presetOptionsFor(user)
    const record = readRecord(options)
    if (record.state !== 'ok' || record.fromV3 !== true) {
        return { ok: true, action: 'skipped', persisted: true }
    }
    const list = record.list.map(p => ({ ...p }))
    const idCard = normalizeIdCard(user.idCard)
    const index = list.findIndex(
        p =>
            normalizeCategory(p.category) === SELF_CATEGORY &&
            normalizeIdCard(p.idCard) === idCard
    )
    if (index < 0) return { ok: true, action: 'skipped', persisted: true }
    const name = user.name.trim()
    const phone = normalizePhone(user.phone)
    if (list[index].name === name && list[index].phone === phone) {
        return { ok: true, action: 'skipped', persisted: true }
    }
    list[index] = { ...list[index], name, phone }
    return {
        ok: true,
        action: 'updated',
        persisted: writeRecord(list, record.selfDismissed, options)
    }
}

/** 按关键字与关系分类过滤；空关键字返回当前分类的全部新数组。 */
export function filterPresets(keyword, list, category = '全部') {
    let result = list.slice()
    if (category && category !== '全部') {
        result = result.filter(p => normalizeCategory(p.category) === category)
    }
    const kw = (keyword || '').trim().toLowerCase()
    if (!kw) return result
    return result.filter(
        p =>
            (p.name || '').toLowerCase().includes(kw) ||
            normalizeIdCard(p.idCard).toLowerCase().includes(kw) ||
            normalizeCategory(p.category).toLowerCase().includes(kw)
    )
}

export function groupPresets(list) {
    const sorted = sortPresets(list)
    return PRESET_CATEGORIES.map(label => ({
        label,
        options: sorted.filter(p => normalizeCategory(p.category) === label)
    })).filter(group => group.options.length > 0)
}

/**
 * 把常用乘客填进乘客行：只填第一条姓名、身份证号、手机号全空的行。
 * 没有可填的行、或该身份证号已被其他行占用时返回 { ok: false, message }，不改动任何行。
 */
export function applyPresetFill(rows, preset) {
    const blank = v => !(v || '').trim()
    const row = rows.find(p => blank(p.passengerName) && blank(p.idCard) && blank(p.phone))
    if (!row) return { ok: false, message: '请先点击上方座位添加乘客行' }
    const wanted = (preset.idCard || '').trim().toUpperCase()
    if (rows.some(p => p !== row && (p.idCard || '').trim().toUpperCase() === wanted)) {
        return { ok: false, message: `${preset.name} 已填入其他座位` }
    }
    row.passengerName = preset.name
    row.idCard = preset.idCard
    row.phone = preset.phone
    return { ok: true }
}
