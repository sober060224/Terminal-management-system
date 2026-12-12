export const SUCCESS_HINT_DURATION_MS = 2000

export const INPUT_MODES = Object.freeze({
    TICKET: 'ticket',
    ORDER: 'order'
})

export const RECORD_STATUS_OPTIONS = Object.freeze([
    { label: '全部', value: '' },
    { label: '成功', value: '成功' },
    { label: '失败', value: '失败' }
])

export function parsePositiveId(raw) {
    if (raw === null || raw === undefined) return null
    const text = String(raw).trim()
    if (!/^[1-9]\d*$/.test(text)) return null
    const value = Number(text)
    return Number.isSafeInteger(value) && value > 0 ? value : null
}

export function buildCheckInPayload(scheduleId, mode, rawInput) {
    const sid = parsePositiveId(scheduleId)
    if (sid === null) {
        return { ok: false, message: '请先选择班次', payload: null, key: '' }
    }
    if (mode !== INPUT_MODES.TICKET && mode !== INPUT_MODES.ORDER) {
        return { ok: false, message: '请选择有效的核验方式', payload: null, key: '' }
    }
    const id = parsePositiveId(rawInput)
    if (id === null) {
        return {
            ok: false,
            message: mode === INPUT_MODES.ORDER ? '请输入有效的正整数订单号' : '请输入有效的正整数票号',
            payload: null,
            key: ''
        }
    }
    if (mode === INPUT_MODES.TICKET) {
        return {
            ok: true,
            message: '',
            payload: { scheduleId: sid, ticketId: id },
            key: `${sid}:ticket:${id}`
        }
    }
    return {
        ok: true,
        message: '',
        payload: { scheduleId: sid, orderId: id },
        key: `${sid}:order:${id}`
    }
}

export function buildRecordQueryParams(scheduleId, status) {
    const sid = parsePositiveId(scheduleId)
    if (sid === null) return null
    const params = { scheduleId: sid }
    if (status === '成功' || status === '失败') params.status = status
    return params
}

export function pickDefaultScheduleId(schedules, preferredId = null) {
    if (!Array.isArray(schedules) || schedules.length === 0) return null
    const preferred = parsePositiveId(preferredId)
    if (preferred !== null) {
        const match = schedules.find(item => parsePositiveId(item && item.id) === preferred)
        if (match) return match.id
    }
    const selling = schedules.find(item => item && item.status === '售票中')
    if (selling) return selling.id
    const departed = schedules.find(item => item && item.status === '已发船')
    if (departed) return departed.id
    return schedules[0].id
}

export function formatDateTime(value) {
    if (!value || typeof value !== 'string') return '—'
    const text = value.trim().replace('T', ' ')
    return text || '—'
}

export function formatScheduleLabel(schedule) {
    if (!schedule) return ''
    return `${schedule.routeName || '未知航线'} · ${formatDateTime(schedule.departTime)}（${schedule.shipName || '未知船舶'}）[${schedule.status || '未知'}] #${schedule.id}`
}

export function formatSeller(seller) {
    if (!seller) return '—'
    const base = seller.name || seller.username || '—'
    return seller.status === 'DISABLED' ? `${base}（已停用）` : base
}

export function scheduleStatusTagType(status) {
    const mapping = {
        售票中: 'success',
        待发布: 'info',
        已发船: 'warning',
        已完成: 'primary',
        已取消: 'danger'
    }
    return mapping[status] || 'info'
}

export function ticketStatusTagType(status) {
    const mapping = {
        已支付: 'primary',
        已检票: 'success',
        已完成: 'success',
        待支付: 'warning',
        已退票: 'info',
        已取消: 'danger'
    }
    return mapping[status] || 'info'
}

export function outcomeMeta(outcome) {
    if (outcome === 'SUCCESS') return { label: '检票成功', type: 'success' }
    if (outcome === 'FAILED') return { label: '检票失败', type: 'danger' }
    if (outcome === 'SKIPPED') return { label: '已跳过', type: 'info' }
    return { label: outcome || '未知', type: 'info' }
}

