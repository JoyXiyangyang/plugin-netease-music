<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { AccountError, request } from '../account'

type Track = { id: string; time: number; title: string; artists: { name: string | null }[] }
type HistoryPage = {
  retention: number
  version: number
  today: string
  page: number
  size: number
  total: number
  rows: Track[]
  lastAttempt: number
  lastSuccess: number
  recentError?: string
  received: number
  skipped: number
  added: number
  outside: number
  expiredDays: number
  recordedDays: number
  outages?: { failedAt: number; recoveredAt: number; reason: string }[]
  coverage: {
    from?: string
    through?: string
    days: number
    provisional: number
    limited: number
    gaps: { from: string; through: string }[]
    issues: Record<string, string>
  }
}
const props = defineProps<{ revision: string; disabled: boolean }>()
const emit = defineEmits<{ working: [boolean]; refresh: [] }>()
const result = ref<HistoryPage>()
const coverage = computed(() => result.value?.coverage)
const working = ref(false)
const loading = ref(false)
const locked = computed(() => working.value || loading.value || props.disabled)
const retention = ref(90)
const shorten = ref(false)
const start = ref('')
const end = ref('')
const status = ref('')
const failure = ref('')
const importing = ref(false)
const stop = ref(false)
const options = [
  [30, '30 天'],
  [90, '90 天'],
  [180, '180 天'],
  [365, '一年（365 天）'],
  [0, '永久保存'],
] as const
const errors: Record<string, string> = {
  settings: '请检查月份、保留期与确认信息',
  changed: '绑定或历史已更新，请重新核对后再操作',
  storage: '请检查历史目录、存储密钥与可用空间',
  busy: '正在执行其他操作，请稍后重试',
  denied: '上游拒绝访问',
  limited: '请求或数据受限',
  forbidden: '需要音乐账号管理权限',
  missing: '没有可用月报',
  partial: '部分日期缺失',
  configuration: '请检查私有服务配置',
  timeout: '请求超时',
  malformed: '数据格式异常，请检查私有服务版本',
  conflict: '月报与分日统计有差异',
  limit: '超过单次容量限制',
  unavailable: '服务暂时不可用',
}
const message = (reason: string) => errors[reason] || '请求未完成，请稍后重试'
const stamp = (time: number) =>
  new Date(time + 8 * 3600000).toISOString().slice(0, 19).replace('T', ' ')
const firstDay = computed(() => {
  if (!result.value || !retention.value) return ''
  return new Date(Date.parse(result.value.today) - (retention.value - 1) * 86400000)
    .toISOString()
    .slice(0, 10)
})
const pages = computed(() => (result.value ? Math.ceil(result.value.total / result.value.size) : 1))
const months = computed(() => {
  const current = result.value?.today.slice(0, 7)
  if (
    !current ||
    !start.value ||
    !end.value ||
    start.value < '2010-01' ||
    end.value > current ||
    start.value > end.value
  )
    return []
  const cursor = new Date(start.value + '-01T00:00:00Z')
  const list: string[] = []
  while (Number.isFinite(cursor.getTime()) && cursor.toISOString().slice(0, 7) <= end.value) {
    list.push(cursor.toISOString().slice(0, 7))
    if (list.length > 12) return []
    cursor.setUTCMonth(cursor.getUTCMonth() + 1)
  }
  return list
})
let generation = 0
let disposed = false
function accept(data: HistoryPage) {
  result.value = data
  retention.value = data.retention
  if (!start.value) {
    const previous = new Date(data.today.slice(0, 7) + '-01T00:00:00Z')
    previous.setUTCMonth(previous.getUTCMonth() - 1)
    start.value = end.value = previous.toISOString().slice(0, 7)
  }
}
function report(e: unknown) {
  const code = e instanceof AccountError ? e.message : 'unknown'
  failure.value = message(code)
  if (code === 'changed' || code === 'forbidden') result.value = undefined
  if (code === 'changed') emit('refresh')
}
async function load(page = 1) {
  const token = ++generation
  loading.value = true
  failure.value = status.value = ''
  shorten.value = false
  try {
    const data = await request<HistoryPage>('history', 'GET', props.revision, undefined, { page })
    if (token === generation) accept(data)
  } catch (e) {
    if (token === generation) report(e)
  } finally {
    if (token === generation) loading.value = false
  }
}
async function write(operation: (revision: string) => Promise<void>) {
  if (locked.value) return
  working.value = true
  emit('working', true)
  failure.value = status.value = ''
  try {
    await operation(props.revision)
  } catch (e) {
    report(e)
  } finally {
    working.value = importing.value = shorten.value = false
    emit('working', false)
    if (!result.value && !disposed) emit('refresh')
  }
}
function cancelShorten() {
  shorten.value = false
  retention.value = result.value?.retention ?? 90
}
function save() {
  const data = result.value
  if (!data) return
  if (!shorten.value && retention.value && (!data.retention || retention.value < data.retention)) {
    shorten.value = true
    return
  }
  void write(async (revision) => {
    accept(
      await request<HistoryPage>('retention', 'POST', revision, undefined, {
        retention: retention.value,
        version: data.version,
        confirmed: shorten.value,
      }),
    )
    status.value = '保留期限已保存'
  })
}
function backfill() {
  const targets = months.value
  if (!targets.length) return
  void write(async (revision) => {
    importing.value = true
    stop.value = false
    const before = coverage.value?.days ?? 0
    let done = 0
    let issues = 0
    for (const month of targets) {
      if (stop.value || disposed || props.revision !== revision) break
      status.value = '正在补录 ' + month + ' · ' + (done + 1) + ' / ' + targets.length
      const data = await request<HistoryPage>('backfill', 'POST', revision, undefined, { month })
      if (disposed || props.revision !== revision) break
      accept(data)
      done++
      const reason = data.coverage.issues[month]
      if (reason) {
        issues++
        if (!['missing', 'partial', 'conflict'].includes(reason)) break
      }
    }
    status.value =
      (done === targets.length ? '补录结束' : '补录已暂停') +
      ' · 已检查 ' +
      done +
      ' 个月，新增 ' +
      ((coverage.value?.days ?? 0) - before) +
      ' 个日期' +
      (issues ? '，' + issues + ' 个月需核对' : '')
  })
}
watch(
  () => props.revision,
  () => {
    result.value = undefined
    void load()
  },
  { immediate: true },
)
onBeforeUnmount(() => {
  disposed = true
  generation++
})
</script>

