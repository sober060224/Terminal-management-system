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

/** 港口短名：去除末尾「港」字（长度 >= 3 时，如 广州港 -> 广州），保留特殊长码头名或无「港」名称。 */
export function formatPortShort(port) {
    if (typeof port !== 'string') return ''
    const trimmed = port.trim()
    if (!trimmed) return ''
    return trimmed.length >= 3 && trimmed.endsWith('港') ? trimmed.slice(0, -1) : trimmed
}

/** 提取醒目航线的起止短名对：{ from, to }，统一优先按 startPort/endPort，缺失时从 routeName 拆分。 */
export function formatRouteParts(startPort, endPort, routeName) {
    const from = formatPortShort(startPort)
    const to = formatPortShort(endPort)
    if (from && to) return { from, to }
    if (typeof routeName === 'string' && routeName.trim()) {
        const cleaned = routeName.trim()
        const segments = cleaned.split(/\s*(?:->|→|↔|-|—)\s*/).filter(Boolean)
        if (segments.length === 2) {
            return { from: formatPortShort(segments[0]), to: formatPortShort(segments[1]) }
        }
        return { from: cleaned, to: '' }
    }
    return { from: '—', to: '' }
}

/** 统一航线标题：醒目展示「广州 → 香港」，不再附加冗余小字。 */
export function formatRouteTitle(startPort, endPort, routeName) {
    const { from, to } = formatRouteParts(startPort, endPort, routeName)
    return to ? `${from} → ${to}` : from
}

/** 提取 HH:mm 时刻。 */
export function formatClock(value) {
    const text = formatDateTime(value)
    if (text === '—') return '—'
    const m = /[ T](\d{2}:\d{2})/.exec(text)
    return m ? m[1] : text
}

/** 提取 MM-DD 日期。 */
export function formatMonthDay(value) {
    const text = formatDateTime(value)
    if (text === '—') return ''
    const m = /^\d{4}-(\d{2}-\d{2})/.exec(text)
    return m ? m[1] : ''
}

/** 跨日标签：到达日期晚于发船日期时返回「+1天」/「+N天」，否则空串。 */
export function dayDiffLabel(departTime, arriveTime) {
    const dep = formatDateTime(departTime)
    const arr = formatDateTime(arriveTime)
    const dm = /^(\d{4})-(\d{2})-(\d{2})/.exec(dep)
    const am = /^(\d{4})-(\d{2})-(\d{2})/.exec(arr)
    if (!dm || !am) return ''
    const d0 = Date.UTC(Number(dm[1]), Number(dm[2]) - 1, Number(dm[3]))
    const d1 = Date.UTC(Number(am[1]), Number(am[2]) - 1, Number(am[3]))
    const diff = Math.round((d1 - d0) / 86400000)
    return diff > 0 ? `+${diff}天` : ''
}

/** 计算航程分钟数：优先采用有效 durationMin，否则按 departTime 与 arriveTime 差值推导。 */
export function computeDurationMin(durationMin, departTime, arriveTime) {
    const direct = Number(durationMin)
    if (Number.isFinite(direct) && direct > 0) return Math.round(direct)
    const parse = (v) => {
        const text = formatDateTime(v)
        const m = /^(\d{4})-(\d{2})-(\d{2}) (\d{2}):(\d{2})(?::(\d{2}))?/.exec(text)
        if (!m) return null
        return Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), Number(m[4]), Number(m[5]), Number(m[6] || 0))
    }
    const d0 = parse(departTime)
    const d1 = parse(arriveTime)
    if (d0 === null || d1 === null || d1 <= d0) return null
    return Math.round((d1 - d0) / 60000)
}

/** 格式化航程时长，如「2小时」「1小时30分」「50分钟」。 */
export function formatDuration(minutes) {
    const n = Number(minutes)
    if (!Number.isFinite(n) || n <= 0) return '—'
    const total = Math.round(n)
    const h = Math.floor(total / 60)
    const m = total % 60
    if (h === 0) return `${m}分钟`
    return m === 0 ? `${h}小时` : `${h}小时${m}分`
}
