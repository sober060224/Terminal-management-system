// M4 browser acceptance: check-in, records, passenger ticket list/detail and
// deterministic QR dialog against the fixture emitted by verify/m4_fixture.py.
import { chromium } from 'playwright'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromePath } from './chrome.mjs'

const BASE = process.env.FERRY_BASE || 'http://localhost:8089'
const SHOTS = process.env.FERRY_ARTIFACTS
    ? path.join(process.env.FERRY_ARTIFACTS, 'shots')
    : fileURLToPath(new URL('../../temporary/dbpractice-m4/shots', import.meta.url))
fs.mkdirSync(SHOTS, { recursive: true })

const fixturePath = process.env.FERRY_FIXTURE
if (!fixturePath) {
    console.error('缺少 FERRY_FIXTURE 环境变量，先运行 verify/verify-m4-browser.cmd')
    process.exit(1)
}
const fixture = JSON.parse(fs.readFileSync(fixturePath, 'utf8'))

function resolveBrowserPath() {
    const explicit = process.env.FERRY_CHROME || process.env.CHROME_PATH
    if (explicit) return explicit
    const edges = [
        'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
        'C:/Program Files/Microsoft/Edge/Application/msedge.exe'
    ]
    const found = edges.find((candidate) => fs.existsSync(candidate))
    return found || chromePath()
}

let failed = 0
function check(label, actual, expected) {
    const ok = JSON.stringify(actual) === JSON.stringify(expected)
    console.log(`${ok ? 'PASS' : 'FAIL'} ${label}  (got ${JSON.stringify(actual)}, want ${JSON.stringify(expected)})`)
    if (!ok) failed += 1
}

function checkContains(label, actual, expectedText) {
    const ok = String(actual).includes(expectedText)
    console.log(`${ok ? 'PASS' : 'FAIL'} ${label}  (contains ${JSON.stringify(expectedText)})`)
    if (!ok) failed += 1
}

function checkNonEmpty(label, actual) {
    const value = String(actual == null ? '' : actual).trim()
    const ok = value !== '' && value !== '—'
    console.log(`${ok ? 'PASS' : 'FAIL'} ${label}  (got ${JSON.stringify(value)})`)
    if (!ok) failed += 1
}