export function classifySubmitResult(submitView) {
    const successCount = Number(submitView?.successCount) || 0
    const failedCount = Number(submitView?.failedCount) || 0
    const skippedCount = Number(submitView?.skippedCount) || 0
    const items = Array.isArray(submitView?.items) ? submitView.items : []
    const reasons = []
    for (const item of items) {
        if (!item || item.outcome === 'SUCCESS') continue
        const reason = typeof item.failReason === 'string' ? item.failReason.trim() : ''
        if (reason && !reasons.includes(reason)) reasons.push(reason)
    }

    if (successCount > 0 && failedCount === 0 && skippedCount === 0) {
        return {
            kind: 'success',
            alertType: 'success',
            autoDismiss: true,
            title: `检票成功（共 ${successCount} 张）`,
            detail: '',
            reasons: []
        }
    }
    if (successCount > 0) {
        return {
            kind: 'partial',
            alertType: 'warning',
            autoDismiss: false,
            title: `部分检票成功：成功 ${successCount} 张，失败 ${failedCount} 张，跳过 ${skippedCount} 张`,
            detail: reasons.length ? `未检原因：${reasons.join('、')}` : '',
            reasons
        }
    }
    return {
        kind: 'failure',
        alertType: 'error',
        autoDismiss: false,
        title: `检票未通过：失败 ${failedCount} 张，跳过 ${skippedCount} 张`,
        detail: reasons.length ? `原因：${reasons.join('、')}` : '当前无可检票项',
        reasons
    }
}

const BLOCKED_ENTER_SELECTORS = [
    'textarea',
    'button',
    'a[href]',
    'select',
    '[role="button"]',
    '[role="option"]',
    '[role="menuitem"]',
    '[role="radio"]',
    '[contenteditable="true"]',
    '.el-select',
    '.el-select__popper',
    '.el-picker__popper',
    '.el-dropdown-menu',
    '.el-dialog',
    '.el-message-box',
    'input:not([data-checkin-input="true"])'
]

export function isBlockedEnterTarget(target) {
    if (!target || typeof target.closest !== 'function') return false
    if (target.dataset && target.dataset.checkinInput === 'true') return false
    if (BLOCKED_ENTER_SELECTORS.some(selector => target.closest(selector))) return true
    return typeof target.getAttribute === 'function' && target.getAttribute('aria-expanded') === 'true'
}

export function resolveShortcutAction(event, { hasOpenDialog = false, allowEnter = false, matchesPreview = false } = {}) {
    if (!event || event.repeat || event.isComposing || event.ctrlKey || event.altKey || event.metaKey || event.shiftKey) {
        return null
    }
    if (hasOpenDialog) return null
    if (event.target && isBlockedEnterTarget(event.target)) return null
    if (event.key === 'F2') return 'GO_SELL'
    if (event.key === 'F3') return 'FOCUS_CHECKIN'
    if (event.key === 'Enter') {
        if (!allowEnter) return null
        return matchesPreview ? 'SUBMIT' : 'PREVIEW'
    }
    return null
}

export function hasVisibleElementOverlay(doc = document) {
    if (!doc || typeof doc.querySelectorAll !== 'function') return false
    const overlays = doc.querySelectorAll('.el-overlay-dialog, .el-overlay-message-box')
    for (const element of overlays) {
        if (!element) continue
        if (element.getAttribute && element.getAttribute('aria-hidden') === 'true') continue
        const parent = typeof element.closest === 'function' ? element.closest('.el-overlay') : null
        if (parent && parent.getAttribute && parent.getAttribute('aria-hidden') === 'true') continue
        const ownComputed = typeof doc.defaultView?.getComputedStyle === 'function'
            ? doc.defaultView.getComputedStyle(element)
            : null
        const parentComputed = parent && typeof doc.defaultView?.getComputedStyle === 'function'
            ? doc.defaultView.getComputedStyle(parent)
            : null
        const ownHidden = element.style?.display === 'none'
            || element.style?.visibility === 'hidden'
            || ownComputed?.display === 'none'
            || ownComputed?.visibility === 'hidden'
        const parentHidden = parent && (
            parent.style?.display === 'none'
            || parent.style?.visibility === 'hidden'
            || parentComputed?.display === 'none'
            || parentComputed?.visibility === 'hidden'
        )
        if (!ownHidden && !parentHidden) return true
    }
    return false
}
