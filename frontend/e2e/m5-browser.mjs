// M5 browser acceptance: admin reports, seller performance and role guards.
import { chromium } from 'playwright'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromePath } from './chrome.mjs'

const BASE = process.env.FERRY_BASE || 'http://localhost:8089'
const SHOTS = process.env.FERRY_ARTIFACTS
    ? path.join(process.env.FERRY_ARTIFACTS, 'shots')
    : fileURLToPath(new URL('../../temporary/dbpractice-m5/shots', import.meta.url))
fs.mkdirSync(SHOTS, { recursive: true })

const fixturePath = process.env.FERRY_FIXTURE
if (!fixturePath) {
    console.error('缺少 FERRY_FIXTURE 环境变量，先运行 verify/verify-m5-browser.cmd')
    process.exit(1)
}
const fixture = JSON.parse(fs.readFileSync(fixturePath, 'utf8'))
const REPORT_PATHS = [
    '/api/admin/reports/overview',
    '/api/admin/reports/sales',
    '/api/admin/reports/occupancy',
    '/api/admin/reports/revenue',
    '/api/admin/reports/sellers'
]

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
let assertions = 0
function check(label, actual, expected) {
    assertions += 1
    const ok = JSON.stringify(actual) === JSON.stringify(expected)
    console.log(`${ok ? 'PASS' : 'FAIL'} ${label}  (got ${JSON.stringify(actual)}, want ${JSON.stringify(expected)})`)
    if (!ok) failed += 1
}

function checkContains(label, actual, expectedText) {
    assertions += 1
    const ok = String(actual).includes(expectedText)
    console.log(`${ok ? 'PASS' : 'FAIL'} ${label}  (contains ${JSON.stringify(expectedText)})`)
    if (!ok) failed += 1
}

