import { randomBytes } from 'node:crypto'
import { crc32 } from 'node:zlib'
import { test, expect } from '@playwright/test'

const password = randomBytes(24).toString('hex')

async function canvasFile(page, type, name) {
  const dataUrl = await page.evaluate(type => {
    const canvas = document.createElement('canvas')
    canvas.width = 1; canvas.height = 1
    const context = canvas.getContext('2d')
    context.fillStyle = '#24665b'; context.fillRect(0, 0, 1, 1)
    return canvas.toDataURL(type)
  }, type)
  return { name, mimeType: type, buffer: Buffer.from(dataUrl.split(',')[1], 'base64') }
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

async function upload(page, file) {
  await page.getByLabel('选择图片', { exact: true }).setInputFiles(file)
  await page.getByRole('button', { name: '上传图片', exact: true }).click()
  await expect(page.getByAltText(file.name, { exact: true })).toBeVisible()
}

const faultPhase = process.env.YYY_T002_FAULT_PHASE
test('@storage-fault shows the real outage and recovers the saved preview', async ({ page, context, browser, baseURL }) => {
  test.skip(!faultPhase, 'Run with the external T002 storage fault script')
  const id = process.env.YYY_T002_FAULT_ID
  await context.addCookies([{ name: 'YYY_SESSION', value: process.env.YYY_T002_FAULT_SESSION, url: baseURL }])
  const preview = page.waitForResponse(r => r.url().endsWith(`/api/uploads/${id}/content`))
  await page.goto('/app')
  const image = page.getByAltText('fault.png', { exact: true })
  await expect(image).toBeVisible()
  const response = await preview
  if (faultPhase === 'down') {
    expect(response.status()).toBe(503)
    await expect(page.getByText('暂时无法预览，请刷新后重试。', { exact: true })).toBeVisible()
    const file = await canvasFile(page, 'image/png', 'browser-fault.png')
    await page.getByLabel('选择图片', { exact: true }).setInputFiles(file)
    const posted = page.waitForResponse(r => r.url().endsWith('/api/uploads') && r.request().method() === 'POST')
    await page.getByRole('button', { name: '上传图片', exact: true }).click()
    const result = await posted
    expect(result.status()).toBe(503)
    expect((await result.json()).code).toBe('STORAGE_UNAVAILABLE')
    await expect(page.getByRole('alert')).toHaveText('图片存储暂不可用，请稍后重试。')
    await expect(page.locator('.upload-item')).toHaveCount(1)
  } else {
    expect(faultPhase).toBe('up')
    expect(response.status()).toBe(200)
    await expect.poll(() => image.evaluate(img => img.naturalWidth)).toBe(1)
    await expect(page.getByText('暂时无法预览，请刷新后重试。')).toHaveCount(0)
    await expect(page.locator('.upload-item')).toHaveCount(1)
  }
  console.log(`${browser.version()} confirmed storage phase: ${faultPhase}`)
})
function dangerousPng(file, name, width, height) {
  const ihdr = Buffer.from(file.buffer.subarray(16, 29))
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  const chunk = Buffer.alloc(25)
  chunk.writeUInt32BE(13, 0)
  chunk.write('IHDR', 4, 'ascii')
  ihdr.copy(chunk, 8)
  chunk.writeUInt32BE(crc32(chunk.subarray(4, 21)), 21)
  return { ...file, name, buffer: Buffer.concat([file.buffer.subarray(0, 8), chunk, file.buffer.subarray(33)]) }
}

test('JPEG PNG WebP persist and remain owner-authorized', async ({ page, browser }) => {
  const a = `upload_a_${randomBytes(5).toString('hex')}`
  const b = `upload_b_${randomBytes(5).toString('hex')}`
  await registerAndLogin(page, a)
  const files = [
    await canvasFile(page, 'image/jpeg', 'one.jpg'),
    await canvasFile(page, 'image/png', 'two.png'),
    await canvasFile(page, 'image/webp', 'three.webp'),
  ]
  const ids = []
  for (const file of files) {
    await upload(page, file)
    const image = page.getByAltText(file.name, { exact: true })
    await expect.poll(() => image.evaluate(img => img.naturalWidth)).toBe(1)
    ids.push((await image.getAttribute('src')).split('/')[3])
  }
  await expect(page.locator('.upload-item')).toHaveCount(3)
  for (const id of ids) {
    const response = await page.request.get(`/api/uploads/${id}/content`)
    expect(response.status()).toBe(200)
    expect(response.headers()['cache-control']).toContain('no-store')
  }
  await page.reload()
  await expect(page.locator('.upload-item')).toHaveCount(3)
  await expect(page.locator('.upload-item img').first()).toBeVisible()

  await page.getByRole('button', { name: '退出登录' }).click()
  await expect(page).toHaveURL(/\/login$/)
  await registerAndLogin(page, b)
  await expect(page.locator('.upload-item')).toHaveCount(0)
  const foreign = await page.request.get(`/api/uploads/${ids[0]}/content`)
  expect(foreign.status()).toBe(404)
  await page.getByRole('button', { name: '退出登录' }).click()
  await expect(page).toHaveURL(/\/login$/)
  const anonymous = await page.request.get(`/api/uploads/${ids[0]}/content`)
  expect(anonymous.status()).toBe(401)
  expect((await page.request.get('/api/uploads')).status()).toBe(401)
  console.log(`${browser.version()} upload owner isolation passed for ${ids.length} objects`)
})
test('rejects empty, fake, corrupt, MIME mismatch and 10MB plus one', async ({ page }) => {
  await registerAndLogin(page, `upload_invalid_${randomBytes(5).toString('hex')}`)
  const valid = await canvasFile(page, 'image/png', 'valid.png')
  const exactlyTenMb = { ...valid, name: 'exact.png', buffer: Buffer.concat([valid.buffer, Buffer.alloc(10 * 1024 * 1024 - valid.buffer.length)]) }
  const overTenMb = { ...valid, name: 'over.png', buffer: Buffer.concat([exactlyTenMb.buffer, Buffer.from([0])]) }
  const cases = [
    { name: 'empty.png', mimeType: 'image/png', buffer: Buffer.alloc(0) },
    { name: 'fake.png', mimeType: 'image/png', buffer: Buffer.from('not an image') },
    { name: 'corrupt.jpg', mimeType: 'image/jpeg', buffer: Buffer.from([0xff, 0xd8, 0xff, 0xd9]) },
    { name: 'mismatch.png', mimeType: 'image/jpeg', buffer: valid.buffer },
    dangerousPng(valid, 'side.png', 10001, 1),
    dangerousPng(valid, 'area.png', 5001, 5000),
    overTenMb,
  ]
  for (const file of cases) {
    await page.getByLabel('选择图片', { exact: true }).setInputFiles(file)
    const posted = page.waitForResponse(r => r.url().endsWith('/api/uploads') && r.request().method() === 'POST')
    await page.getByRole('button', { name: '上传图片', exact: true }).click()
    const response = await posted
    expect(response.status(), file.name).toBe(400)
    expect((await response.json()).code, file.name).toBe('INVALID_IMAGE')
    await expect(page.getByRole('alert')).toContainText(/图片|上传/)
    await expect(page.locator('.upload-item')).toHaveCount(0)
  }
  await page.getByLabel('选择图片', { exact: true }).setInputFiles(exactlyTenMb)
  await page.getByRole('button', { name: '上传图片', exact: true }).click()
  await expect(page.locator('.upload-item')).toHaveCount(1)
})
