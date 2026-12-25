<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { AccountError, request } from '../account'

import type { Day } from '../insights'
type Month = {
  month: string
  today: string
  days: Day[]
  observedDays: number
  reportDays: number
  missingDays: number
  reportIssue?: string
  recentIssue?: string
}
type Ranking = {
  today: string
  period: string
  source: string
  issue?: string
  observations?: {
    from: string
    through: string
    days: number
    expiredDays: number
    plays?: number
    incompleteCredits: number
  }
  chart?: {
    updatedAt: number
    tracks?: number
    matched: number
    viaHistory: number
    missingCounts: number
    incompleteCredits: number
    duplicates: number
    countedPlays?: number
  }
  page: number
  size: number
  total: number
  maximum: number
  rows: { rank: number; id: string; name?: string; plays: number; observedDays?: number }[]
}
const props = defineProps<{ revision: string; mode: 'artists' | 'daily'; disabled: boolean }>()
const emit = defineEmits<{ refresh: [] }>()
const period = ref('30d')
const month = ref('')
const today = ref('')
const page = ref(1)
const ranking = ref<Ranking>()
const daily = ref<Month>()
const filtered = ref(false)
const loading = ref(false)
const error = ref('')
const showMonth = computed(() => props.mode === 'daily' || period.value === 'month')
const currentMonth = computed(() => today.value.slice(0, 7))
const labels: Record<string, string> = {
  '7d': '近 7 天',
  '30d': '近 30 天',
  '90d': '近 90 天',
  month: '指定月份',
  history: '全部本地记录',
  week: '一周歌曲榜',
  all: '历史歌曲榜',
}
const pages = computed(() =>
  ranking.value ? Math.ceil(ranking.value.total / ranking.value.size) : 0,
)
const visibleDays = computed(() =>
  (daily.value?.days ?? []).filter((d) => !filtered.value || d.recordedPlays != null),
)
const rawMax = computed(() =>
  Math.max(1, ...(daily.value?.days ?? []).map((d) => d.musicDurationRaw ?? 0)),
)
const notices: Record<string, string> = {
  changed: '账号已变更，请刷新后重试。',
  busy: '账号正在操作中，请稍后重试。',
  storage: '历史数据读取失败，请检查本地存储。',
  settings: '统计范围无效，请选择 2010 年 1 月至本月的月份。',
  forbidden: '需要音乐账号管理权限。',
}
const stamp = (time: number) =>
  new Date(time + 28800000).toISOString().slice(0, 16).replace('T', ' ')
let sequence = 0
async function load() {
  const ticket = ++sequence
  ranking.value = undefined
  daily.value = undefined
  error.value = ''
  loading.value = true
  const query: Record<string, string> = {}
  if (showMonth.value && month.value) query.month = month.value
  if (props.mode === 'artists') {
    query.period = period.value
    query.page = String(page.value)
  }
  try {
    const result = await request<Month | Ranking>(props.mode, 'GET', props.revision, undefined, {
      query,
    })
    if (ticket !== sequence) return
    today.value = result.today
    if (!month.value) month.value = currentMonth.value
    if ('days' in result) daily.value = result
    else ranking.value = result
  } catch (e) {
    if (ticket !== sequence) return
    const reason = e instanceof AccountError ? e.message : ''
    error.value = notices[reason] || '无法读取统计，请稍后重试。'
    if (reason === 'changed') emit('refresh')
  } finally {
    if (ticket === sequence) loading.value = false
  }
}
function first() {
  page.value = 1
  filtered.value = false
  void load()
}
function turn(n: number) {
  page.value = n
  void load()
}
function choose(value: string) {
  if (!/^20\d\d-(0[1-9]|1[0-2])$/.test(value) || value < '2010-01' || value > currentMonth.value) {
    error.value = notices.settings!
    return
  }
  month.value = value
  first()
}
function inputMonth(e: Event) {
  const input = e.target as HTMLInputElement
  choose(input.value)
  input.value = month.value
}
function move(n: number) {
  const d = new Date(month.value + '-01T00:00:00Z')
  d.setUTCMonth(d.getUTCMonth() + n)
  choose(d.toISOString().slice(0, 7))
}
function source(row: Day) {
  if (row.expired) return '明细已过期'
  if (row.reportSource && row.recordedPlays != null) return '记录与报表'
  if (row.reportSource) return '仅报表'
  return row.recordedPlays != null ? '仅记录' : '缺失'
}
watch(() => [props.revision, props.mode], first, { immediate: true })
onBeforeUnmount(() => sequence++)
</script>

