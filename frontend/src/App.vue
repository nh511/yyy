<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { BookOpen, LogIn, LogOut, UserPlus, Eye, EyeOff, UploadCloud } from 'lucide-vue-next'
import MockStage from './MockStage.vue'

const route = ref(location.pathname)
const user = ref(null)
const username = ref('')
const password = ref('')
const visible = ref(false)
const busy = ref(false)
const checking = ref(true)
const error = ref('')
const notice = ref('')
const uploads = ref([])
const selectedFile = ref(null)
const uploadBusy = ref(false)
const uploadError = ref('')
const registering = computed(() => route.value === '/register')

function move(path, replace = false) {
  history[replace ? 'replaceState' : 'pushState'](null, '', path)
  route.value = path
  password.value = ''
  visible.value = false
  error.value = ''
  notice.value = ''
  uploadError.value = ''
}

async function call(path, body, method = 'GET') {
  let settings = { method, cache: 'no-store', credentials: 'same-origin' }
  if (method !== 'GET') {
    const csrf = await fetch('/api/auth/csrf', settingsForGet())
    if (!csrf.ok) throw new Error('无法连接认证服务，请稍后重试。')
    const cookie = document.cookie.split('; ').find(item => item.startsWith('XSRF-TOKEN='))
    if (!cookie) throw new Error('无法取得安全令牌，请检查浏览器 Cookie 设置。')
    settings.headers = { 'X-XSRF-TOKEN': decodeURIComponent(cookie.slice('XSRF-TOKEN='.length)) }
    if (body) {
      settings.headers['Content-Type'] = 'application/json'
      settings.body = JSON.stringify(body)
    }
  }
  const response = await fetch(`/api${path}`, settings)
  const result = response.headers.get('Content-Type')?.includes('application/json') ? await response.json() : null
  if (!response.ok) throw Object.assign(new Error(result?.message || '服务暂不可用，请稍后重试。'), { status: response.status })
  return result
}

function settingsForGet() { return { cache: 'no-store', credentials: 'same-origin' } }

async function checkRoute() {
  user.value = null
  uploads.value = []
  selectedFile.value = null
  uploadError.value = ''
  if (route.value !== '/app') {
    checking.value = false
    if (!['/login', '/register'].includes(route.value)) move('/login', true)
    return
  }
  checking.value = true
  try {
    const result = await call('/me')
    if (route.value === '/app') {
      user.value = result.user
      try { await loadUploads() }
      catch (e) { if (e.status === 401) throw e; uploadError.value = e.message }
    }
  } catch (e) {
    if (route.value === '/app') {
      if (e.status === 401) move('/login', true)
      else error.value = '无法验证登录状态，请重试。'
    }
  } finally { checking.value = false }
}

async function loadUploads() {
  const identity = user.value
  const response = await fetch('/api/uploads', { cache: 'no-store', credentials: 'same-origin' })
  if (!response.ok) throw Object.assign(new Error('无法读取图片记录。'), { status: response.status })
  const items = await response.json()
  if (user.value === identity && route.value === '/app') uploads.value = items
}

function chooseFile(event) {
  selectedFile.value = event.target.files?.[0] || null
  uploadError.value = ''
}

async function upload() {
  if (!selectedFile.value || uploadBusy.value) return
  uploadBusy.value = true
  uploadError.value = ''
  try {
    const csrf = await fetch('/api/auth/csrf', settingsForGet())
    if (!csrf.ok) throw new Error('无法取得安全令牌。')
    const cookie = document.cookie.split('; ').find(item => item.startsWith('XSRF-TOKEN='))
    if (!cookie) throw new Error('无法取得安全令牌。')
    const data = new FormData()
    data.append('file', selectedFile.value)
    const response = await fetch('/api/uploads', {
      method: 'POST', credentials: 'same-origin', cache: 'no-store', body: data,
      headers: { 'X-XSRF-TOKEN': decodeURIComponent(cookie.slice('XSRF-TOKEN='.length)) },
    })
    const result = response.headers.get('Content-Type')?.includes('application/json') ? await response.json() : null
    if (!response.ok) throw new Error(result?.message || '图片上传失败。')
    selectedFile.value = null
    document.getElementById('image-file').value = ''
    await loadUploads()
    notice.value = '图片已保存。'
  } catch (e) { uploadError.value = e.message || '图片上传失败，请稍后重试。' }
  finally { uploadBusy.value = false }
}

function onBack() {
  route.value = location.pathname
  error.value = notice.value = password.value = ''
  visible.value = false
  checkRoute()
}

async function submit() {
  if (busy.value) return
  const creating = registering.value
  const credentials = { username: username.value, password: password.value }
  busy.value = true
  error.value = notice.value = ''
  try {
    const result = await call(`/auth/${creating ? 'register' : 'login'}`, credentials, 'POST')
    if (creating) {
      move('/login', true)
      username.value = result.user.username
      notice.value = '注册成功，请登录。'
    } else {
      move('/app', true)
      await checkRoute()
    }
  } catch (e) { error.value = e.status ? e.message : '无法完成请求，请检查服务是否正在运行。' }
  finally { credentials.password = ''; password.value = ''; busy.value = false }
}

