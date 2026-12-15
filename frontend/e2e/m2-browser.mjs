/**
 * M2 真实浏览器验收：管理员依次进入 /admin/routes、/admin/ships、/admin/schedules，
 * 再从班次列表点击「详情」进入 #/admin/schedules/{id} 班次详情页。
 *
 * 断言：
 *   - 三个列表页的文档标题与 .page-title 都含对应关键词（航线 / 船舶 / 班次）
 *   - 列表表格已渲染且有数据行（database.sql 有种子数据）
 *   - 班次详情页 .page-title 为「班次详情」，航线/船舶/发船时间/票价等字段非空
 *     （P1-2 回归防线：后端详情是 {schedule, seats} 嵌套，前端若按扁平读取字段会全空）
 *   - 班次详情页座位图渲染出座位按钮，数量与列表返回的 totalSeats 一致
 *   - 全程无未捕获 JS 报错、无 HTTP >= 400 响应（favicon 除外），详情页这段同样覆盖
 *   - 可选：在班次页尝试打开「新建班次」对话框并尽力填票价（失败不阻塞）
 *
 * 用法：cd frontend && node e2e/m2-browser.mjs
 * 环境变量：FERRY_BASE（默认 http://localhost:8089）、FERRY_CHROME（Chrome 路径）、
 *           FERRY_ARTIFACTS（截图目录，默认 temporary/dbpractice-m2/shots）。
 */
import { chromium } from 'playwright'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromePath } from './chrome.mjs'

const BASE = process.env.FERRY_BASE || 'http://localhost:8089'
const SHOTS = process.env.FERRY_ARTIFACTS
    ? path.join(process.env.FERRY_ARTIFACTS, 'shots')
    : fileURLToPath(new URL('../../temporary/dbpractice-m2/shots', import.meta.url))
fs.mkdirSync(SHOTS, { recursive: true })

const failures = []

function check(label, actual, expected) {
    const ok = JSON.stringify(actual) === JSON.stringify(expected)
    console.log(`${ok ? '  PASS ' : '  FAIL '}${label}  (got ${JSON.stringify(actual)}, want ${JSON.stringify(expected)})`)
    if (!ok) failures.push(label)
}

// 非空文本断言：把实际文本打进日志，字段被读成空字符串时一目了然。
function checkNonEmpty(label, text) {
    const value = String(text == null ? '' : text).trim()
    const ok = value.length > 0
    console.log(`${ok ? '  PASS ' : '  FAIL '}${label}  (got ${JSON.stringify(value)})`)
    if (!ok) failures.push(label)
    return value
}

const browser = await chromium.launch({ headless: true, executablePath: chromePath() })
const context = await browser.newContext({ viewport: { width: 1400, height: 900 } })
const page = await context.newPage()

// 收集页面自身的报错：JS 异常 + console error + 4xx/5xx 响应（favicon 不算）。
const errors = []
page.on('pageerror', (e) => errors.push(String(e)))
page.on('console', (m) => {
    if (m.type() === 'error' && !/favicon/.test(m.text())) errors.push(m.text())
})
page.on('response', (r) => {
    if (r.status() >= 400 && !r.url().includes('favicon')) {
        errors.push(`HTTP ${r.status()} ${r.url()}`)
    }
})

console.log(`=== M2 真实浏览器验收 base=${BASE} ===`)

// 管理员登录（走 CSRF：前端首屏会先取令牌）
await page.goto(`${BASE}/#/login`, { waitUntil: 'networkidle' })
await page.getByPlaceholder('用户名').fill('admin')
await page.getByPlaceholder('密码').fill('admin123')
await page.getByRole('button', { name: '登录' }).click()
await page.waitForFunction(() => window.location.hash.startsWith('#/admin'), null, { timeout: 10000 })
    .catch(() => {})
check('管理员登录后落 /admin', (await page.evaluate(() => window.location.hash)).startsWith('#/admin'), true)

const pages = [
    { hash: '#/admin/routes', keyword: '航线', label: '航线管理', shot: 'm2-01-routes.png' },
    { hash: '#/admin/ships', keyword: '船舶', label: '船舶管理', shot: 'm2-02-ships.png' },
    { hash: '#/admin/schedules', keyword: '班次', label: '班次管理', shot: 'm2-03-schedules.png' },
    { hash: '#/admin/ports', keyword: '港口', label: '港口空闲船只', shot: 'm2-06-idle-ships.png' },
    { hash: '#/admin/route-fares', keyword: '票价', label: '票价标准', shot: 'm2-07-route-fares.png' }
]

