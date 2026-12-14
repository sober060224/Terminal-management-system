/**
 * M1B 真实浏览器验收：管理员用户管理页、编辑表单约束和三端个人中心。
 *
 * 用法：node frontend/e2e/m1b-browser.mjs   （后端地址用环境变量 FERRY_BASE 覆盖）
 */
import { chromium } from 'playwright'
import { chromePath } from './chrome.mjs'

const BASE = process.env.FERRY_BASE || 'http://localhost:8089'
const failures = []

function check(label, actual, expected) {
    const ok = JSON.stringify(actual) === JSON.stringify(expected)
    console.log(`${ok ? '  PASS ' : '  FAIL '}${label}  (got ${JSON.stringify(actual)}, want ${JSON.stringify(expected)})`)
    if (!ok) failures.push(label)
}

function watch(page) {
    const errors = []
    page.on('pageerror', (error) => errors.push(String(error)))
    page.on('console', (message) => {
        if (message.type() === 'error' && !message.text().includes('favicon')) errors.push(message.text())
    })
    page.on('response', (response) => {
        if (response.status() >= 400 && !response.url().includes('favicon')) {
            errors.push(`HTTP ${response.status()} ${response.url()}`)
        }
    })
    return errors
}

async function login(page, username, password, expectedHash) {
    await page.getByPlaceholder('用户名').fill(username)
    await page.getByPlaceholder('密码').fill(password)
    await page.getByRole('button', { name: '登录' }).click()
    await page.waitForFunction((hash) => window.location.hash === hash, expectedHash, { timeout: 10000 })
}

const browser = await chromium.launch({ executablePath: chromePath() })
console.log(`=== M1B 真实浏览器验收 base=${BASE} ===`)

console.log('\n[管理员用户管理]')
{
    const context = await browser.newContext()
    const page = await context.newPage()
    const errors = watch(page)
    await page.goto(`${BASE}/#/login`, { waitUntil: 'networkidle' })
    await login(page, 'admin', 'admin123', '#/admin/users')
    await page.goto(`${BASE}/#/admin/users`, { waitUntil: 'networkidle' })
    // 只等 .crumb 可见是不够的：上一个路由（#/admin）的 .crumb 本来就可见，
    // 会读到「管理后台」导致假失败。先等 hash 真正切到目标路由。
    await page.waitForFunction(() => window.location.hash === '#/admin/users', null, { timeout: 10000 })
    await page.locator('.crumb').waitFor({ state: 'visible' })
    check('用户管理页标题', (await page.locator('.crumb').innerText()).trim(), '用户管理')
    check('用户表格存在', await page.locator('.el-table').isVisible(), true)
    check('分页控件存在', await page.locator('.el-pagination').isVisible(), true)

    await page.getByPlaceholder('用户名子串').fill('seller1')
    await Promise.all([
        page.waitForResponse((response) =>
            response.url().includes('/api/admin/users') &&
            response.url().includes('username=seller1') &&
            response.status() === 200),
        page.getByRole('button', { name: '查询' }).click()
    ])
    await page.waitForFunction(() =>
        document.querySelector('.el-table')?.innerText.includes('seller1'))
    check('用户名筛选命中 seller1', (await page.locator('.el-table').innerText()).includes('seller1'), true)
    await page.getByRole('button', { name: '编辑' }).first().click()
    const dialog = page.locator('.el-dialog').filter({ hasText: '编辑用户' })
    await dialog.waitFor({ state: 'visible' })
    check('编辑时用户名输入框禁用', await dialog.locator('input').first().isDisabled(), true)
    await dialog.getByRole('button', { name: '取消' }).click()

    await page.locator('.user').click()
    await page.getByText('个人中心', { exact: true }).click()
    await page.waitForFunction(() => window.location.hash === '#/admin/profile')
    check('管理员个人中心路由', await page.evaluate(() => window.location.hash), '#/admin/profile')
    check('管理员个人中心显示身份证号', (await page.locator('body').innerText()).includes('身份证号'), true)
    check('管理员个人中心显示修改密码', (await page.locator('body').innerText()).includes('修改密码'), true)
    check('用户管理页无 JS/HTTP 错误', errors, [])
    await context.close()
}

for (const item of [
    { username: 'seller1', password: 'seller123', route: '#/seller/profile', landing: '#/seller/sell', label: '售票员' },
    { username: 'passenger1', password: '123456', route: '#/profile', landing: '#/', label: '乘客' }
]) {
    console.log(`\n[${item.label}个人中心]`)
    const context = await browser.newContext()
    const page = await context.newPage()
    const errors = watch(page)
    await page.goto(`${BASE}/#/login`, { waitUntil: 'networkidle' })
    await login(page, item.username, item.password, item.landing)
    await page.goto(`${BASE}/${item.route}`, { waitUntil: 'networkidle' })
    await page.locator('.profile-page').waitFor({ state: 'visible' })
    check('个人中心路由', await page.evaluate(() => window.location.hash), item.route)
    const text = await page.locator('.profile-page').innerText()
    check('个人中心显示本人身份证号', text.includes('身份证号'), true)
    check('个人中心显示修改资料', text.includes('修改资料'), true)
    check('个人中心无 JS/HTTP 错误', errors, [])
    await context.close()
}

await browser.close()
console.log('\n=== 结果 ===')
if (failures.length) {
    console.log(`失败 ${failures.length} 项`)
    for (const failure of failures) console.log('  -', failure)
    process.exitCode = 1
} else {
    console.log('全部通过')
}