<template>
  <section aria-label="最近播放" class="history">
    <div class="bar">
      <strong
        >最近播放 <span v-if="result">· {{ result.total }} 条</span></strong
      >
      <button :disabled="locked" @click="load()">刷新记录</button>
    </div>
    <p v-if="failure" role="alert">{{ failure }}</p>
    <p v-if="status" role="status">{{ status }}</p>
    <p v-if="loading">正在读取本地记录…</p>
    <template v-if="result && coverage">
      <p>仅管理后台可见 · 北京时间 · 仅覆盖已获取记录，网易云可能合并重复播放。</p>
      <p v-if="result.recentError" role="alert">
        最近播放同步失败 · {{ message(result.recentError) }}，保留已有记录。
      </p>
      <p v-if="result.lastSuccess">
        上次成功 {{ stamp(result.lastSuccess) }}
        <template v-if="!result.recentError">
          · 返回 {{ result.received }} 条，新增 {{ result.added }} 条，期限外
          {{ result.outside }} 条<span v-if="result.skipped"
            >，跳过异常 {{ result.skipped }} 条</span
          ></template
        >
      </p>
      <details v-if="result.outages?.length" class="warnings">
        <summary>最近播放同步中断记录（最近 {{ result.outages.length }} 段）</summary>
        <p v-for="item in result.outages" :key="item.failedAt">
          {{ stamp(item.failedAt) }} 至
          {{ item.recoveredAt ? stamp(item.recoveredAt) : '尚未恢复' }} · {{ message(item.reason) }}
        </p>
        <p>此处记录同步失败与恢复时间，期间的播放可能已在后续同步时补回。</p>
      </details>
      <details class="management">
        <summary>历史管理与补录 · 月报已覆盖 {{ coverage.days }} 天</summary>
        <div class="settings">
          <div class="controls">
            <label for="detail-retention">明细保留</label>
            <select id="detail-retention" v-model.number="retention" :disabled="locked || shorten">
              <option v-for="[days, label] in options" :key="days" :value="days">
                {{ label }}
              </option>
            </select>
            <button
              v-if="retention !== result.retention && !shorten"
              :disabled="locked"
              @click="save"
            >
              保存期限
            </button>
          </div>
          <div v-if="shorten" role="alert">
            <p>
              将永久清除
              {{ firstDay }} 之前的播放明细，已保存的统计汇总仍保留。延长期限无法恢复已清除的明细。
            </p>
            <div class="controls">
              <button :disabled="locked" @click="cancelShorten">取消</button
              ><button class="primary" :disabled="locked" @click="save">确认缩短并清理</button>
            </div>
          </div>
          <p>
            期限按自然日计算，包含今天。封存期间继续清理。已记录 {{ result.recordedDays }} 天，其中
            {{ result.expiredDays }} 天明细已过期。
          </p>
          <div class="controls">
            <label for="from-month">按月补录</label>
            <input
              id="from-month"
              v-model="start"
              type="month"
              min="2010-01"
              :max="result.today.slice(0, 7)"
              :disabled="locked || shorten"
            />
            <label for="to-month">至</label>
            <input
              id="to-month"
              v-model="end"
              type="month"
              min="2010-01"
              :max="result.today.slice(0, 7)"
              :disabled="locked || shorten"
            />
            <button
              v-if="!importing"
              :disabled="locked || !months.length || shorten"
              @click="backfill"
            >
              补录汇总
            </button>
            <button v-else :disabled="stop" @click="stop = true">
              {{ stop ? '正在停止…' : '本月完成后停止' }}
            </button>
          </div>
          <p>
            一次最多 12
            个月，仅更新分日汇总。已结束月份使用月报，当月使用实时报表。重新补录同一天不会累加。
          </p>
          <p v-if="!months.length" role="alert">请选择 2010 年 1 月至本月内连续的 1 至 12 个月。</p>
        </div>
      </details>
      <p v-if="coverage.from" class="range">
        报表范围 {{ coverage.from }} 至 {{ coverage.through }} · {{ coverage.days }} 天有数据，{{
          coverage.provisional
        }}
        天待结算，{{ coverage.limited }} 天受限
      </p>
      <details v-if="coverage.gaps.length || Object.keys(coverage.issues).length" class="warnings">
        <summary>
          查看 {{ coverage.gaps.length }} 段缺口和
          {{ Object.keys(coverage.issues).length }} 个月的同步异常
        </summary>
        <p v-for="gap in coverage.gaps" :key="gap.from">缺失 {{ gap.from }} 至 {{ gap.through }}</p>
        <p v-for="(reason, month) in coverage.issues" :key="month">
          {{ month }} · {{ message(reason) }}
        </p>
      </details>
      <ol v-if="result.rows.length" class="timeline">
        <li v-for="(row, i) in result.rows" :key="row.id + '@' + row.time">
          <div
            v-if="
              i === 0 ||
              stamp(result.rows[i - 1]!.time).slice(0, 10) !== stamp(row.time).slice(0, 10)
            "
            class="day"
          >
            {{ stamp(row.time).slice(0, 10) }}
          </div>
          <div class="entry">
            <time :datetime="new Date(row.time).toISOString()">{{
              stamp(row.time).slice(11)
            }}</time>
            <div>
              <strong>{{ row.title }}</strong>
              <p>{{ row.artists.map((a) => a.name || '未知歌手').join(' / ') || '未知歌手' }}</p>
            </div>
          </div>
        </li>
      </ol>
      <p v-else class="empty">
        {{ result.lastAttempt ? '暂无保留期内的播放记录。' : '点击上方「立即同步」获取最近播放。' }}
      </p>
      <div v-if="pages > 1" class="pager">
        <button :disabled="locked || result.page === 1" @click="load(result.page - 1)">
          上一页
        </button>
        {{ result.page }} / {{ pages }}
        <button :disabled="locked || result.page >= pages" @click="load(result.page + 1)">
          下一页
        </button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.history {
  padding-top: 1rem;
  color: #526075;
  font-size: 0.8125rem;
}
.bar,
.controls,
.pager,
.entry {
  display: flex;
  align-items: center;
  gap: 0.65rem;
}
.controls,
.pager {
  flex-wrap: wrap;
  margin: 0.5rem 0;
}
.bar {
  justify-content: space-between;
  margin-bottom: 0.35rem;
}
strong {
  color: #1e293b;
  font-weight: 600;
  font-size: 0.9rem;
}
.bar strong {
  font-size: 1rem;
}
.bar span,
time,
.day {
  font-variant-numeric: tabular-nums;
}
.bar span {
  color: #64748b;
  font-size: 0.84rem;
}
.management {
  margin: 0.8rem 0;
  padding: 0.7rem 1rem;
  background: #f6f8fb;
  border-radius: 0.5rem;
}
summary {
  cursor: pointer;
  font-weight: 600;
  color: #334155;
}
.settings {
  padding-top: 0.25rem;
}
button,
input,
select {
  background: white;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
  padding: 0.32rem 0.65rem;
  max-width: 100%;
  color: #334155;
}
button,
select {
  cursor: pointer;
}
button:disabled {
  opacity: 0.5;
  cursor: default;
}
button:not(:disabled):hover {
  border-color: #bd3341;
}
.primary {
  background: #bd3341;
  color: white;
}
[role='alert'],
.warnings summary {
  color: #a82b38;
}
[role='status'] {
  color: #116246;
}
.range,
.warnings {
  margin: 0.45rem 0;
}
.day {
  color: #9e3041;
  font-weight: 600;
  margin: 1rem 0 0.25rem;
}
.timeline {
  list-style: none;
  padding: 0;
}
.entry {
  padding: 0.55rem 0;
  gap: 1rem;
}
time {
  flex-shrink: 0;
  color: #64748b;
}
.entry > div {
  position: relative;
  border-left: 1px solid #e0e5eb;
  padding-left: 1.25rem;
  min-width: 0;
}
.entry > div:before {
  content: '';
  display: block;
  position: absolute;
  left: -4px;
  top: 0.55rem;
  width: 7px;
  height: 7px;
  background: #c13e4b;
  border-radius: 50%;
  box-shadow: 0 0 0 3px #fce9ec;
}
.pager {
  justify-content: center;
}
.empty {
  padding: 2rem 0;
  text-align: center;
}
</style>