<template>
  <section
    class="listening"
    :aria-label="mode === 'daily' ? '每日听歌统计' : '常听歌手排行'"
    :aria-busy="loading"
  >
    <div class="head">
      <div>
        <h3>{{ mode === 'daily' ? '每日听歌统计' : '常听歌手排行' }}</h3>
        <p>仅管理后台可见 · 北京时间</p>
      </div>
      <div class="tools">
        <select
          v-if="mode === 'artists'"
          v-model="period"
          aria-label="排行来源和周期"
          :disabled="disabled"
          @change="first"
        >
          <optgroup label="本地播放记录">
            <option v-for="key in ['7d', '30d', '90d', 'month', 'history']" :key="key" :value="key">
              {{ labels[key] }}
            </option>
          </optgroup>
          <optgroup label="网易云歌曲榜聚合">
            <option value="week">一周歌曲榜</option>
            <option value="all">历史歌曲榜</option>
          </optgroup>
        </select>
        <button :disabled="disabled || loading" @click="load">刷新统计</button>
      </div>
    </div>
    <div v-if="showMonth && month" class="months">
      <button :disabled="disabled || month <= '2010-01'" @click="move(-1)">上月</button>
      <input
        type="month"
        aria-label="统计月份"
        :value="month"
        min="2010-01"
        :max="currentMonth"
        :disabled="disabled"
        @change="inputMonth"
      />
      <button :disabled="disabled || month >= currentMonth" @click="move(1)">下月</button>
      <button v-if="month !== currentMonth" :disabled="disabled" @click="choose(currentMonth)">
        本月
      </button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="loading" role="status">正在读取本地统计…</p>
    <template v-if="ranking">
      <div v-if="ranking.observations" class="scope">
        <strong
          >本地播放记录 · {{ ranking.observations.from }} 至
          {{ ranking.observations.through }}</strong
        >
        <p>
          有记录 {{ ranking.observations.days }} 天 · 已记录
          {{ ranking.observations.plays ?? '—' }} 次 · 已识别 {{ ranking.total }} 位歌手
        </p>
        <p v-if="ranking.observations.expiredDays">
          包含 {{ ranking.observations.expiredDays }} 天已过期明细的汇总。
        </p>
        <p v-if="ranking.observations.incompleteCredits">
          {{ ranking.observations.incompleteCredits }} 条记录的歌手信息不全，排名只计可识别的歌手。
        </p>
        <p>仅覆盖已获取记录。网易云可能合并同一首歌的多次播放。</p>
      </div>
      <div v-if="ranking.chart" class="scope">
        <strong
          >网易云{{ labels[ranking.period] }}聚合<span v-if="ranking.chart.updatedAt">
            · 快照 {{ stamp(ranking.chart.updatedAt) }}</span
          ></strong
        >
        <p v-if="ranking.chart.tracks != null">
          纳入 {{ ranking.chart.matched }} / {{ ranking.chart.tracks }} 首 · 纳入曲目的播放次数
          {{ ranking.chart.countedPlays ?? '—' }} · 已识别 {{ ranking.total }} 位歌手
        </p>
        <p v-if="ranking.chart.viaHistory">
          其中 {{ ranking.chart.viaHistory }} 首通过本地曲目 ID 匹配歌手。
        </p>
        <p
          v-if="
            ranking.chart.incompleteCredits ||
            ranking.chart.missingCounts ||
            ranking.chart.duplicates
          "
        >
          歌手信息不全 {{ ranking.chart.incompleteCredits }} 首 · 缺少播放次数
          {{ ranking.chart.missingCounts }} 首 · 跳过重复 {{ ranking.chart.duplicates }} 首
        </p>
        <p
          v-if="ranking.chart.tracks != null && ranking.chart.matched < ranking.chart.tracks"
          class="partial"
        >
          其余
          {{ ranking.chart.tracks - ranking.chart.matched }} 首未计入，当前排名仅覆盖已匹配的歌曲。
        </p>
        <p>歌曲播放次数来自网易云，歌手排名由本站计算。与本地播放记录分开统计。</p>
      </div>
      <p v-if="ranking.issue" class="notice">本次来源同步未完成，仅展示仍可用的本地数据。</p>
      <p class="explain">
        合唱按歌手 ID 分别计次，同一位歌手每次只计一次。相同次数并列，歌手次数不能相加作为播放总量。
      </p>
      <ol v-if="ranking.rows.length" class="artists">
        <li v-for="artist in ranking.rows" :key="artist.id">
          <span class="position" :class="{ top: artist.rank <= 3 }">{{ artist.rank }}</span>
          <div class="identity">
            <strong>{{ artist.name || '歌手 ' + artist.id }}</strong>
            <span v-if="artist.observedDays != null">{{ artist.observedDays }} 天有记录</span>
            <div class="scale" aria-hidden="true">
              <i :style="{ width: (artist.plays / ranking.maximum) * 100 + '%' }"></i>
            </div>
          </div>
          <b>{{ artist.plays }} 次</b>
        </li>
      </ol>
      <p v-else class="empty">
        {{
          ranking.chart?.tracks == null && ranking.chart
            ? '暂无榜单快照。请先同步数据。'
            : '所选范围暂无可识别的歌手记录。'
        }}
      </p>
      <div v-if="pages > 1" class="pager">
        <button :disabled="disabled || ranking.page === 1" @click="turn(ranking.page - 1)">
          上一页
        </button>
        <span>{{ ranking.page }} / {{ pages }}</span>
        <button :disabled="disabled || ranking.page >= pages" @click="turn(ranking.page + 1)">
          下一页
        </button>
      </div>
    </template>
    <template v-if="daily">
      <div class="scope">
        <strong>{{ daily.month }} · {{ daily.days.length }} 个日期</strong>
        <p>
          有播放记录 {{ daily.observedDays }} 天 · 有报表 {{ daily.reportDays }} 天 · 两者均缺失
          {{ daily.missingDays }} 天
        </p>
        <p>
          次数、歌曲与歌手只统计已获取记录。音乐时长来自网易云分日报表，不含播客和有声书。原值单位待确认，仅作相对比较。
        </p>
      </div>
      <p v-if="daily.reportIssue || daily.recentIssue" class="notice">
        部分来源同步异常，已有数据仍保留。可在最近播放中查看缺口或重试补录。
      </p>
      <div class="legend">
        <label><input v-model="filtered" type="checkbox" /> 只看有播放记录的日期</label>
        <span>— 未取得 · * 歌手信息不全</span>
      </div>
      <table v-if="visibleDays.length" class="days">
        <thead>
          <tr>
            <th>日期</th>
            <th>已记录<br />次数</th>
            <th>不同<br />歌曲</th>
            <th>已识别<br />歌手</th>
            <th>时长<br />原值</th>
            <th>覆盖情况</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="d in visibleDays" :key="d.date" :data-date="d.date">
            <th scope="row">{{ d.date.slice(5) }}</th>
            <td>{{ d.recordedPlays ?? '—' }}</td>
            <td>{{ d.distinctSongs ?? '—' }}</td>
            <td>
              {{ d.knownArtists ?? '—'
              }}<span
                v-if="d.incompleteCredits"
                :title="d.incompleteCredits + ' 条记录的歌手信息不全'"
                >*</span
              >
            </td>
            <td>
              <div class="raw">
                {{ d.musicDurationRaw ?? '—'
                }}<i
                  v-if="d.musicDurationRaw"
                  aria-hidden="true"
                  :style="{ width: (d.musicDurationRaw / rawMax) * 100 + '%' }"
                ></i>
              </div>
            </td>
            <td>
              <span class="kind" :class="{ observed: d.recordedPlays != null }">{{
                source(d)
              }}</span>
              <small v-if="d.provisional">待结算</small><small v-if="d.limited">受限</small>
            </td>
          </tr>
        </tbody>
      </table>
      <p v-else class="empty">本月没有已获取的播放记录。取消筛选可查看报表。</p>
      <p class="explain">报表中的 0 仅表示时长原值为零。缺少逐次记录时，无法判断实际播放次数。</p>
    </template>
  </section>
