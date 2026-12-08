import { randomBytes } from 'node:crypto'
import { test, expect } from '@playwright/test'

test('register, invalid login, two identities, refresh and logout', async ({ page, context, browser }, info) => {
  const usernames = Array.from({ length: 2 }, () => `e2e_${randomBytes(6).toString('hex')}`)
  const password = randomBytes(24).toString('hex')
  const external = new Set()
  context.on('request', request => {
    const url = new URL(request.url())
    if (url.origin !== 'http://127.0.0.1:5173') external.add(url.origin)
  })
  console.log(`${info.project.name} ${browser.version()}, 1366x900`)
  const fill = async (name, secret) => {
    await page.getByLabel('用户名', { exact: true }).fill(name)
    await page.getByLabel('密码', { exact: true }).fill(secret)
  }
  const login = async (name) => {
    await fill(name, password)
    await page.getByRole('button', { name: '登录', exact: true }).click()
    await expect(page.getByTestId('identity')).toHaveText(name)
    await expect(page).toHaveURL(/\/app$/)
  }
  const register = async (name) => {
    await page.getByRole('link', { name: '创建账号' }).click()
    await fill(name, password)
    await page.getByRole('button', { name: '注册', exact: true }).click()
    await expect(page.getByRole('status')).toHaveText('注册成功，请登录。')
  }
  const logout = async () => {
    await page.getByRole('button', { name: '退出登录' }).click()
    await expect(page).toHaveURL(/\/login$/)
    await expect(page.getByTestId('identity')).toHaveCount(0)
  }

  await page.goto('/app')
  await expect(page).toHaveURL(/\/login$/)
  expect((await context.request.get('/api/me')).status()).toBe(401)
  await register(usernames[0])
  await page.getByRole('link', { name: '创建账号' }).click()
  await fill(usernames[0].toUpperCase(), password)
  await page.getByRole('button', { name: '注册', exact: true }).click()
  await expect(page.getByRole('alert')).toHaveText('用户名已被使用。')
  await page.getByRole('link', { name: '去登录' }).click()
  await fill(usernames[0], randomBytes(24).toString('hex'))
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('alert')).toHaveText('用户名或密码不正确。')
  await expect(page.getByLabel('密码', { exact: true })).toHaveValue('')
  await page.screenshot({ path: info.outputPath('login-rejected.png'), mask: [page.getByLabel('用户名', { exact: true })] })
  await login(usernames[0])
  await page.reload()
  await expect(page.getByTestId('identity')).toHaveText(usernames[0])
  const first = await (await context.request.get('/api/me')).json()
  await page.screenshot({ path: info.outputPath('protected.png'), mask: [page.getByTestId('identity')] })
  await logout()
  await page.goto('/app')
  await expect(page).toHaveURL(/\/login$/)
  expect((await context.request.get('/api/me')).status()).toBe(401)
  await register(usernames[1])
  await login(usernames[1])
  const second = await (await context.request.get(`/api/me?id=${first.user.id}`)).json()
  expect(second.user.username).toBe(usernames[1])
  expect(second.user.id).not.toBe(first.user.id)
  await logout()
  expect([...external]).toEqual([])
})

test('login and registration fit a narrow viewport', async ({ page }, info) => {
  await page.setViewportSize({ width: 320, height: 720 })
  for (const [route, submit] of [['/login', '登录'], ['/register', '注册']]) {
    await page.goto(route)
    const controls = [page.getByLabel('用户名', { exact: true }), page.getByLabel('密码', { exact: true }), page.getByRole('button', { name: submit, exact: true })]
    const boxes = await Promise.all(controls.map(async control => {
      await expect(control).toBeVisible()
      return control.boundingBox()
    }))
    for (const box of boxes) {
      expect(box.x).toBeGreaterThanOrEqual(0)
      expect(box.x + box.width).toBeLessThanOrEqual(320)
      expect(box.y + box.height).toBeLessThanOrEqual(720)
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320)
    expect(boxes[1].y - (boxes[0].y + boxes[0].height)).toBeGreaterThan(0)
    expect(boxes[2].y - (boxes[1].y + boxes[1].height)).toBeGreaterThan(0)
    await page.screenshot({ path: info.outputPath(`${route.slice(1)}-320x720.png`) })
  }
})
