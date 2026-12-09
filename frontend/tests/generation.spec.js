import { randomBytes } from 'node:crypto'
import { test, expect } from '@playwright/test'

const password = randomBytes(24).toString('hex')

async function canvasFile(page, name = 'lantern.png') {
  const dataUrl = await page.evaluate(() => {
    const canvas = document.createElement('canvas'); canvas.width = 1; canvas.height = 1
    const context = canvas.getContext('2d'); context.fillStyle = '#d06c4b'; context.fillRect(0, 0, 1, 1)
    return canvas.toDataURL('image/png')
  })
  return { name, mimeType: 'image/png', buffer: Buffer.from(dataUrl.split(',')[1], 'base64') }
}

async function registerAndLogin(page, username) {
  await page.goto('/register')
  await page.getByLabel('用户名', { exact: true }).fill(username)
  await page.getByLabel('密码', { exact: true }).fill(password)
  await page.getByRole('button', { name: '注册', exact: true }).click()
  await expect(page.getByRole('status')).toHaveText('注册成功，请登录。')
  await page.getByLabel('用户名', { exact: true }).fill(username)
  await page.getByLabel('密码', { exact: true }).fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByTestId('identity')).toHaveText(username)
}

async function uploadAndWait(page, file) {
  await page.getByLabel('选择图片', { exact: true }).setInputFiles(file)
  await page.getByRole('button', { name: '上传图片', exact: true }).click()
  await expect(page.locator('.upload-item')).toHaveCount(1)
  await page.getByRole('button', { name: '生成模拟故事', exact: true }).click()
  await expect(page.locator('.mock-job').first()).toHaveAttribute('data-status', 'SUCCEEDED', { timeout: 10000 })
}

test('two accounts get isolated persisted mock stories and can read six scenes to the ending', async ({ browser, baseURL }, info) => {
  const contextA = await browser.newContext({ baseURL, viewport: { width: 1366, height: 900 } })
  const contextB = await browser.newContext({ baseURL, viewport: { width: 320, height: 720 } })
  const external = new Set()
  for (const context of [contextA, contextB]) context.on('request', request => {
    if (new URL(request.url()).origin !== new URL(baseURL).origin) external.add(request.url())
  })
  const pageA = await contextA.newPage()
  const pageB = await contextB.newPage()
  const userA = `mock_a_${randomBytes(5).toString('hex')}`
  const userB = `mock_b_${randomBytes(5).toString('hex')}`
  try {
    await Promise.all([registerAndLogin(pageA, userA), registerAndLogin(pageB, userB)])
    const fileA = await canvasFile(pageA, 'a.png')
    const fileB = await canvasFile(pageB, 'b.png')
    await Promise.all([
      uploadAndWait(pageA, fileA),
      uploadAndWait(pageB, fileB),
    ])

    const jobsA = await pageA.request.get('/api/generation')
    const jobsB = await pageB.request.get('/api/generation')
    expect(jobsA.status()).toBe(200)
    expect(jobsB.status()).toBe(200)
    const listA = await jobsA.json()
    const listB = await jobsB.json()
    expect(listA).toHaveLength(1)
    expect(listB).toHaveLength(1)
    expect(listA[0].mode).toBe('MOCK')
    expect(listA[0].status).toBe('SUCCEEDED')
    expect(listA[0].completedStages).toBe(7)
    expect(listA[0].errorCode).toBeNull()
    expect(listB[0].id).not.toBe(listA[0].id)

    const foreign = await pageB.request.get(`/api/generation/${listA[0].id}/story`)
    expect(foreign.status()).toBe(404)
    const csrf = await pageA.evaluate(() => decodeURIComponent(document.cookie.split('; ').find(item => item.startsWith('XSRF-TOKEN=')).split('=')[1]))
    const duplicate = await pageA.request.post('/api/generation', { data: { uploadId: listA[0].uploadId, mode: 'MOCK' }, headers: { 'X-XSRF-TOKEN': csrf } })
    expect(duplicate.status()).toBe(200)
    expect((await duplicate.json()).job.id).toBe(listA[0].id)

    await pageA.reload()
    await expect(pageA.locator('.mock-job').first()).toHaveAttribute('data-status', 'SUCCEEDED')
    await expect(pageA.getByText('质量：MOCK 检查已通过 · 修正 0/2')).toBeVisible()
    await pageA.getByRole('button', { name: '查看质量报告' }).click()
    const report = pageA.getByRole('region', { name: '质量报告' })
    await expect(report.getByText('规则检查')).toBeVisible()
    await expect(report.getByText('MOCK 语义检查')).toBeVisible()
    await pageA.getByRole('button', { name: '进入舞台' }).click()
    await expect(pageA.locator('.mock-stage')).toBeVisible()
    await expect(pageA.locator('.mock-scene-title')).toContainText('雾中来信')
    await expect(pageA.getByText('模拟作品')).toBeVisible()
    await expect(pageA.locator('.mock-backdrop')).toHaveJSProperty('naturalWidth', 1200)
    await expect(pageA.locator('.mock-character')).toHaveJSProperty('naturalWidth', 300)
    await pageA.locator('.mock-stage').screenshot({ path: info.outputPath('stage-desktop.png') })

    for (let i = 0; i < 11; i++) await pageA.getByRole('button', { name: '继续' }).click()
    await expect(pageA.locator('.mock-scene-title')).toContainText('舞台之外')
    await expect(pageA.getByText('故事结束')).toBeVisible()

    await pageB.reload()
    await expect(pageB).toHaveURL(/\/app$/)
    await expect(pageB.locator('.mock-job').first()).toHaveAttribute('data-status', 'SUCCEEDED')
    await expect(pageB.getByText('模拟模式')).toBeVisible()
    await pageB.route('**/api/generation/*/assets/starfire', route => route.fulfill({ status: 404 }))
    await pageB.getByRole('button', { name: '进入舞台' }).click()
    await pageB.getByLabel('场景', { exact: true }).selectOption('4')
    await expect(pageB.getByRole('status').filter({ hasText: '舞台图片暂不可用' })).toBeVisible()
    const control = pageB.getByRole('button', { name: '继续' })
    await control.scrollIntoViewIfNeeded()
    const box = await control.boundingBox()
    expect(box.x).toBeGreaterThanOrEqual(0)
    expect(box.x + box.width).toBeLessThanOrEqual(320)
    expect(await pageB.evaluate(() => document.documentElement.scrollWidth)).toBe(320)
    await pageB.locator('.mock-stage').screenshot({ path: info.outputPath('stage-narrow-missing.png') })
    for (let i = 0; i < 3; i++) await control.click()
    await expect(pageB.getByText('故事结束')).toBeVisible()
    expect([...external]).toEqual([])
  } finally {
    await contextA.close()
    await contextB.close()
  }
})