for (const p of pages) {
    console.log(`\n[${p.label}] ${p.hash}`)
    await page.goto(`${BASE}/${p.hash}`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(800)

    // 文档标题（路由 meta.title + 系统名）
    check(`${p.label} 文档标题含「${p.keyword}」`, (await page.title()).includes(p.keyword), true)
    // 页面正文标题：body 非空不算证据，必须有 .page-title
    const titleText = (await page.locator('.page-title').first().innerText().catch(() => '')).trim()
    check(`${p.label} 页面标题含「${p.keyword}」`, titleText.includes(p.keyword), true)
    // 表格渲染
    check(`${p.label} 表格已渲染`, (await page.locator('.el-table').count()) >= 1, true)
    check(`${p.label} 表格有数据行`, (await page.locator('.el-table__row').count()) >= 1, true)

    await page.screenshot({ path: path.join(SHOTS, p.shot), fullPage: true })
}

// ---------- 港口空闲船只页（§8.7）：分组表 + 示意地图 ----------
console.log('\n[港口空闲船只] #/admin/ports 地图')
await page.goto(`${BASE}/#/admin/ports`, { waitUntil: 'networkidle' })
await page.waitForTimeout(800)
check('港口空闲船只页渲染示意地图 SVG', (await page.locator('.port-map svg').count()) >= 1, true)
const mapLegend = (await page.locator('.port-map .legend').innerText().catch(() => '')).trim()
check('示意图图例含「空闲可排班」', mapLegend.includes('空闲可排班'), true)
check('示意图图例含「在途」', mapLegend.includes('在途'), true)

// ---------- 航线：新增航线的港口下拉应给出已有港口，避免地图出现近似重复节点 ----------
console.log('\n[航线] 新增航线港口下拉')
await page.goto(`${BASE}/#/admin/routes`, { waitUntil: 'networkidle' })
await page.waitForTimeout(600)
await page.getByRole('button', { name: '新增航线' }).click()
const routeDialog = page.locator('.el-dialog:visible').first()
await routeDialog.waitFor({ timeout: 5000 })
await routeDialog.locator('.el-select').first().click()
await page.waitForTimeout(400)
const portOptionTexts = (await page.locator('.el-select-dropdown__item:visible').allInnerTexts()).map(t => t.trim())
check('出发港下拉包含已有港口广州港', portOptionTexts.includes('广州港'), true)
check('出发港下拉包含已有港口澳门港', portOptionTexts.includes('澳门港'), true)
await routeDialog.getByRole('button', { name: '取消' }).click().catch(() => {})
await page.waitForTimeout(300)
// ---------- 票价标准（§8.8）：选航线后自动带入默认票价 ----------
console.log('\n[票价标准] 排班弹窗自动带入')
await page.goto(`${BASE}/#/admin/schedules`, { waitUntil: 'networkidle' })
await page.waitForTimeout(600)
await page.getByRole('button', { name: '新增班次' }).click()
const fareDialog = page.locator('.el-dialog:visible').first()
await fareDialog.waitFor({ timeout: 5000 })
await fareDialog.locator('.el-select').first().click()
await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '广州-香港' }).first().click()
await page.waitForTimeout(800)
const autoPrice = await fareDialog.locator('.el-input-number input').first().inputValue().catch(() => '')
check('新增班次选航线后自动带入标准价 150', Number(autoPrice), 150)
const fareHint = await fareDialog.locator('.arrive-tip').filter({ hasText: '票价标准' }).first().innerText().catch(() => '')
check('弹窗提示标准价来源', fareHint.includes('标准价'), true)
await fareDialog.getByRole('button', { name: '取消' }).click().catch(() => {})
await page.waitForTimeout(300)

// ---------- 船舶定位港（§8.3）：新增船舶弹窗必须有定位港 ----------
console.log('\n[船舶] 新增船舶定位港')
await page.goto(`${BASE}/#/admin/ships`, { waitUntil: 'networkidle' })
await page.waitForTimeout(700)
await page.getByRole('button', { name: '新增船舶' }).click()
const shipDialog = page.locator('.el-dialog:visible').first()
await shipDialog.waitFor({ timeout: 5000 })
check('新增船舶弹窗有定位港输入', (await shipDialog.locator('input[placeholder="如：广州港"]').count()) >= 1, true)
const shipSeatButtons = shipDialog.locator('.seat-map button.seat')
check('新增船舶弹窗座位图座位数为 120', await shipSeatButtons.count(), 120)
const firstShipSeat = shipSeatButtons.first()
check('新增船舶座位初始为可选', ((await firstShipSeat.getAttribute('class')) || '').includes('s-可选'), true)
await firstShipSeat.click()
await page.waitForTimeout(150)
check('点击座位后变为不可用', ((await firstShipSeat.getAttribute('class')) || '').includes('s-不可用'), true)
await firstShipSeat.click()
await page.waitForTimeout(150)
check('再次点击座位恢复可选', ((await firstShipSeat.getAttribute('class')) || '').includes('s-可选'), true)
await shipDialog.getByRole('button', { name: '取消' }).click().catch(() => {})
await page.waitForTimeout(300)

