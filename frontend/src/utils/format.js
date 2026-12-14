function isEmptyValue(value) {
    return value === null || value === undefined || (typeof value === 'string' && value.trim() === '')
}

/** 将 ISO-8601 时间字符串规整为空格分隔，不做时区偏移；非字符串或空白返回「—」。 */
export function formatDateTime(value) {
    if (typeof value !== 'string') return '—'
    const text = value.trim().replace('T', ' ')
    return text || '—'
}

/** 解析金额数值；缺失（null / undefined / 空白串）或非有限数返回 null。 */
export function parseMoney(value) {
    if (isEmptyValue(value)) return null
    const number = Number(value)
    return Number.isFinite(number) ? number : null
}

/** 格式化为两位小数字符串（将 -0.004 等极小负数归零）；无效返回 fallback（默认「—」）。 */
export function formatMoneyNumber(value, fallback = '—') {
    const number = parseMoney(value)
    if (number === null) return fallback
    const normalized = Math.abs(number) < 0.005 ? 0 : number
    return normalized < 0 ? `-${Math.abs(normalized).toFixed(2)}` : normalized.toFixed(2)
}

/** 格式化为带「 元」后缀的两位小数金额；报表等零值口径可显式传入 fallback = '0.00 元'。 */
export function formatMoney(value, fallback = '—') {
    const formatted = formatMoneyNumber(value, null)
    return formatted === null ? fallback : `${formatted} 元`
}