let browser
let page
try {
    const launchOptions = { headless: true }
    const executablePath = resolveBrowserPath()
    if (executablePath) launchOptions.executablePath = executablePath
    browser = await chromium.launch(launchOptions)
    const context = await browser.newContext({ viewport: { width: 1400, height: 900 } })
    page = await context.newPage()
    const errors = []
    const apiFailures = []
    page.on('pageerror', (error) => errors.push(String(error)))
    page.on('console', (message) => {
        if (message.type() === 'error' && !/favicon/i.test(message.text())) {
            errors.push(message.text())
        }
    })
    page.on('response', (response) => {
        try {
            const url = new URL(response.url())
            if (url.pathname.startsWith('/api/') && response.status() >= 400) {
                apiFailures.push(`${response.status()} ${response.request().method()} ${url.pathname}${url.search}`)
            }
        } catch {
            // Ignore non-HTTP or malformed event URLs.
        }
    })

    const waitApi = (method, pathname, predicate = () => true) => page.waitForResponse((response) => {
        try {
            const url = new URL(response.url())
            return response.request().method() === method
                && url.pathname === pathname
                && predicate(url)
        } catch {
            return false
        }
    }, { timeout: 25000 })

    const waitReportSet = () => REPORT_PATHS.map((pathname) => waitApi('GET', pathname))

    const waitAdminData = async () => {
        await page.waitForFunction(() => {
            const cards = [...document.querySelectorAll('.kpi-grid .kpi-card')]
            return cards.length === 7
                && cards.every((card) => !(card.textContent || '').includes('—'))
                && !document.querySelector('.el-alert--error')
        }, null, { timeout: 25000 })
    }

    const snap = async (name, fullPage = true) => {
        await page.waitForTimeout(250)
        await page.screenshot({ path: path.join(SHOTS, name), animations: 'disabled', fullPage })
        console.log(`SHOT ${name}`)
    }

    async function login(username, password) {
        await page.goto(`${BASE}/#/login`)
        await page.getByPlaceholder('用户名').fill(username)
        await page.getByPlaceholder('密码').fill(password)
        const responsePromise = waitApi('POST', '/api/auth/login')
        await page.getByRole('button', { name: '登录' }).click()
        const response = await responsePromise
        check(`login ${username} HTTP 200`, response.status(), 200)
        await page.waitForFunction(() => location.hash !== '#/login', null, { timeout: 10000 })
    }

    async function logout() {
        await page.locator('.user').click()
        await page.getByText('退出登录', { exact: true }).click()
        await page.waitForFunction(() => location.hash === '#/login', null, { timeout: 10000 })
    }

    async function lastMenuText() {
        return (await page.locator('.aside .el-menu-item').last().innerText()).trim()
    }

    // 1. Admin dashboard, SQL-rendered KPIs and all five ECharts canvases.
    check('admin login uses fixture username', Boolean(fixture.adminUsername), true)
    await login(fixture.adminUsername, fixture.adminPassword)
    const aside = page.locator('.aside')
    const adminAsideText = await aside.innerText()
    checkContains('admin sidebar has 统计报表', adminAsideText, '统计报表')
    checkContains('admin sidebar has 个人业绩', adminAsideText, '个人业绩')
    checkContains('admin sidebar last item is 常用乘客', await lastMenuText(), '常用乘客')

    const initialReports = waitReportSet()
    await page.goto(`${BASE}/#/admin/reports`)
    const initialResponses = await Promise.all(initialReports)
    check('initial five report requests HTTP 200', initialResponses.map((response) => response.status()), [200, 200, 200, 200, 200])
    await waitAdminData()
    check('admin KPI card count', await page.locator('.kpi-grid .kpi-card').count(), 7)
    check('admin KPI placeholders absent', await page.locator('.kpi-grid .kpi-card').evaluateAll((cards) =>
        cards.every((card) => !(card.textContent || '').includes('—'))), true)
    await page.waitForFunction(() => document.querySelectorAll('.report-chart-canvas canvas').length === 5, null, { timeout: 20000 })
    const canvases = page.locator('.report-chart-canvas canvas')
    check('admin ECharts canvas count', await canvases.count(), 5)
    for (let index = 0; index < await canvases.count(); index += 1) {
        const box = await canvases.nth(index).boundingBox()
        check(`chart ${index + 1} width > 80`, Boolean(box && box.width > 80), true)
        check(`chart ${index + 1} height > 80`, Boolean(box && box.height > 80), true)
    }

    const waitOccupancySettled = async (expectedPage = null) => {
        await page.waitForFunction((targetPage) => {
            const table = document.querySelector('.occupancy-table')
            if (!table) return false
            const masks = [...table.querySelectorAll('.el-loading-mask')]
            if (masks.some((mask) => getComputedStyle(mask).display !== 'none')) return false
            if (table.querySelectorAll('.el-table__row').length === 0) return false
            if (targetPage !== null) {
                const active = document.querySelector('.occupancy-pagination .el-pager li.is-active')
                if (active && (active.textContent || '').trim() !== String(targetPage)) return false
            }
            return true
        }, expectedPage, { timeout: 15000 })
    }

    const getCurrentOccupancyPage = async () => {
        const active = page.locator('.occupancy-pagination .el-pager li.is-active').first()
        if (await active.count() === 0) return 1
        const parsed = Number((await active.innerText()).trim())
        return Number.isFinite(parsed) && parsed > 0 ? parsed : 1
    }

    const ensureOccupancyPageSize50 = async (contextLabel) => {
        await waitOccupancySettled()
        const pagination = page.locator('.occupancy-pagination')
        await pagination.waitFor({ state: 'visible', timeout: 15000 })
        const sizeLabelPattern = /^\s*50(\s*条\/页|\/page)?\s*$/
        const sizeTrigger = pagination.locator('.el-pagination__sizes .el-select__wrapper, .el-pagination__sizes .el-select').first()
        await sizeTrigger.waitFor({ state: 'visible', timeout: 10000 })
        const currentText = ((await sizeTrigger.innerText()) || '').trim()
        if (sizeLabelPattern.test(currentText)) return
        const sizeWait = waitApi('GET', '/api/admin/reports/occupancy', (url) => url.searchParams.get('size') === '50')
        await sizeTrigger.click()
        const option50 = page.locator('.el-select-dropdown:visible .el-select-dropdown__item')
            .filter({ hasText: sizeLabelPattern })
            .first()
        await option50.waitFor({ state: 'visible', timeout: 10000 })
        await option50.click()
        const sizeResp = await sizeWait
        check(`occupancy size=50 HTTP 200 (${contextLabel})`, sizeResp.status(), 200)
        await sizeResp.finished()
        await waitOccupancySettled(1)
    }

    const goToOccupancyFirstPage = async () => {
        const currentPage = await getCurrentOccupancyPage()
        if (currentPage === 1) return
        const firstBtn = page.locator('.occupancy-pagination .el-pager li.number').filter({ hasText: /^1$/ }).first()
        const firstWait = waitApi('GET', '/api/admin/reports/occupancy', (url) => url.searchParams.get('page') === '1')
        await firstBtn.click()
        const firstResp = await firstWait
        check('occupancy page 1 HTTP 200', firstResp.status(), 200)
        await firstResp.finished()
        await waitOccupancySettled(1)
    }

    const goToNextOccupancyPage = async () => {
        const nextBtn = page.locator('.occupancy-pagination button.btn-next').first()
        if (await nextBtn.count() === 0 || await nextBtn.isDisabled()) return false
        const nextPage = (await getCurrentOccupancyPage()) + 1
        const nextWait = waitApi('GET', '/api/admin/reports/occupancy', (url) => url.searchParams.get('page') === String(nextPage))
        await nextBtn.click()
        const nextResp = await nextWait
        check(`occupancy page ${nextPage} HTTP 200`, nextResp.status(), 200)
        await nextResp.finished()
        await waitOccupancySettled(nextPage)
        return true
    }

    const findOccupancyRow = async (label, buildLocator, { maxPages = 50, forbidText = null } = {}) => {
        await waitOccupancySettled()
        const assertForbiddenAbsent = async (pageNo) => {
            if (!forbidText) return
            const tableText = await page.locator('.occupancy-table').innerText()
            check(`${label} forbids unexpected row on page ${pageNo}`, tableText.includes(forbidText), false)
        }
        const initialPage = await getCurrentOccupancyPage()
        await assertForbiddenAbsent(initialPage)
        const onCurrent = buildLocator()
        if (await onCurrent.count() > 0) {
            return onCurrent.first()
        }
        if (initialPage !== 1) {
            await goToOccupancyFirstPage()
        }
        for (let step = 0; step < maxPages; step += 1) {
            const pageNo = await getCurrentOccupancyPage()
            await assertForbiddenAbsent(pageNo)
            const candidate = buildLocator()
            if (await candidate.count() > 0) {
                return candidate.first()
            }
            const moved = await goToNextOccupancyPage()
            if (!moved) break
        }
        throw new Error(`occupancy row not found within ${maxPages} pages: ${label}`)
    }

    await ensureOccupancyPageSize50('initial')

    const lowRow = await findOccupancyRow('low route 25.00% row', () =>
        page.locator('.occupancy-table .el-table__row.low-occupancy-row')
            .filter({ hasText: fixture.lowRouteName })
            .filter({ hasText: '25.00%' })
    )
    checkContains('low route row has warning label', await lowRow.innerText(), '低上座率预警')
    const lowCellBackground = await lowRow.locator('td.el-table__cell').first()
        .evaluate((cell) => getComputedStyle(cell).backgroundColor.replace(/\s+/g, ''))
    check('low route cell background', lowCellBackground, 'rgb(254,226,226)')

    const boundaryRow = await findOccupancyRow('low route 50.00% boundary row', () =>
        page.locator('.occupancy-table .el-table__row')
            .filter({ hasText: fixture.lowRouteName })
            .filter({ hasText: '50.00%' })
    )
    check('50% row boundary not low', (await boundaryRow.getAttribute('class') || '').split(/\s+/).includes('low-occupancy-row'), false)
    checkContains('50% row normal label', await boundaryRow.innerText(), '正常')

    const highRow = await findOccupancyRow('high route 100.00% row', () =>
        page.locator('.occupancy-table .el-table__row')
            .filter({ hasText: fixture.highRouteName })
            .filter({ hasText: '100.00%' })
    )
    check('high route row normal class', (await highRow.getAttribute('class') || '').split(/\s+/).includes('low-occupancy-row'), false)
    checkContains('high route row normal label', await highRow.innerText(), '正常')
    await snap('m5-01-admin-overview.png')

    // 2. Granularity, presets and dashboard interactions.
    const weekWaits = [
        waitApi('GET', '/api/admin/reports/sales', (url) => url.searchParams.get('granularity') === 'week'),
        waitApi('GET', '/api/admin/reports/revenue', (url) => url.searchParams.get('granularity') === 'week')
    ]
    await page.locator('.granularity-switch').getByText('按周', { exact: true }).click()
    const weekResponses = await Promise.all(weekWaits)
    check('week granularity requests HTTP 200', weekResponses.map((response) => response.status()), [200, 200])

    const sevenDayWaits = waitReportSet()
    await page.locator('.filter-card').getByRole('button', { name: '近 7 天', exact: true }).click()
    const sevenDayResponses = await Promise.all(sevenDayWaits)
    check('seven-day preset requests HTTP 200', sevenDayResponses.map((response) => response.status()), [200, 200, 200, 200, 200])
    await page.waitForTimeout(250)

    const thirtyDayWaits = waitReportSet()
    await page.locator('.filter-card').getByRole('button', { name: '近 30 天', exact: true }).click()
    const thirtyDayResponses = await Promise.all(thirtyDayWaits)
    check('thirty-day preset requests HTTP 200', thirtyDayResponses.map((response) => response.status()), [200, 200, 200, 200, 200])
    await waitAdminData()
    await ensureOccupancyPageSize50('after-30d-preset')

    const sortWait = waitApi('GET', '/api/admin/reports/occupancy', (url) => url.searchParams.get('sort') === 'desc')
    await page.locator('.occupancy-sort').getByText('高上座率优先', { exact: true }).click()
    const sortResp = await sortWait
    check('occupancy desc request HTTP 200', sortResp.status(), 200)
    await sortResp.finished()
    await waitOccupancySettled()

    const lowOnlyWait = waitApi('GET', '/api/admin/reports/occupancy', (url) => url.searchParams.get('onlyLowOccupancy') === 'true')
    await page.locator('.low-only-switch').click()
    const lowOnlyResp = await lowOnlyWait
    check('occupancy low-only request HTTP 200', lowOnlyResp.status(), 200)
    const lowOnlyBody = await lowOnlyResp.json()
    const lowOnlyItemsText = JSON.stringify((lowOnlyBody && lowOnlyBody.data && lowOnlyBody.data.schedules && lowOnlyBody.data.schedules.items) || [])
    check('occupancy low-only response excludes high route', lowOnlyItemsText.includes(fixture.highRouteName), false)
    await waitOccupancySettled(1)
    const lowOnlyRow = await findOccupancyRow(
        'low-only 25.00% row',
        () => page.locator('.occupancy-table .el-table__row.low-occupancy-row')
            .filter({ hasText: fixture.lowRouteName })
            .filter({ hasText: '25.00%' }),
        { maxPages: 50, forbidText: fixture.highRouteName }
    )
    checkContains('low-only row has warning label', await lowOnlyRow.innerText(), '低上座率预警')
    await snap('m5-02-admin-occupancy-low.png')

    const lowOffWait = waitApi('GET', '/api/admin/reports/occupancy', (url) => url.searchParams.get('onlyLowOccupancy') === 'false')
    await page.locator('.low-only-switch').click()
    check('occupancy low-only off request HTTP 200', (await lowOffWait).status(), 200)
    await page.waitForTimeout(250)

    await page.locator('.revenue-dimension').getByText('按船型', { exact: true }).click()
    await page.waitForFunction(({ fastType, luxuryType }) => {
        const grid = document.querySelector('.revenue-share-grid')
        const text = grid ? grid.innerText : ''
        const headers = [...(grid?.querySelectorAll('th') || [])].map((node) => (node.textContent || '').trim())
        return headers.includes('船型') && text.includes(fastType) && text.includes(luxuryType)
    }, { fastType: fixture.fastShipType, luxuryType: fixture.luxuryShipType }, { timeout: 15000 })
    await snap('m5-03-admin-revenue-shiptype.png')

    const sellersAllWait = waitApi('GET', '/api/admin/reports/sellers', (url) =>
        !url.searchParams.has('dateFrom') && !url.searchParams.has('dateTo'))
    await page.locator('.seller-range').getByText('累计全量', { exact: true }).click()
    check('sellers all request HTTP 200', (await sellersAllWait).status(), 200)
    checkContains('seller scope label cumulative', await page.locator('.seller-scope-label').innerText(), '累计全量')
    await page.waitForFunction((expectedValues) => {
        const table = document.querySelector('.seller-ranking')
        const text = table ? table.innerText : ''
        return expectedValues.every((value) => text.includes(value))
    }, [
        fixture.sellerUsername,
        fixture.sellerName,
        fixture.zeroSellerUsername,
        fixture.zeroSellerName,
        fixture.disabledSellerUsername,
        fixture.disabledSellerName,
        fixture.convertedSellerUsername,
        fixture.convertedSellerName
    ], { timeout: 15000 })
    check('sellers all fixture rows visible', true, true)
    await snap('m5-04-admin-sellers-all.png')

    const adminSensitiveText = await page.locator('body').innerText()
    const sensitiveValues = [
        ...(fixture.sensitivePhones || []),
        ...(fixture.sensitiveIdCards || []),
        ...(fixture.sensitiveHashes || [])
    ]
    check('admin page no sensitive values', sensitiveValues.some((value) => adminSensitiveText.includes(value)), false)
    check('admin page no BCrypt prefix', /\$2[abxy]\$/.test(adminSensitiveText), false)

    // 3. Admin personal performance is isolated to the logged-in account.
    const adminPerformanceWait = waitApi('GET', '/api/seller/performance')
    await page.goto(`${BASE}/#/seller/performance`)
    check('admin personal performance request HTTP 200', (await adminPerformanceWait).status(), 200)
    await page.locator('.admin-tip').waitFor({ timeout: 15000 })
    check('admin tip visible', await page.locator('.admin-tip').isVisible(), true)
    const adminAccountText = await page.locator('.account-card').innerText()
    checkContains('admin account card name', adminAccountText, fixture.adminName)
    checkContains('admin account card username', adminAccountText, fixture.adminUsername)
    await page.waitForFunction(() => {
        const summary = document.querySelector('.performance-summary')
        const text = summary ? summary.innerText.replace(/\s+/g, ' ') : ''
        return text.includes('累计订单数 1') && text.includes('区间订单数 1')
    }, null, { timeout: 15000 })
    check('admin personal order counts both 1', true, true)
    await snap('m5-05-admin-personal.png')

    // 4. Seller menu and personal performance.
    await logout()
    await login(fixture.sellerUsername, fixture.sellerPassword)
    const sellerAsideText = await page.locator('.aside').innerText()
    checkContains('seller sidebar has 个人业绩', sellerAsideText, '个人业绩')
    check('seller sidebar hides 统计报表', sellerAsideText.includes('统计报表'), false)
    checkContains('seller sidebar last item is 常用乘客', await lastMenuText(), '常用乘客')

    const sellerPerformanceWait = waitApi('GET', '/api/seller/performance')
    await page.goto(`${BASE}/#/seller/performance`)
    check('seller performance request HTTP 200', (await sellerPerformanceWait).status(), 200)
    await page.locator('.account-card').waitFor({ timeout: 15000 })
    const sellerPageText = await page.locator('body').innerText()
    checkContains('seller page renders account card', sellerPageText, fixture.sellerName)
    checkContains('seller page renders cumulative summary', sellerPageText, '累计汇总')
    checkContains('seller page renders period summary', sellerPageText, '区间汇总')
    await page.waitForFunction(() => {
        const canvas = document.querySelector('.report-chart-canvas canvas')
        if (!canvas) return false
        const rect = canvas.getBoundingClientRect()
        return rect.width > 80 && rect.height > 80
    }, null, { timeout: 15000 })
    check('seller trend chart non-empty', await page.locator('.report-chart-canvas canvas').count(), 1)
    checkContains('seller page has data table', sellerPageText, '按日业绩趋势')
    check('seller page no sensitive values', sensitiveValues.some((value) => sellerPageText.includes(value)), false)
    check('seller page no BCrypt prefix', /\$2[abxy]\$/.test(sellerPageText), false)
    await snap('m5-06-seller-performance.png')

    await page.goto(`${BASE}/#/admin/reports`)
    await page.waitForFunction(() => location.hash === '#/seller/sell', null, { timeout: 15000 })
    check('seller admin route guard', await page.evaluate(() => location.hash), '#/seller/sell')

    // 5. Passenger menu and guards.
    await logout()
    await login(fixture.passengerUsername, fixture.passengerPassword)
    const passengerAsideText = await page.locator('.aside').innerText()
    check('passenger sidebar hides 统计报表', passengerAsideText.includes('统计报表'), false)
    check('passenger sidebar hides 个人业绩', passengerAsideText.includes('个人业绩'), false)
    checkContains('passenger sidebar last item is 常用乘客', await lastMenuText(), '常用乘客')

    await page.goto(`${BASE}/#/admin/reports`)
    await page.waitForFunction(() => location.hash === '#/', null, { timeout: 15000 })
    check('passenger admin route guard', await page.evaluate(() => location.hash), '#/')
    await page.goto(`${BASE}/#/seller/performance`)
    await page.waitForFunction(() => location.hash === '#/', null, { timeout: 15000 })
    check('passenger seller route guard', await page.evaluate(() => location.hash), '#/')
    await snap('m5-07-passenger-guard.png')

    check('browser page/console errors empty', errors, [])
    check('browser API failures empty', apiFailures, [])
    console.log(`M5_BROWSER_ASSERTIONS | ${assertions}`)
} catch (error) {
    failed += 1
    console.error('M5 browser acceptance crashed:', error)
} finally {
    if (browser) await browser.close()
}

if (failed) {
    console.error(`M5 browser acceptance failed: ${failed} check(s)`)
    process.exitCode = 1
} else {
    console.log('M5 browser acceptance passed')
}