async function logout() {
  if (busy.value || uploadBusy.value) return
  busy.value = true
  error.value = ''
  try {
    await call('/auth/logout', null, 'POST')
    user.value = null
    uploads.value = []
    selectedFile.value = null
    username.value = ''
    move('/login', true)
    notice.value = '已退出登录。'
  } catch { error.value = '未能确认已退出，请重试。' }
  finally { busy.value = false }
}

onMounted(() => { window.addEventListener('popstate', onBack); checkRoute() })
onUnmounted(() => window.removeEventListener('popstate', onBack))
</script>

<template>
  <header class="masthead"><div class="brand"><BookOpen :size="22" aria-hidden="true" />幕间</div><span class="edition">本地工作台</span></header>
  <main class="content" :class="{ workspace: route === '/app' }" :aria-busy="checking || busy">
    <p v-if="checking" role="status">正在验证登录状态…</p>
    <template v-else-if="route === '/app'">
      <p class="eyebrow">账号</p>
      <template v-if="user">
        <h1>我的账号</h1>
        <dl class="identity"><dt>当前用户名</dt><dd data-testid="identity">{{ user.username }}</dd></dl>
        <section class="upload-section" aria-labelledby="upload-title">
          <h2 id="upload-title">我的图片</h2>
          <form class="upload-form" @submit.prevent="upload">
            <label for="image-file">选择图片</label>
            <input id="image-file" type="file" accept="image/jpeg,image/png,image/webp" :disabled="uploadBusy" @change="chooseFile" />
            <p class="hint">JPEG、PNG 或 WebP，最大 10 MB。</p>
            <p v-if="uploadError" class="error" role="alert">{{ uploadError }}</p>
            <button class="primary" type="submit" :disabled="uploadBusy || !selectedFile"><UploadCloud :size="18" aria-hidden="true" />{{ uploadBusy ? '保存中…' : '上传图片' }}</button>
          </form>
          <div v-if="uploads.length" class="upload-list">
            <article v-for="item in uploads" :key="item.id" class="upload-item">
              <img :src="`/api/uploads/${item.id}/content`" :alt="item.filename" loading="lazy" @error="item.previewFailed = true" />
              <div><strong>{{ item.filename }}</strong><span>{{ item.format }} · {{ item.width }} × {{ item.height }}</span></div>
              <p v-if="item.previewFailed" class="hint">暂时无法预览，请刷新后重试。</p>
            </article>
          </div>
          <p v-else class="hint">还没有保存的图片。</p>
        </section>
        <MockStage :uploads="uploads" :call="call" :reload-uploads="loadUploads" @session-expired="checkRoute" />
        <button class="secondary" :disabled="busy || uploadBusy" @click="logout"><LogOut :size="17" aria-hidden="true" />退出登录</button>
      </template>
      <template v-else><h1>登录状态</h1><button class="secondary" @click="checkRoute">重试</button></template>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
    </template>
    <template v-else>
      <p class="eyebrow">账号</p>
      <h1>{{ registering ? '创建账号' : '登录' }}</h1>
      <form @submit.prevent="submit">
        <label for="user">用户名</label>
        <input id="user" v-model="username" required maxlength="256" autocomplete="username" spellcheck="false" :disabled="busy" />
        <label for="pass">密码</label>
        <div class="password-row">
          <input id="pass" v-model="password" :type="visible ? 'text' : 'password'" required maxlength="256" :autocomplete="registering ? 'new-password' : 'current-password'" :disabled="busy" />
          <button type="button" class="reveal" :aria-label="visible ? '隐藏密码' : '显示密码'" :title="visible ? '隐藏密码' : '显示密码'" @click="visible = !visible"><EyeOff v-if="visible" :size="18" aria-hidden="true" /><Eye v-else :size="18" aria-hidden="true" /></button>
        </div>
        <p v-if="registering" class="hint">用户名：3–32 位字母、数字或下划线。密码：12–128 个字符。</p>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <p v-if="notice" class="notice" role="status">{{ notice }}</p>
        <button class="primary" :disabled="busy"><UserPlus v-if="registering" :size="18" aria-hidden="true" /><LogIn v-else :size="18" aria-hidden="true" />{{ busy ? '请稍候…' : registering ? '注册' : '登录' }}</button>
      </form>
      <p class="alternate" v-if="registering">已有账号？<a href="/login" @click.prevent="!busy && move('/login')">去登录</a></p>
      <p class="alternate" v-else>没有账号？<a href="/register" @click.prevent="!busy && move('/register')">创建账号</a></p>
    </template>
  </main>
</template>
