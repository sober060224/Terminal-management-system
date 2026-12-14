// 演示用常用乘客：落在本机 localStorage，刷新页面不丢。
// 身份证校验位与后端 common/IdCards.java 同一套 GB 11643 算法，保存前在浏览器里先算一遍。

export const STORAGE_KEY = 'ferry.presetPassengers.v1'

const STORAGE_VERSION = 2
const WEIGHTS = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
const CHECK_CODES = '10X98765432'
const ID_CARD_PATTERN = /^[0-9]{17}[0-9Xx]$/

export function normalizePhone(phone) {
    return typeof phone === 'string' ? phone.trim() : ''
}

export function normalizeIdCard(idCard) {
    return typeof idCard === 'string' ? idCard.trim().toUpperCase() : ''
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
    return hasValidBirthDate(body) && checksumOf(body) === id[17].toUpperCase()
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

export const PHONE_PATTERN = /^1[3-9][0-9]{9}$/

export function createPhoneRules(requiredMessage = '请输入手机号') {
    return [
        { required: true, message: requiredMessage, trigger: 'blur' },
        {
            validator: (_rule, value, callback) => (
                PHONE_PATTERN.test(normalizePhone(value))
                    ? callback()
                    : callback(new Error('手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9'))
            ),
            trigger: 'blur'
        }
    ]
}

export function createIdCardRules(requiredMessage = '请输入身份证号') {
    return [
        { required: true, message: requiredMessage, trigger: 'blur' },
        {
            validator: (_rule, value, callback) => (
                isValidIdCard(value)
                    ? callback()
                    : callback(new Error('身份证号格式不正确，请核对前 17 位与校验位'))
            ),
            trigger: 'blur'
        }
    ]
}

/** 校验并整理一条乘客信息；通过返回 { value } 可直接入库，否则返回 { error } 点名出错字段。 */
export function validatePreset(p, existing = []) {
    const name = (p.name || '').trim()
    const idCard = normalizeIdCard(p.idCard)
    const phone = normalizePhone(p.phone)
    if (!name) return { error: '姓名不能为空' }
    if (!isValidIdCard(idCard)) return { error: '身份证号格式不正确，请核对前 17 位与校验位' }
    if (existing.some(e => e.idCard.toUpperCase() === idCard)) return { error: '该身份证号已在常用乘客中' }
    if (!PHONE_PATTERN.test(phone)) return { error: '手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9' }
    return { value: { name, idCard, phone } }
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
}))

// storage 不可用（隐私模式、被策略禁用）时的内存副本：演示照常能走，只是刷新后不保留
let memory = null

// 读到的三种情况：空库（还没写过）/ 可用列表 / 坏数据（不是 JSON、不是数组、版本不对，或一条合法记录都没有）
function readStorage() {
    let raw
    try {
        raw = window.localStorage.getItem(STORAGE_KEY)
    } catch {
        // storage 读不了（隐私模式、被策略禁用）：按空库处理，走默认数据
        return { state: 'empty' }
    }
    if (raw === null || raw === undefined) return { state: 'empty' }
    let data
    try {
        data = JSON.parse(raw)
    } catch {
        return { state: 'broken' }
    }
    // 没有版本标记的数组是 c6298a3 起的旧结构：照旧认下来，别把本机已有的乘客清掉；下一次写入就会带上版本号
    const list = Array.isArray(data) ? data : data && data.v === STORAGE_VERSION ? data.list : null
    if (!Array.isArray(list)) return { state: 'broken' }
    // 存量数据缺字段或类型不对时丢掉该条，不让一条坏数据拖垮整个列表
    const valid = list.filter(
        p =>
            p &&
            typeof p.id === 'string' &&
            typeof p.name === 'string' &&
            typeof p.idCard === 'string' &&
            typeof p.phone === 'string'
    )
    // 有数据但一条都不合法：这是坏数据，不是「用户自己删光了」，不能让页面显示空列表
    if (list.length && !valid.length) return { state: 'broken' }
    return { state: 'ok', list: valid }
}

function writeStorage(list) {
    try {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ v: STORAGE_VERSION, list }))
        memory = null // 写成功了就以 storage 为准
        return true
    } catch {
        // 写不进去（配额满/隐私模式）：退回内存副本
        memory = list.map(p => ({ ...p }))
        return false
    }
}

/** 读取全部常用乘客；空库或坏数据时回落到 DEFAULT_PRESETS，坏数据顺手修回默认。永不抛错。 */
export function loadPresets() {
    // 上次写入失败时以内存副本为准：storage 里还是旧值，否则刚改的会“消失”。
    if (memory) return memory.map(p => ({ ...p }))
    const { state, list } = readStorage()
    // key 不存在或读不动：回落到默认 8 人。
    // key 存在但列表为空（用户自己删光了）：尊重这个结果，不再塞回默认数据。
    if (state === 'ok') return list
    const defaults = DEFAULT_PRESETS.map(p => ({ ...p }))
    // 坏数据顺手写回默认，免得每次读都再判一次、页面一直空着
    if (state === 'broken') writeStorage(defaults)
    return defaults
}

// 写不进 storage 时改动只留在内存副本里，刷新页面就没了。调用方需要知道这件事，
// 所以四个写操作都把 persisted 一并返回，页面据此给 warning 而不是 success。
// 找不到 id 时返回 { ok: false }，调用方不应再提示任何成功文案。

/** 新增一条，返回 { ok, item, persisted }。 */
export function addPreset(p) {
    const list = loadPresets().map(x => ({ ...x }))
    const item = { id: `p-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`, ...p }
    list.push(item)
    return { ok: true, item, persisted: writeStorage(list) }
}

/** 按 id 覆盖更新，返回 { ok, persisted }；ok 为 false 表示没找到该 id。 */
export function updatePreset(id, p) {
    const list = loadPresets().map(x => ({ ...x }))
    const index = list.findIndex(x => x.id === id)
    if (index < 0) return { ok: false, persisted: false }
    list[index] = { ...list[index], ...p, id }
    return { ok: true, persisted: writeStorage(list) }
}

/** 按 id 删除，返回 { ok, persisted }；ok 为 false 表示没找到该 id。 */
export function deletePreset(id) {
    const list = loadPresets().map(x => ({ ...x }))
    const index = list.findIndex(x => x.id === id)
    if (index < 0) return { ok: false, persisted: false }
    list.splice(index, 1)
    return { ok: true, persisted: writeStorage(list) }
}

/** 恢复为默认 8 人，返回 { ok, list, persisted }。 */
export function resetPresets() {
    const list = DEFAULT_PRESETS.map(p => ({ ...p }))
    memory = null
    return { ok: true, list, persisted: writeStorage(list) }
}

/** 按姓名或身份证号过滤常用乘客（搜索框用；空关键字返回全部，不返回原数组引用）。 */
export function filterPresets(keyword, list) {
    const kw = (keyword || '').trim().toLowerCase()
    if (!kw) return list.slice()
    return list.filter(
        p => (p.name || '').toLowerCase().includes(kw) || (p.idCard || '').toLowerCase().includes(kw)
    )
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
