<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ArrowLeft, ChevronRight, Eye, Play, RefreshCw, RotateCcw, Trash2, X } from 'lucide-vue-next'

const props = defineProps({ uploads: { type: Array, required: true }, call: { type: Function, required: true }, reloadUploads: { type: Function, required: true } })
const emit = defineEmits(['session-expired'])
const jobs = ref([])
const uploadId = ref('')
const busy = ref(false)
const error = ref('')
const notice = ref('')
const story = ref(null)
const readingId = ref('')
const sceneIndex = ref(0)
const lineIndex = ref(0)
const missing = ref({})
const stageNames = { ANALYSIS: '图片元数据', FEATURE_CARD: '示例特征卡', PLAN: '剧情规划', SCRIPT: '场景剧本', QUALITY: '质量检查', VISUALS: '示例图', READY: '阅读准备' }
const statusNames = { QUEUED: '排队中', RUNNING: '生成中', FAILED: '生成失败', SUCCEEDED: '已完成', CANCEL_REQUESTED: '取消中', CANCELLED: '已取消' }
const choices = computed(() => props.uploads.filter(upload => !jobs.value.some(job => job.uploadId === upload.id)))
const selected = computed(() => choices.value.find(item => item.id === uploadId.value)?.id ?? choices.value[0]?.id ?? '')
const scene = computed(() => story.value?.scenes[sceneIndex.value])
const line = computed(() => scene.value?.lines[lineIndex.value])
const ended = computed(() => scene.value && sceneIndex.value === story.value.scenes.length - 1 && lineIndex.value === scene.value.lines.length - 1)
let timer, disposed = false, loading
const deletion = ref([])
const quality = ref(null)
const qualityJobId = ref('')
const qualityBusy = ref(false)
const latestCheck = computed(() => quality.value?.reports.at(-1)?.checkNumber ?? 0)

function qualityLabel(job) {
  if (job.qualityStatus === 'LEGACY') return '旧版，无 T005 报告'
  if (job.qualityStatus === 'PASSED') return 'MOCK 检查已通过'
  return 'QUALITY_NOT_MET，未发布'
}

function showError(e) {
  if (e.status === 401) emit('session-expired')
  else error.value = e.message
}

async function refresh() {
  if (disposed) return
  if (loading) await loading
  if (disposed) return
  if (loading) return loading
  clearTimeout(timer)
  loading = loadHistory()
  try { await loading } finally { loading = null }
}

async function loadHistory() {
  try {
    const [items, pending] = await Promise.all([props.call('/generation'), props.call('/generation/deletions')])
    if (disposed) return
    jobs.value = items
    deletion.value = pending
    if (qualityJobId.value && !items.some(item => item.id === qualityJobId.value)) {
      quality.value = null
      qualityJobId.value = ''
    }
    if (items.some(item => ['QUEUED', 'RUNNING', 'CANCEL_REQUESTED'].includes(item.status))) timer = setTimeout(refresh, 400)
  } catch (e) { if (!disposed) showError(e) }
}

async function action(path, body, message) {
  if (busy.value) return
  busy.value = true
  notice.value = error.value = ''
  try { await props.call(path, body, 'POST'); notice.value = message; await refresh() }
  catch (e) { if (!disposed) showError(e) }
  finally { busy.value = false }
}