let browser
try {
    const launchOptions = { headless: true }
    const executablePath = resolveBrowserPath()
    if (executablePath) launchOptions.executablePath = executablePath
    browser = await chromium.launch(launchOptions)
    const context = await browser.newContext({ viewport: { width: 1400, height: 900 } })
    const page = await context.newPage()
    const errors = []
    page.on('pageerror', (error) => errors.push(String(error)))
    page.on('console', (message) => {
        if (message.type() === 'error' && !/favicon/i.test(message.text())) {
            errors.push(message.text())
        }
    })

    const isRequest = (method, re) => (response) =>
        response.request().method() === method && re.test(new URL(response.url()).pathname)

    async function login(username, password) {
        await page.goto(`${BASE}/#/login`)
        await page.getByPlaceholder('用户名').fill(username)
        await page.getByPlaceholder('密码').fill(password)
        const responsePromise = page.waitForResponse(isRequest('POST', /^\/api\/auth\/login$/))
        await page.getByRole('button', { name: '登录' }).click()
        const response = await responsePromise
        if (response.status() !== 200) {
            throw new Error(`login failed for ${username}: HTTP ${response.status()}`)
        }
        await page.waitForFunction(() => location.hash !== '#/login', null, { timeout: 10000 })
    }

    async function logout() {
        await page.locator('.user').click()
        await page.getByText('退出登录', { exact: true }).click()
        await page.waitForFunction(() => location.hash === '#/login', null, { timeout: 10000 })
    }

    async function chooseSelectItem(selector, text) {
        await page.locator(selector).click()
        await page.locator('.el-select-dropdown__item:visible').filter({ hasText: text }).first().click()
    }

    // 1. Seller shortcuts and schedule selection.
    await login(fixture.sellerUsername, fixture.sellerPassword)
    await page.goto(`${BASE}/#/seller/check-in`)
    const input = page.locator('.checkin-input input')
    await input.waitFor({ timeout: 15000 })
    await page.waitForFunction(
        () => document.activeElement === document.querySelector('.checkin-input input'),
        null,
        { timeout: 10000 }
    )
    check('售票员进入检票页后主输入框自动聚焦', await input.evaluate((el) => document.activeElement === el), true)
    await page.keyboard.press('F2')
    await page.waitForFunction(() => location.hash === '#/seller/sell', null, { timeout: 10000 })
    check('F2 跳转售票台', await page.evaluate(() => location.hash), '#/seller/sell')
    await page.goto(`${BASE}/#/seller/check-in`)
    await input.waitFor({ timeout: 10000 })
    await input.evaluate((el) => el.blur())
    await page.keyboard.press('F3')
    await page.waitForFunction(
        () => document.activeElement === document.querySelector('.checkin-input input'),
        null,
        { timeout: 10000 }
    )
    check('F3 重新聚焦主输入框', await input.evaluate((el) => document.activeElement === el), true)
    await page.screenshot({ path: `${SHOTS}/m4-01-checkin-focus.png` })

    const scheduleOption = `#${fixture.scheduleId}`
    await chooseSelectItem('.schedule-select', scheduleOption)
    checkContains('班次下拉选中 fixture 班次', await page.locator('.schedule-select').innerText(), scheduleOption)

    // 2. Enter preview, then Enter submit.
    await input.fill(String(fixture.ticketIdA))
    const previewResponsePromise = page.waitForResponse(isRequest('GET', /^\/api\/seller\/check-ins\/preview$/))
    await input.press('Enter')
    const previewResponse = await previewResponsePromise
    check('第一次 Enter 预览 HTTP 200', previewResponse.status(), 200)
    await page.getByText(String(fixture.ticketIdA), { exact: false }).first().waitFor({ timeout: 10000 })
    const submitResponsePromise = page.waitForResponse(isRequest('POST', /^\/api\/seller\/check-ins$/))
    await input.press('Enter')
    const submitResponse = await submitResponsePromise
    check('第二次 Enter 检票 HTTP 200', submitResponse.status(), 200)
    const successFeedback = page.locator('.checkin-feedback.is-success')
    await successFeedback.waitFor({ timeout: 10000 })
    checkContains('检票成功反馈', await successFeedback.innerText(), '检票成功（共 1 张）')
    await page.screenshot({ path: `${SHOTS}/m4-02-checkin-success.png` })

    // 3. Repeat the same ticket: preview and explicit submit produce failure feedback.
    await input.fill(String(fixture.ticketIdA))
    const repeatPreview = page.waitForResponse(isRequest('GET', /^\/api\/seller\/check-ins\/preview$/))
    await page.getByRole('button', { name: '查询预览' }).click()
    await repeatPreview
    await page.locator('.submit-button').click()
    const duplicateResponse = await page.waitForResponse(isRequest('POST', /^\/api\/seller\/check-ins$/))
    check('重复检票提交 HTTP 200', duplicateResponse.status(), 200)
    const failureFeedback = page.locator('.checkin-feedback.is-failure')
    await failureFeedback.waitFor({ timeout: 10000 })
    checkContains('重复检票失败反馈含已检票', await failureFeedback.innerText(), '已检票')
    await page.screenshot({ path: `${SHOTS}/m4-03-checkin-failure.png` })

    // 4. Summary, filters, pagination and privacy on the records page.
    await page.goto(`${BASE}/#/seller/check-ins?scheduleId=${fixture.scheduleId}`)
    const summaryText = page.locator('.summary-card')
    await summaryText.waitFor({ timeout: 15000 })
    const normalizedSummary = (await summaryText.innerText()).replace(/\s+/g, ' ')
    checkContains('汇总显示总有效票数 2', normalizedSummary, '总有效票数 2')
    checkContains('汇总显示已检票数 1', normalizedSummary, '已检票数 1')
    checkContains('汇总显示未检票数 1', normalizedSummary, '未检票数 1')

    const failedListPromise = page.waitForResponse((response) => {
        const url = new URL(response.url())
        return response.request().method() === 'GET'
            && url.pathname === '/api/seller/check-ins'
            && url.searchParams.get('status') === '失败'
    })
    await chooseSelectItem('.status-filter', '失败')
    await failedListPromise
    await page.waitForFunction(() => document.body.innerText.includes('已检票'), null, { timeout: 10000 })
    checkContains('失败筛选显示已检票原因', await page.locator('body').innerText(), '已检票')
    const successListPromise = page.waitForResponse((response) => {
        const url = new URL(response.url())
        return response.request().method() === 'GET'
            && url.pathname === '/api/seller/check-ins'
            && url.searchParams.get('status') === '成功'
    })
    await chooseSelectItem('.status-filter', '成功')
    await successListPromise
    await page.waitForFunction((ticketId) => document.body.innerText.includes(String(ticketId)),
        fixture.ticketIdA, { timeout: 10000 })
    checkContains('成功筛选显示 ticketIdA', await page.locator('body').innerText(), String(fixture.ticketIdA))
    check('检票记录分页器可见', await page.locator('.records-pagination').isVisible(), true)
    const recordsText = await page.locator('body').innerText()
    check('检票记录不泄露手机号', recordsText.includes(fixture.passengerPhone), false)
    check('检票记录不泄露身份证号', recordsText.includes(fixture.passengerIdCard), false)
    await page.screenshot({ path: `${SHOTS}/m4-04-checkin-records.png` })

    // 5. Passenger list and electronic-ticket detail.
    await logout()
    await login(fixture.username, fixture.password)
    await page.goto(`${BASE}/#/my-orders`)
    const orderCard = page.locator('.order')
        .filter({ hasText: String(fixture.ticketIdA) })
        .filter({ hasText: String(fixture.ticketIdB) })
        .first()
    await orderCard.waitFor({ timeout: 15000 })
    const orderText = await orderCard.innerText()
    checkContains('我的船票显示 ticketIdA', orderText, String(fixture.ticketIdA))
    checkContains('我的船票显示 ticketIdB', orderText, String(fixture.ticketIdB))
    checkContains('ticketIdA 显示已检票', orderText, '已检票')
    checkContains('ticketIdB 显示待检票', orderText, '待检票')

    const ticketRowA = page.locator('.el-table__row').filter({ hasText: String(fixture.ticketIdA) }).first()
    await ticketRowA.getByRole('button', { name: '电子票' }).click()
    const ticketDialog = page.locator('.el-dialog:visible').filter({ hasText: '电子票详情' }).last()
    await ticketDialog.waitFor({ timeout: 10000 })
    await ticketDialog.locator('.ticket-qr-svg').waitFor({ timeout: 10000 })
    check('电子票弹窗渲染 SVG 占位码', await ticketDialog.locator('.ticket-qr-svg').count(), 1)
    checkContains('SVG aria-label 含 ticketIdA',
        await ticketDialog.locator('.ticket-qr-svg').getAttribute('aria-label'), String(fixture.ticketIdA))
    await page.waitForFunction((ticketId) => {
        const dialogs = [...document.querySelectorAll('.el-dialog')]
        const dialog = dialogs.find((node) => (node.textContent || '').includes('电子票详情'))
        if (!dialog) return false
        const values = {}
        dialog.querySelectorAll('td.el-descriptions__label, th.el-descriptions__label').forEach((cell) => {
            const content = cell.nextElementSibling
            values[(cell.textContent || '').trim()] = content ? (content.textContent || '').trim() : ''
        })
        return (dialog.textContent || '').includes(String(ticketId))
            && values['座位号'] && values['座位号'] !== '—'
            && values['航线'] && values['航线'] !== '—'
            && values['船舶'] && values['船舶'] !== '—'
    }, fixture.ticketIdA, { timeout: 10000 })
    const detailText = await ticketDialog.innerText()
    checkContains('电子票弹窗含订单号', detailText, String(fixture.orderId))
    checkContains('电子票弹窗含已检票', detailText, '已检票')
    const detailFields = await ticketDialog.locator('.el-descriptions').evaluate((root) => {
        const values = {}
        root.querySelectorAll('td.el-descriptions__label, th.el-descriptions__label').forEach((cell) => {
            const content = cell.nextElementSibling
            values[(cell.textContent || '').trim()] = content ? (content.textContent || '').trim() : ''
        })
        return values
    })
    checkNonEmpty('电子票座位号非空', detailFields['座位号'])
    checkNonEmpty('电子票航线非空', detailFields['航线'])
    checkNonEmpty('电子票船舶非空', detailFields['船舶'])
    await page.screenshot({ path: `${SHOTS}/m4-05-ticket-detail.png` })
    await ticketDialog.getByRole('button', { name: '关闭' }).click()

    // 6. Cancelled-schedule refund banner on order detail.
    await page.goto(`${BASE}/#/orders/${fixture.cancelledOrderId}`)
    await page.waitForFunction((ticketId) => document.body.innerText.includes(String(ticketId)),
        fixture.cancelledTicketId, { timeout: 15000 })
    const cancelledText = await page.locator('body').innerText()
    checkContains('取消班次订单显示 cancelledTicketId', cancelledText, String(fixture.cancelledTicketId))
    checkContains('取消班次票状态已退票', cancelledText, '已退票')
    const cancelledRow = page.locator('.el-table__row')
        .filter({ hasText: String(fixture.cancelledTicketId) }).first()
    await cancelledRow.getByRole('button', { name: '电子票' }).click()
    const cancelledDialog = page.locator('.el-dialog:visible').filter({ hasText: '电子票详情' }).last()
    await cancelledDialog.waitFor({ timeout: 10000 })
    checkContains('取消班次电子票显示全额退款提示',
        await cancelledDialog.innerText(), '班次已取消，已全额退款')
    await page.screenshot({ path: `${SHOTS}/m4-06-cancelled-ticket.png` })
    await cancelledDialog.getByRole('button', { name: '关闭' }).click()

    // 7. No uncaught page errors or console errors.
    check('未捕获 JS/pageerror 与 console error', errors, [])
    await page.screenshot({ path: `${SHOTS}/m4-07-done.png` })
} catch (error) {
    failed += 1
    console.error('M4 browser acceptance crashed:', error)
} finally {
    if (browser) await browser.close()
}

if (failed) {
    console.error(`M4 browser acceptance failed: ${failed} check(s)`)
    process.exitCode = 1
} else {
    console.log('M4 browser acceptance passed')
}
