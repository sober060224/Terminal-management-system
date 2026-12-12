import { afterEach, describe, expect, it } from 'vitest'
import {
    RECORD_STATUS_OPTIONS,
    buildCheckInPayload,
    buildRecordQueryParams,
    classifySubmitResult,
    formatDateTime,
    formatScheduleLabel,
    formatSeller,
    hasVisibleElementOverlay,
    isBlockedEnterTarget,
    outcomeMeta,
    parsePositiveId,
    pickDefaultScheduleId,
    resolveShortcutAction,
    scheduleStatusTagType,
    ticketStatusTagType
} from './checkInRules'

afterEach(() => {
    document.body.innerHTML = ''
})

describe('checkInRules 参数与格式化', () => {
    it('只接受安全的正整数并去除首尾空白', () => {
        expect(parsePositiveId(12)).toBe(12)
        expect(parsePositiveId(' 42 ')).toBe(42)
        expect(parsePositiveId('0')).toBeNull()
        expect(parsePositiveId('-1')).toBeNull()
        expect(parsePositiveId('1.5')).toBeNull()
        expect(parsePositiveId('abc')).toBeNull()
        expect(parsePositiveId('')).toBeNull()
        expect(parsePositiveId(String(Number.MAX_SAFE_INTEGER + 1))).toBeNull()
    })

    it('按票号与按订单号构造严格互斥的请求体', () => {
        const ticket = buildCheckInPayload('3', 'ticket', ' 88 ')
        expect(ticket).toEqual({
            ok: true,
            message: '',
            payload: { scheduleId: 3, ticketId: 88 },
            key: '3:ticket:88'
        })
        expect(Object.keys(ticket.payload)).toEqual(['scheduleId', 'ticketId'])
        expect(ticket.payload).not.toHaveProperty('orderId')
        expect(ticket.payload).not.toHaveProperty('sellerId')
        expect(ticket.payload).not.toHaveProperty('userId')

        const order = buildCheckInPayload(3, 'order', 99)
        expect(order.payload).toEqual({ scheduleId: 3, orderId: 99 })
        expect(Object.keys(order.payload)).toEqual(['scheduleId', 'orderId'])
        expect(order.payload).not.toHaveProperty('ticketId')
    })

    it('给出班次、模式与号码的精确校验文案', () => {
        expect(buildCheckInPayload(null, 'ticket', '1').message).toBe('请先选择班次')
        expect(buildCheckInPayload(1, 'bad', '1').message).toBe('请选择有效的核验方式')
        expect(buildCheckInPayload(1, 'ticket', '0').message).toBe('请输入有效的正整数票号')
        expect(buildCheckInPayload(1, 'order', 'x').message).toBe('请输入有效的正整数订单号')
    })

    it('记录查询仅透传成功或失败状态', () => {
        expect(buildRecordQueryParams('7', '')).toEqual({ scheduleId: 7 })
        expect(buildRecordQueryParams(7, '成功')).toEqual({ scheduleId: 7, status: '成功' })
        expect(buildRecordQueryParams(7, '失败')).toEqual({ scheduleId: 7, status: '失败' })
        expect(buildRecordQueryParams(0, '成功')).toBeNull()
    })

    it('默认班次优先来源参数，其次售票中、已发船和首条', () => {
        const list = [
            { id: 1, status: '已完成' },
            { id: 2, status: '已发船' },
            { id: 3, status: '售票中' }
        ]
        expect(pickDefaultScheduleId(list, 1)).toBe(1)
        expect(pickDefaultScheduleId(list)).toBe(3)
        expect(pickDefaultScheduleId(list.slice(0, 2))).toBe(2)
        expect(pickDefaultScheduleId([{ id: 9, status: '已完成' }])).toBe(9)
        expect(pickDefaultScheduleId([])).toBeNull()
    })

    it('时间只做字符串替换，检票员与班次标签按约定回退', () => {
        expect(formatDateTime('2026-12-12T08:30:00')).toBe('2026-12-12 08:30:00')
        expect(formatDateTime('  ')).toBe('—')
        expect(formatDateTime(123)).toBe('—')
        expect(formatSeller({ name: '王检票', status: 'DISABLED' })).toBe('王检票（已停用）')
        expect(formatSeller({ username: 'seller01', status: 'ACTIVE' })).toBe('seller01')
        expect(formatSeller(null)).toBe('—')
        expect(formatScheduleLabel({
            id: 8,
            routeName: '广州—海口',
            shipName: '椰香号',
            departTime: '2026-12-12T09:00:00',
            status: '售票中'
        })).toBe('广州—海口 · 2026-12-12 09:00:00（椰香号）[售票中] #8')
    })

    it('状态标签映射覆盖已知状态并安全回退', () => {
        expect(scheduleStatusTagType('已完成')).toBe('primary')
        expect(scheduleStatusTagType('未知')).toBe('info')
        expect(ticketStatusTagType('已支付')).toBe('primary')
        expect(ticketStatusTagType('已取消')).toBe('danger')
        expect(outcomeMeta('SUCCESS')).toEqual({ label: '检票成功', type: 'success' })
        expect(outcomeMeta('SKIPPED')).toEqual({ label: '已跳过', type: 'info' })
        expect(RECORD_STATUS_OPTIONS.map(item => item.value)).toEqual(['', '成功', '失败'])
    })
})