test('fixed quality API responses keep failed versions unreadable and show the correction limit', async ({ page }) => {
  await registerAndLogin(page, `quality_${randomBytes(5).toString('hex')}`)
  const id = '01234567-89ab-cdef-0123-456789abcdef'
  const issue = { code: 'MISSING_TITLE', path: '/story/title', message: '缺少作品标题', correctable: true }
  let count = 1
  const failed = () => ({ id, mode: 'MOCK', status: 'FAILED', stage: 'QUALITY', completedStages: 5, errorCode: 'QUALITY_NOT_MET', versionNumber: 1, attemptNumber: 1, qualityStatus: 'QUALITY_NOT_MET', qualityCorrectionCount: count })
  await page.route('**/api/generation', route => route.fulfill({ json: [failed()] }))
  await page.route(`**/api/generation/${id}/quality`, route => route.fulfill({ json: {
    status: 'QUALITY_NOT_MET', correctionCount: count, maxCorrections: 2, reports: [
      { type: 'RULE_CHECK', source: 'MOCK', passed: false, checkNumber: 3 * count + 1, issues: count === 1 ? [issue] : [{ ...issue, message: '来源标记不匹配', correctable: false }] },
      { type: 'MOCK_SEMANTIC_CHECK', source: 'MOCK', passed: true, checkNumber: 3 * count + 2, issues: [] },
    ],
  } }))
  await page.route(`**/api/generation/${id}/quality-corrections`, route => {
    expect(route.request().method()).toBe('POST')
    expect(route.request().postDataJSON()).toEqual({ checkNumber: 5, issueCodes: ['MISSING_TITLE'] })
    count = 2
    return route.fulfill({ json: { job: failed() } })
  })
  await page.reload()
  await expect(page.getByText('质量：QUALITY_NOT_MET，未发布 · 修正 1/2')).toBeVisible()
  await expect(page.getByRole('button', { name: '进入舞台' })).toHaveCount(0)
  await page.getByRole('button', { name: '查看质量报告' }).click()
  const report = page.getByRole('region', { name: '质量报告' })
  await expect(report.getByText('规则检查')).toBeVisible()
  await expect(report.getByText('MOCK 语义检查')).toBeVisible()
  await report.getByRole('button', { name: '修正', exact: true }).click()
  await expect(page.getByText('定向修正后仍未通过复检，作品未发布。')).toBeVisible()
  await expect(page.getByText('质量：QUALITY_NOT_MET，未发布 · 修正 2/2')).toBeVisible()
  await expect(report.getByRole('button', { name: '修正', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '进入舞台' })).toHaveCount(0)
})

test('published version history survives regeneration and complete deletion', async ({ page }) => {
  const username = `lifecycle_${randomBytes(5).toString('hex')}`
  await registerAndLogin(page, username)
  await uploadAndWait(page, await canvasFile(page, 'lifecycle.png'))
  await expect(page.locator('.mock-job')).toHaveCount(1)
  await page.getByRole('button', { name: '重生成', exact: true }).click()
  await expect(page.locator('.mock-job')).toHaveCount(2)
  const v1 = page.locator('.mock-job').filter({ hasText: '第 1 版' })
  const v2 = page.locator('.mock-job').filter({ hasText: '第 2 版' })
  await expect(v2).toHaveAttribute('data-status', 'SUCCEEDED', { timeout: 10000 })
  await page.reload()
  await expect(v1).toHaveAttribute('data-status', 'SUCCEEDED')
  await expect(v2).toHaveAttribute('data-status', 'SUCCEEDED')
  await v1.getByRole('button', { name: '进入舞台' }).click()
  await expect(page.locator('.mock-stage')).toBeVisible()
  await page.getByRole('button', { name: '返回作品' }).click()
  page.once('dialog', dialog => dialog.accept())
  const deleted = page.waitForResponse(response => response.request().method() === 'DELETE' && response.url().includes('/api/generation/works/'))
  await page.getByRole('button', { name: '删除作品', exact: true }).first().click()
  expect((await deleted).status()).toBe(204)
  await expect(page.locator('.upload-item')).toHaveCount(0)
  await expect(page.locator('.mock-job')).toHaveCount(0)
  await expect(page.getByText('作品及原图已删除。')).toBeVisible()
  await page.reload()
  await expect(page.getByText('暂无任务。')).toBeVisible()
  await expect(page.locator('.upload-item')).toHaveCount(0)
})