function retry(job) { return action(`/generation/${job.id}/retry`, { attemptNumber: job.attemptNumber }, '已重新排队，将复用有效阶段。') }
function cancel(job) { return action(`/generation/${job.id}/cancel`, null, '已提交取消请求。') }
function regenerate(job) { return action(`/generation/${job.id}/regenerate`, null, '已创建新版本，旧版本仍保留。') }
async function showQuality(job) {
  if (qualityBusy.value) return
  error.value = ''
  qualityBusy.value = true
  try { quality.value = await props.call(`/generation/${job.id}/quality`); qualityJobId.value = job.id }
  catch (e) { if (!disposed) showError(e) }
  finally { qualityBusy.value = false }
}
async function correctQuality(job, codes) {
  if (qualityBusy.value) return
  notice.value = error.value = ''
  qualityBusy.value = true
  try {
    const { job: result } = await props.call(`/generation/${job.id}/quality-corrections`, { checkNumber: latestCheck.value, issueCodes: codes }, 'POST')
    notice.value = result.qualityStatus === 'PASSED' ? '定向修正后复检通过。' : '定向修正后仍未通过复检，作品未发布。'
    quality.value = await props.call(`/generation/${job.id}/quality`)
    await refresh()
  }
  catch (e) { if (!disposed) showError(e) }
  finally { qualityBusy.value = false }
}
async function removeWork(uploadId, retrying = false) {
  if (busy.value || (!retrying && !window.confirm('将删除原图及其全部故事版本，且无法恢复。继续吗？'))) return
  busy.value = true
  notice.value = error.value = ''
  try {
    await props.call(`/generation/works/${uploadId}`, null, 'DELETE')
    notice.value = '作品及原图已删除。'
  } catch (e) { if (!disposed) showError(e) }
  finally {
    try { if (!disposed) await Promise.all([refresh(), props.reloadUploads()]) }
    catch (e) { if (!disposed) showError(e) }
    finally { busy.value = false }
  }
}

async function generate() {
  if (busy.value || !selected.value) return
  busy.value = true
  error.value = ''
  try {
    await props.call('/generation', { uploadId: selected.value, mode: 'MOCK' }, 'POST')
    await refresh()
  } catch (e) { if (!disposed) showError(e) }
  finally { busy.value = false }
}

async function open(job) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await props.call(`/generation/${job.id}/story`)
    if (disposed) return
    readingId.value = job.id
    jump(0)
    story.value = result
  } catch (e) { if (!disposed) showError(e) }
  finally { busy.value = false }
}

function jump(index) { sceneIndex.value = index; lineIndex.value = 0; missing.value = {} }
function advance() {
  if (lineIndex.value + 1 < scene.value.lines.length) lineIndex.value++
  else if (!ended.value) jump(sceneIndex.value + 1)
}
function asset(key) { return `/api/generation/${readingId.value}/assets/${encodeURIComponent(key)}` }
onMounted(refresh)
onUnmounted(() => { disposed = true; clearTimeout(timer) })
</script>