</template>

<style scoped>
.listening {
  padding: 1.15rem 0 0.25rem;
  color: #536276;
  font-size: 0.8125rem;
  font-variant-numeric: tabular-nums;
}
.head,
.tools,
.months,
.pager,
.legend,
.artists li {
  display: flex;
  align-items: center;
  gap: 0.6rem;
}
.head,
.tools,
.months,
.legend {
  flex-wrap: wrap;
}
.head,
.legend {
  justify-content: space-between;
}
h3,
b,
strong,
th {
  color: #1e293b;
  font-weight: 600;
}
h3 {
  font-size: 1rem;
}
button,
select,
input[type='month'] {
  max-width: 100%;
  background: white;
  color: #334155;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
  padding: 0.35rem 0.65rem;
  font: inherit;
}
select,
button,
label {
  cursor: pointer;
}
button:disabled,
select:disabled {
  opacity: 0.45;
  cursor: default;
}
button:hover:enabled {
  border-color: #bd3341;
  color: #a52d39;
}
input {
  accent-color: #ba3040;
}
.months,
.scope,
.explain,
.legend,
.notice {
  margin: 0.85rem 0;
}
.scope {
  background: #f6f8fb;
  border-radius: 0.55rem;
  padding: 0.8rem 1rem;
}
.scope strong {
  font-size: 0.875rem;
}
.scope p {
  margin: 0.23rem 0;
}
.partial,
[role='alert'],
.notice {
  color: #a34719;
}
.empty,
[role='status'] {
  text-align: center;
  padding: 2rem 0.5rem;
}
.artists {
  list-style: none;
  padding: 0;
}
.artists li {
  padding: 0.72rem 0;
  border-bottom: 1px solid #eef1f5;
  gap: 1rem;
}
.position {
  width: 1.7rem;
  height: 1.7rem;
  display: grid;
  place-items: center;
  color: #526075;
  background: #f1f4f8;
  border-radius: 0.45rem;
  font-weight: 600;
}
.position.top {
  color: #b3273b;
  background: #fce9ed;
}
.identity {
  flex: 1;
  min-width: 0;
}
.identity strong,
b {
  font-size: 0.9rem;
}
.identity span {
  margin-left: 0.6rem;
  color: #66768a;
  font-size: 0.75rem;
}
.scale {
  height: 5px;
  background: #edf0f4;
  border-radius: 0.4rem;
  margin-top: 0.4rem;
}
.scale i,
.raw i {
  display: block;
  background: #cb5260;
  border-radius: 0.4rem;
  height: 100%;
}
.pager {
  justify-content: center;
  margin-top: 1rem;
}
.days {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  text-align: center;
  font-size: 0.815rem;
}
.days td,
.days th {
  padding: 0.65rem 0.2rem;
  border-bottom: 1px solid #edf0f3;
  vertical-align: middle;
  text-align: center;
  line-height: 1.45;
}
.days thead th {
  background: #f6f8fb;
}
.days th:last-child {
  width: 25%;
}
.days tbody tr:hover {
  background: #fbfcfd;
}
.kind {
  color: #58667b;
}
.observed {
  color: #117555;
}
.days small {
  margin-left: 0.4rem;
  color: #965312;
  font-size: 0.75rem;
}
.raw {
  position: relative;
  max-width: 7rem;
  margin: auto;
}
.raw i {
  position: absolute;
  bottom: -0.27rem;
  left: 0;
  height: 3px;
  background: #de7b85;
}
@media (max-width: 600px) {
  .tools,
  .months {
    gap: 0.35rem;
  }
  .days,
  .days small {
    font-size: 0.75rem;
  }
  .days td,
  .days th {
    padding: 0.55rem 0.05rem;
  }
  .days th:first-child {
    width: 16%;
  }
  .days th:last-child {
    width: 24%;
  }
  .days small {
    display: block;
    margin: 0;
  }
  .artists li {
    gap: 0.6rem;
  }
  .months input {
    flex: 1 1 7.8rem;
    min-width: 0;
  }
  .months button {
    padding: 0.35rem 0.45rem;
  }
}
</style>