// ---------- 班次详情页（P1-2 回归防线：契约是 data = {schedule, seats} 嵌套） ----------
// 前端若按扁平读取（data.id / data.routeName ...），详情页字段会长成空文本，下面的非空断言必须失败。
console.log('\n[班次详情页] #/admin/schedules/{id}')

// 先取一个真实 id：页面内 fetch 走同源请求，自动带登录 Cookie（不另起 HTTP 客户端）。
const listProbe = await page.evaluate(async () => {
    const res = await fetch('/api/admin/schedules?page=1&size=1', { credentials: 'same-origin' })
    const body = await res.json().catch(() => null)
    return { status: res.status, body }
})
const firstSchedule = listProbe.body && listProbe.body.data && (listProbe.body.data.items || [])[0]
const scheduleId = firstSchedule && firstSchedule.id
check('班次列表接口返回可用的真实班次 id', Number.isInteger(scheduleId), true)

const errorsBeforeDetail = errors.length
if (!Number.isInteger(scheduleId)) {
    failures.push('班次详情页用例无法开始：GET /api/admin/schedules?size=1 没有返回真实班次 id')
} else {
    // 优先从班次列表页点击第一行的「详情」进入；点击失败则直接导航，保证详情断言仍被执行。
    let navigated = false
    try {
        await page.goto(`${BASE}/#/admin/schedules`, { waitUntil: 'networkidle' })
        await page.waitForTimeout(500)
        const detailBtn = page.locator('.el-table__row').first().getByRole('button', { name: '详情' })
        const hasBtn = (await detailBtn.count()) >= 1
        check('班次列表行有「详情」按钮', hasBtn, true)
        if (hasBtn) {
            await detailBtn.first().click()
            navigated = await page
                .waitForFunction((id) => window.location.hash === `#/admin/schedules/${id}`, scheduleId, { timeout: 10000 })
                .then(() => true)
                .catch(() => false)
            check('从班次列表点击「详情」进入 #/admin/schedules/{id}', navigated, true)
        }
    } catch (e) {
        console.log('  INFO 列表页点击「详情」失败，改为直接导航: ' + (e && e.message ? e.message : e))
    }
    if (!navigated) {
        await page.goto(`${BASE}/#/admin/schedules/${scheduleId}`, { waitUntil: 'networkidle' })
    }

    // 等详情字段区与标题就位（路由懒加载 + 详情请求都是异步的）。
    const descShown = await page.locator('.el-descriptions').first()
        .waitFor({ timeout: 10000 }).then(() => true).catch(() => false)
    check('班次详情页渲染出详情字段区', descShown, true)
    await page.waitForFunction(() => {
        const el = document.querySelector('.page-title')
        return !!el && (el.textContent || '').trim() === '班次详情'
    }, null, { timeout: 10000 }).catch(() => {})
    await page.waitForFunction(() => document.title.includes('班次详情'), null, { timeout: 5000 }).catch(() => {})

    check('班次详情页文档标题含「班次详情」', (await page.title()).includes('班次详情'), true)
    const detailTitle = (await page.locator('.page-title').first().innerText().catch(() => '')).trim()
    check('班次详情页 .page-title 为「班次详情」', detailTitle, '班次详情')

    // el-descriptions（border 模式）里每个 label 单元格紧跟同一行的 content 单元格，按 label 建映射。
    const desc = await page.evaluate(() => {
        const out = {}
        document.querySelectorAll('td.el-descriptions__label, th.el-descriptions__label').forEach((cell) => {
            const content = cell.nextElementSibling
            out[(cell.textContent || '').trim()] = content ? (content.textContent || '').trim() : ''
        })
        return out
    })
    const field = (name) => String(desc[name] == null ? '' : desc[name]).trim()

    checkNonEmpty('详情页「航线」非空', field('航线'))
    checkNonEmpty('详情页「船舶」非空', field('船舶'))
    checkNonEmpty('详情页「发船时间」非空', field('发船时间'))
    checkNonEmpty('详情页「出发港」非空', field('出发港'))
    checkNonEmpty('详情页「到达港」非空', field('到达港'))
    checkNonEmpty('详情页「票价」非空', field('票价'))
    check('详情页「票价」含数字（扁平读取只会剩「元」）', /\d/.test(field('票价')), true)
    check('详情页「班次 ID」与列表返回一致', field('班次 ID'), String(firstSchedule.id))
    check('详情页「航线」与列表返回一致', field('航线'),
        String(firstSchedule.routeName == null ? '' : firstSchedule.routeName))
    check('详情页「船舶」与列表返回一致', field('船舶'),
        String(firstSchedule.shipName == null ? '' : firstSchedule.shipName))

    // 座位图：SeatMap 渲染 button.seat，座号规则是 1-2 个大写字母 + 1-4 数字（database.sql CHECK）。
    const seatButtons = page.locator('.seat-map button.seat')
    const seatCount = await seatButtons.count()
    check('班次详情页座位图渲染出座位按钮', seatCount >= 1, true)
    const seatNos = (await seatButtons.allInnerTexts()).map((t) => t.trim())
    check('班次详情页座位按钮座号格式合法（如 A1）',
        seatNos.length > 0 && seatNos.every((t) => /^[A-Z]{1,2}[1-4]$/.test(t)), true)
    check('班次详情页座位按钮数 == 列表返回的 totalSeats', seatCount, Number(firstSchedule.totalSeats))

    await page.screenshot({ path: path.join(SHOTS, 'm2-05-schedule-detail.png'), fullPage: true })
    // 详情页这段也必须纳入「无 JS 报错 / 无 >=400 响应」断言（末尾还有一次全程断言）。
    check('班次详情页无 JS 报错 / 无 >=400 响应', errors.slice(errorsBeforeDetail), [])
}