<template>
  <section class="mock-section" aria-labelledby="mock-title">
    <div class="mock-toolbar">
      <h2 id="mock-title">{{ story ? story.title : '模拟生成' }}</h2>
      <span class="mock-badge">{{ story ? '模拟作品' : '模拟模式' }}</span>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>
    <template v-if="!story">
      <p class="hint">使用固定的示例图文，不分析原图，也不调用模型。</p>
      <form v-if="choices.length" class="mock-form" @submit.prevent="generate">
        <label for="mock-source">作品来源</label>
        <select id="mock-source" :value="selected" @change="uploadId = $event.target.value">
          <option v-for="item in choices" :key="item.id" :value="item.id">{{ item.filename }}</option>
        </select>
        <button class="primary" :disabled="busy"><Play :size="17" aria-hidden="true" />生成模拟故事</button>
      </form>
      <div class="mock-toolbar queue-heading">
        <h3>任务与作品历史</h3>
        <button type="button" class="secondary" aria-label="刷新生成进度" title="刷新生成进度" @click="refresh"><RefreshCw :size="17" aria-hidden="true" /></button>
      </div>
      <p v-if="!jobs.length" class="hint">暂无任务。</p>
      <article v-for="job in jobs" :key="job.id" class="mock-job" :data-status="job.status">
        <strong>{{ uploads.find(item => item.id === job.uploadId)?.filename ?? '模拟故事' }} · 第 {{ job.versionNumber }} 版 · 第 {{ job.attemptNumber }} 次</strong>
        <p>{{ statusNames[job.status] }} · {{ stageNames[job.stage] }} · {{ job.completedStages }}/7</p>
        <progress :value="job.completedStages" max="7" aria-label="模拟生成阶段"></progress>
        <p v-if="job.errorCode && job.errorCode !== 'QUALITY_NOT_MET'" class="error">模拟生成未完成，未发布作品。</p>
        <p v-if="job.qualityStatus && job.qualityStatus !== 'PENDING'" :class="job.qualityStatus === 'PASSED' ? 'quality-pass' : job.qualityStatus === 'LEGACY' ? 'hint' : 'error'">质量：{{ qualityLabel(job) }}<template v-if="job.qualityStatus !== 'LEGACY'"> · 修正 {{ job.qualityCorrectionCount }}/2</template></p>
        <button v-if="job.status === 'SUCCEEDED'" class="secondary" :disabled="busy" @click="open(job)"><Play :size="17" aria-hidden="true" />进入舞台</button>
        <button v-if="job.status === 'SUCCEEDED'" class="secondary" :disabled="busy" @click="regenerate(job)"><RotateCcw :size="17" aria-hidden="true" />重生成</button>
        <button v-if="['QUEUED','RUNNING'].includes(job.status)" class="secondary" :disabled="busy" @click="cancel(job)"><X :size="17" aria-hidden="true" />取消</button>
        <button v-if="['FAILED','CANCELLED'].includes(job.status)" class="secondary" :disabled="busy" @click="retry(job)"><RefreshCw :size="17" aria-hidden="true" />重试</button>
        <button v-if="['PASSED','QUALITY_NOT_MET'].includes(job.qualityStatus)" class="secondary" :disabled="busy || qualityBusy" @click="showQuality(job)"><Eye :size="17" aria-hidden="true" />查看质量报告</button>
        <button class="danger" :disabled="busy" @click="removeWork(job.uploadId)"><Trash2 :size="17" aria-hidden="true" />删除作品</button>
        <section v-if="qualityJobId === job.id && quality" class="quality-report" aria-label="质量报告">
          <strong>质量报告 · {{ quality.correctionCount }}/{{ quality.maxCorrections }} 次修正</strong>
          <button class="secondary" aria-label="关闭质量报告" @click="qualityJobId = ''; quality = null"><X :size="17" aria-hidden="true" /></button>
          <template v-for="report in quality.reports" :key="`${report.checkNumber}-${report.type}`">
            <p><b>{{ report.type === 'RULE_CHECK' ? '规则检查' : report.type === 'MOCK_SEMANTIC_CHECK' ? 'MOCK 语义检查' : '修正记录' }}</b> · {{ report.passed ? '通过' : '未通过' }} · {{ report.source }}</p>
            <ul v-if="report.issues.length"><li v-for="issue in report.issues" :key="`${issue.code}-${issue.path}`">{{ issue.message }} <code>{{ issue.path }}</code><button v-if="report.type !== 'CORRECTION' && report.checkNumber >= latestCheck - 1 && job.qualityStatus === 'QUALITY_NOT_MET' && issue.correctable && quality.correctionCount < quality.maxCorrections" class="link-button" :disabled="busy || qualityBusy" @click="correctQuality(job, [issue.code])"><RefreshCw :size="14" aria-hidden="true" />修正</button></li></ul>
          </template>
        </section>
      </article>
      <article v-for="item in deletion" :key="item.uploadId" class="mock-job deletion-item">
        <strong>删除清理待完成</strong><p>{{ item.errorCode ? '原图清理失败' : '原图尚待清理' }} · 已尝试 {{ item.attempts }} 次</p>
        <button class="danger" :disabled="busy" @click="removeWork(item.uploadId, true)"><Trash2 :size="17" aria-hidden="true" />重试清理</button>
      </article>
    </template>
    <template v-else>
      <div class="mock-toolbar reader-nav">
        <button class="secondary" @click="story = null"><ArrowLeft :size="17" aria-hidden="true" />返回作品</button>
        <label for="mock-scene">场景</label>
        <select id="mock-scene" :value="sceneIndex" @change="jump(Number($event.target.value))">
          <option v-for="(item, index) in story.scenes" :key="item.id" :value="index">{{ index + 1 }}. {{ item.title }}</option>
        </select>
      </div>
      <section :key="scene.id" class="mock-stage" aria-label="故事舞台">
        <div class="mock-visual">
          <img v-if="!missing.backdrop" class="mock-backdrop" :src="asset(scene.event ?? scene.background)" :alt="scene.event ? '关键事件示例图' : ''" @error="missing.backdrop = true" />
          <img v-if="!missing.character" class="mock-character" :src="asset(scene.character)" :alt="story.character.name" @error="missing.character = true" />
          <p v-if="missing.backdrop || missing.character" class="mock-missing" role="status">舞台图片暂不可用，仍可继续阅读。</p>
        </div>
        <div class="mock-dialogue">
          <p class="mock-scene-title">第 {{ sceneIndex + 1 }} / {{ story.scenes.length }} 场 · {{ scene.title }}</p>
          <div aria-live="polite"><strong>{{ line.speaker }}</strong><p>{{ line.text }}</p></div>
          <button v-if="!ended" class="primary" @click="advance">继续<ChevronRight :size="17" aria-hidden="true" /></button>
          <p v-else class="mock-ending">故事结束</p>
        </div>
      </section>
    </template>
  </section>