describe('checkInRules 提交反馈分类', () => {
    it('全成功自动收起', () => {
        expect(classifySubmitResult({
            successCount: 2,
            failedCount: 0,
            skippedCount: 0,
            items: [{ outcome: 'SUCCESS' }, { outcome: 'SUCCESS' }]
        })).toEqual({
            kind: 'success',
            alertType: 'success',
            autoDismiss: true,
            title: '检票成功（共 2 张）',
            detail: '',
            reasons: []
        })
    })

    it('部分成功按顺序去重失败与跳过原因，不自动收起', () => {
        const result = classifySubmitResult({
            successCount: 1,
            failedCount: 1,
            skippedCount: 1,
            items: [
                { outcome: 'SUCCESS' },
                { outcome: 'SKIPPED', failReason: '非本次班' },
                { outcome: 'FAILED', failReason: '已退票' },
                { outcome: 'FAILED', failReason: '非本次班' }
            ]
        })
        expect(result.kind).toBe('partial')
        expect(result.alertType).toBe('warning')
        expect(result.autoDismiss).toBe(false)
        expect(result.title).toBe('部分检票成功：成功 1 张，失败 1 张，跳过 1 张')
        expect(result.detail).toBe('未检原因：非本次班、已退票')
        expect(result.reasons).toEqual(['非本次班', '已退票'])
    })

    it('全失败只依据计数与明细判定，不受误导性 message 影响', () => {
        const result = classifySubmitResult({
            message: '检票成功',
            successCount: 0,
            failedCount: 1,
            skippedCount: 0,
            items: [{ outcome: 'FAILED', failReason: '已检票' }]
        })
        expect(result.kind).toBe('failure')
        expect(result.alertType).toBe('error')
        expect(result.autoDismiss).toBe(false)
        expect(result.title).toBe('检票未通过：失败 1 张，跳过 0 张')
        expect(result.detail).toBe('原因：已检票')
    })
})

describe('checkInRules 快捷键与遮罩', () => {
    it('F2 / F3 / Enter 两段式动作按状态分发', () => {
        const target = document.createElement('input')
        target.setAttribute('data-checkin-input', 'true')
        expect(resolveShortcutAction({ key: 'F2', target })).toBe('GO_SELL')
        expect(resolveShortcutAction({ key: 'F3', target })).toBe('FOCUS_CHECKIN')
        expect(resolveShortcutAction({ key: 'Enter', target }, { allowEnter: true })).toBe('PREVIEW')
        expect(resolveShortcutAction({ key: 'Enter', target }, { allowEnter: true, matchesPreview: true })).toBe('SUBMIT')
        expect(resolveShortcutAction({ key: 'Enter', target }, { allowEnter: false })).toBeNull()
    })

    it('弹窗、组合键、长按和输入法状态均屏蔽快捷键', () => {
        const target = document.createElement('input')
        expect(resolveShortcutAction({ key: 'F2', target }, { hasOpenDialog: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F3', target }, { hasOpenDialog: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'Enter', target }, { hasOpenDialog: true, allowEnter: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F2', target, repeat: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F2', target, isComposing: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F2', target, ctrlKey: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F2', target, altKey: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F2', target, metaKey: true })).toBeNull()
        expect(resolveShortcutAction({ key: 'F2', target, shiftKey: true })).toBeNull()
    })

    it('Enter 在非主输入控件中被屏蔽，F2 / F3 不受输入控件限制', () => {
        document.body.innerHTML = `
            <textarea id="area"></textarea>
            <button id="button"></button>
            <div class="el-select"><input id="select-input"></div>
            <input id="normal-input">
            <input id="main-input" data-checkin-input="true">
        `
        const button = document.querySelector('#button')
        const selectInput = document.querySelector('#select-input')
        expect(isBlockedEnterTarget(document.querySelector('#area'))).toBe(true)
        expect(isBlockedEnterTarget(button)).toBe(true)
        expect(isBlockedEnterTarget(selectInput)).toBe(true)
        expect(isBlockedEnterTarget(document.querySelector('#normal-input'))).toBe(true)
        expect(isBlockedEnterTarget(document.querySelector('#main-input'))).toBe(false)

        for (const target of [button, selectInput]) {
            expect(resolveShortcutAction({ key: 'F2', target })).toBe('GO_SELL')
            expect(resolveShortcutAction({ key: 'F3', target })).toBe('FOCUS_CHECKIN')
            expect(resolveShortcutAction({ key: 'Enter', target }, { allowEnter: true })).toBeNull()
        }
    })

    it('只在遮罩真实可见时视为弹窗打开', () => {
        document.body.innerHTML = '<div class="el-overlay"><div class="el-overlay-dialog"></div></div>'
        expect(hasVisibleElementOverlay(document)).toBe(true)
        document.querySelector('.el-overlay').style.display = 'none'
        expect(hasVisibleElementOverlay(document)).toBe(false)
    })
})