// 可选：在班次页尝试打开「新建班次」对话框并尽量填一条（失败不阻塞整体结果）
console.log('\n[可选] 班次页新建对话框')
try {
    await page.goto(`${BASE}/#/admin/schedules`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(500)
    const addBtn = page.getByRole('button', { name: /新增班次|新建班次|新增|新建/ }).first()
    if (await addBtn.count()) {
        await addBtn.click()
        const dialog = page.locator('.el-dialog:visible').first()
        await dialog.waitFor({ timeout: 5000 })
        console.log('  INFO 新建班次对话框已打开')
        // 尽力填写：票价（el-input-number）+ 发船时间（datetime 选择器的输入框），仅作可选
        const priceInput = dialog.locator('.el-input-number input, input[placeholder*="票价"]').first()
        if (await priceInput.count()) await priceInput.fill('150').catch(() => {})
        const timeInput = dialog.locator('input[placeholder="选择发船时间"], input[placeholder*="发船"]').first()
        if (await timeInput.count()) {
            const tomorrow = new Date(Date.now() + 24 * 3600 * 1000)
            const pad = (n) => String(n).padStart(2, '0')
            const text = `${tomorrow.getFullYear()}-${pad(tomorrow.getMonth() + 1)}-${pad(tomorrow.getDate())} 08:00:00`
            await timeInput.fill(text).catch(() => {})
        }
        await page.screenshot({ path: path.join(SHOTS, 'm2-04-schedule-dialog.png'), fullPage: true })
        // 关闭对话框，避免影响后续（不提交，避免制造脏数据）
        const cancel = dialog.getByRole('button', { name: /取消|关闭/ }).first()
        if (await cancel.count()) await cancel.click()
    } else {
        console.log('  INFO 未找到新增按钮，跳过可选对话框检查')
    }
} catch (e) {
    console.log('  INFO 可选对话框检查跳过: ' + (e && e.message ? e.message : e))
}

// ---------- 三端实时航线图权限与渲染验证（§8.7.2 / §8.7.3） ----------
console.log('\n[售票端航线态势] #/seller/ports')
await page.goto(`${BASE}/#/seller/ports`, { waitUntil: 'networkidle' })
await page.waitForTimeout(700)
check('售票端航线态势渲染地图 SVG', (await page.locator('.port-map svg').count()) >= 1, true)
await page.screenshot({ path: path.join(SHOTS, 'm2-08-seller-ports.png'), fullPage: true })

console.log('\n[乘客端航线地图] #/ports')
await page.goto(`${BASE}/#/ports`, { waitUntil: 'networkidle' })
await page.waitForTimeout(700)
check('乘客端航线地图渲染地图 SVG', (await page.locator('.port-map svg').count()) >= 1, true)
await page.screenshot({ path: path.join(SHOTS, 'm2-09-passenger-ports.png'), fullPage: true })

check('浏览器无 JS 报错 / 无 >=400 响应', errors, [])

await browser.close()

console.log('\n=== 结果 ===')
if (failures.length) {
    console.log(`失败 ${failures.length} 项:`)
    failures.forEach((f) => console.log('  -', f))
    process.exit(1)
}
console.log('全部通过')