</template>

<style scoped>
.mock-section { margin: 28px 0; }
.mock-toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.mock-toolbar h2, .mock-toolbar h3 { margin: 0; }
.mock-section > .hint { margin: 8px 0; }
.mock-badge { padding: 4px 9px; background: #e7eee9; color: #215f54; font-size: 13px; font-weight: 700; }
.mock-form { margin-top: 12px; max-width: 416px; }
.mock-section select { min-width: 0; max-width: 100%; min-height: 44px; padding: 6px 10px; font: inherit; border: 1px solid #849a91; border-radius: 6px; background: white; }
.reader-nav select { flex: 1 1 120px; width: 0; }
.queue-heading, .reader-nav { margin: 20px 0 12px; }
.mock-job { border-top: 1px solid #d8e1db; padding: 12px 0; overflow-wrap: anywhere; }
.mock-job p { margin: 6px 0; }
.mock-job progress { display: block; max-width: 100%; margin-bottom: 10px; accent-color: #24665b; }
.mock-job button { margin: 4px 6px 0 0; }
.quality-pass { color: #215f54; font-weight: 700; }
.quality-report { margin-top: 10px; padding: 12px; border-left: 3px solid #842f2a; background: #fff8f5; }
.quality-report p { margin: 6px 0; }
.quality-report ul { margin: 6px 0 0; padding-left: 20px; }
.quality-report li { margin: 5px 0; }
.link-button { min-height: 32px; margin-left: 8px; padding: 4px 8px; border: 1px solid #842f2a; color: #842f2a; background: transparent; }
.danger { display: inline-flex; align-items: center; justify-content: center; gap: 8px; min-height: 44px; padding: 10px 16px; border: 1px solid #842f2a; color: #842f2a; background: transparent; }
.danger:hover { background: #faeae7; }
.mock-stage { border: 1px solid #243d42; background: #172a32; color: #fff; }
.mock-visual { position: relative; display: grid; place-items: center; width: 100%; min-height: 160px; aspect-ratio: 2.45; overflow: hidden; }
.mock-backdrop { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.mock-character { position: absolute; inset-block: 7%; height: 86%; max-width: 48%; object-fit: contain; filter: drop-shadow(0 10px 16px #132525); }
.mock-missing { position: absolute; inset: auto 8px 8px; margin: 0; padding: 8px; background: #172a32; }
.mock-dialogue { padding: 16px; background: #202d29; }
.mock-scene-title, .mock-ending { color: #f6d89b; font-weight: 700; }
.mock-scene-title { margin: 0 0 12px; }
.mock-dialogue p { overflow-wrap: anywhere; line-height: 1.55; }
.mock-dialogue .primary { margin: 0; }
</style>
