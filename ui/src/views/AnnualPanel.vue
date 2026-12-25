<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { AccountError, request } from '../account'
import { amount, ranges, hour, hourRange, height, type Annual, type Month } from '../annual'

const props = defineProps<{ revision: string; disabled: boolean }>()
const emit = defineEmits<{ working: [boolean]; refresh: [] }>()
const data = shallowRef<Annual>()
const error = ref('')
const message = ref('')
const loading = ref(false)
const syncing = ref(false)
const locked = computed(() => props.disabled || loading.value)
const selected = ref(0)
const metric = ref<'musicRaw' | 'plays'>('musicRaw')
const focusHour = ref(0)
const current = computed(() => Number(data.value?.today.slice(0, 4)))
const years = computed(() =>
  Array.from({ length: current.value - 2009 }, (_, i) => String(current.value - i)),
)
const coverage = computed(() => data.value?.coverage)
const monthly = computed(() => data.value?.months[selected.value])
const maxMonth = computed(() =>
  Math.max(0, ...(data.value?.months.map((m) => Number(m[metric.value] ?? 0)) ?? [])),
)
const tiedSongs = computed(() => {
  const d = data.value
  return d && d.distinctSongs && d.distinctSongs > 1 && d.songs[0]
    ? d.songs[0].plays * d.distinctSongs === d.plays
    : false
})
const maxHour = computed(() => Math.max(0, ...(data.value?.hours ?? [])))
const peaks = computed(() =>
  data.value?.hours.flatMap((n, i) => (n === maxHour.value && n > 0 ? [hourRange(i)] : [])),
)
const badges = computed(() => {
  if (!data.value) return []
  const d = data.value
  return [
    ['分日音乐时长原值', d.musicRaw],
    ['已记录次数', d.plays],
    ['不同歌曲', d.distinctSongs],
    ['已识别歌手', d.knownArtists],
  ] as const
})
function describe(m: Month) {
  const value = m[metric.value]
  return (
    m.month +
    ' · ' +
    (metric.value === 'musicRaw' ? '音乐时长原值' : '已记录次数') +
    ' ' +
    (value == null ? '缺失' : amount(value))
  )
}
let disposed = false
async function load(year?: string, sync = false) {
  if (loading.value) return
  loading.value = true
  syncing.value = sync
  message.value = ''
  error.value = ''
  if (sync) emit('working', true)
  let saved = false
  try {
    if (sync) {
      await request('footprints', 'POST', props.revision)
      saved = true
      if (disposed) return
    }
    const next = await request<Annual>('annual', 'GET', props.revision, undefined, {
      query: year ? { year } : {},
    })
    if (disposed) return
    if (data.value?.year !== next.year) {
      metric.value = next.musicRaw == null && next.plays != null ? 'plays' : 'musicRaw'
      selected.value = next.months.length - 1
    }
    data.value = next
    focusHour.value = Math.max(0, next.hours.indexOf(maxHour.value))
    if (sync) message.value = '年度足迹已更新。选择年份查看对应的网易云汇总。'
  } catch (e) {
    if (disposed) return
    const reason = e instanceof AccountError ? e.message : ''
    if (reason === 'changed' || reason === 'forbidden') {
      data.value = undefined
      error.value = '账号或权限已更新，请刷新账号状态。'
      emit('refresh')
    } else if (sync && !saved) {
      error.value =
        reason === 'partial'
          ? '返回的年份不全，已保留原足迹。'
          : '年度足迹同步未完成，请检查私有服务和登录状态。本站统计仍可查看。'
    } else {
      data.value = undefined
      error.value = '读取本地报告失败，请刷新后重试。'
    }
  } finally {
    loading.value = false
    syncing.value = false
    if (sync && !disposed) {
      emit('working', false)
      emit('refresh')
    }
  }
}
function changeYear(e: Event) {
  const control = e.target as HTMLSelectElement
  void load(control.value)
  control.value = data.value!.year
}
onMounted(() => load())
onBeforeUnmount(() => {
  disposed = true
  if (syncing.value) emit('working', false)
})
</script>

<template>
  <section class="annual" :aria-busy="loading" aria-label="年度听歌报告">
    <header>
      <div>
        <h3>年度听歌报告</h3>
        <p>管理版 · 北京时间 · 访客可见内容由公开范围决定</p>
      </div>
      <div class="actions">
        <template v-if="data">
          <button
            :disabled="locked || data.year === '2010'"
            @click="load(String(Number(data.year) - 1))"
          >
            上年
          </button>
          <select aria-label="报告年份" :disabled="locked" :value="data.year" @change="changeYear">
            <option v-for="y in years" :key="y" :value="y">
              {{ y }} 年{{ data.availableYears.includes(y) ? '' : ' · 暂无数据' }}
            </option>
          </select>
          <button
            :disabled="locked || Number(data.year) === current"
            @click="load(String(Number(data.year) + 1))"
          >
            下年
          </button>
        </template>
        <button :disabled="locked" @click="load(data?.year)">
          {{ loading && !syncing ? '读取中…' : '刷新报告' }}
        </button>
      </div>
    </header>
    <p v-if="error && !data" role="alert">{{ error }}</p>
    <template v-if="data && coverage">
      <div class="cover">
        <div class="record" aria-hidden="true">
          <span>{{ data.year }}</span>
        </div>
        <div class="cover-text">
          <p>{{ data.year }} 年 · {{ data.year === String(current) ? '截至今日' : '年度回顾' }}</p>
          <h4 v-if="coverage.active">
            至少有 <b>{{ amount(coverage.active) }}</b> 天听了音乐
          </h4>
          <h4 v-else-if="coverage.reported || coverage.recorded">尚未确认活跃日</h4>
          <h4 v-else>{{ data.footprint ? '年度足迹简报' : '这一年暂无可用日统计' }}</h4>
          <p>{{ data.from }} 至 {{ data.through }} · {{ coverage.days }} 天</p>
        </div>
      </div>
      <template v-if="coverage.reported || coverage.recorded || coverage.limited">
        <div class="metrics">
          <div v-for="[label, value] in badges" :key="label">
            {{ label }}<b>{{ amount(value) }}</b>
          </div>
        </div>
        <div class="source">
          <p>
            <strong>网易云分日报表</strong> 可用 {{ coverage.reported }} 天，其中
            {{ coverage.positive }} 天时长为正，{{ coverage.provisional }} 天待结算。受限
            {{ coverage.limited }} 天，不计入合计。
          </p>
          <p>
            <strong>本站播放记录</strong>
            <template v-if="coverage.recorded"
              >{{ coverage.recorded }} 天有部分记录，能确认全天完整采集的日期为 0 天。</template
            >
            <template v-else>尚未取得任何日期的播放明细。</template
            ><span v-if="coverage.expired">{{ coverage.expired }} 天明细已过期，保留统计。</span>
          </p>
          <p>
            报表时长为正或有播放记录的日期计为活跃日，同一天只算一次。<template v-if="coverage.both"
              >两类数据均可用 {{ coverage.both }} 天。</template
            ><template v-if="coverage.missing">两类数据均缺失 {{ coverage.missing }} 天。</template
            >报表为零不能证明未播放。
          </p>
          <p v-if="data.recentIssue || data.months.some((m) => m.reportIssue)" class="notice">
            部分同步或补录未完成，报告仅使用已保存的数据。
          </p>
        </div>
        <section class="section">
          <div class="row">
            <h4>每月收听</h4>
            <div class="actions">
              <button :aria-pressed="metric === 'musicRaw'" @click="metric = 'musicRaw'">
                音乐时长原值
              </button>
              <button :aria-pressed="metric === 'plays'" @click="metric = 'plays'">
                已记录次数
              </button>
            </div>
          </div>
          <div class="bars monthly">
            <button
              v-for="(m, i) in data.months"
              :key="m.month"
              :aria-label="describe(m)"
              :title="describe(m)"
              :aria-pressed="selected === i"
              @click="selected = i"
            >
              <span
                class="bar"
                :class="{
                  missing: m[metric] == null,
                  zero: Number(m[metric]) === 0 && m[metric] != null,
                }"
              >
                <i :style="{ height: height(Number(m[metric]), maxMonth) }"></i>
              </span>
              <span>{{ i + 1 }}月</span>
            </button>
          </div>
          <div v-if="monthly" class="inspect" aria-live="polite">
            <strong>{{ describe(monthly) }}</strong>
            <p>
              报表可用 {{ monthly.reported.length }} / {{ monthly.days }} 天 ·
              {{ ranges(monthly.reported)
              }}<span v-if="monthly.provisional"> · 待结算 {{ monthly.provisional }} 天</span>
            </p>
            <p v-if="monthly.limited.length">报表受限 · {{ ranges(monthly.limited) }}</p>
            <p>有播放记录 {{ monthly.recorded.length }} 天 · {{ ranges(monthly.recorded) }}</p>
          </div>
          <p class="caption">
            选择月份查看覆盖日期。斜纹为缺失，底线为零。音乐时长仅合计分日音乐字段，单位待确认。
          </p>
        </section>
      </template>
      <p class="empty" v-else>
        本地没有这一年的分日报表和播放记录。可以在「最近播放」中按月补录报表。
      </p>
      <template v-if="data.plays != null">
        <section class="section">
          <div class="row">
            <h4>一天中的收听时段</h4>
            <strong v-if="peaks?.length"
              >高峰 {{ peaks.join('、') }} · {{ amount(maxHour) }} 次</strong
            >
          </div>
          <div class="bars hours">
            <button
              v-for="(n, i) in data.hours"
              :key="i"
              :aria-label="hourRange(i) + ' 已记录 ' + n + ' 次'"
              :aria-pressed="focusHour === i"
              @click="focusHour = i"
              @focus="focusHour = i"
              @mouseenter="focusHour = i"
            >
              <span class="bar" :class="{ zero: n === 0 }"
                ><i :style="{ height: height(n, maxHour) }"></i
              ></span>
              <span>{{ i % 4 === 0 ? hour(i).slice(0, 2) : '' }}</span>
            </button>
          </div>
          <p class="caption" aria-live="polite">
            {{ hourRange(focusHour) }} · 已记录
            {{ amount(data.hours[focusHour]) }} 次。分布仅覆盖已获取记录，重复播放可能被合并。
          </p>
        </section>
        <p class="tie-note" v-if="tiedSongs">
          {{ amount(data.distinctSongs) }} 首歌各有
          {{ amount(data.songs[0]?.plays) }} 条记录，无法按次数区分偏好。<template
            v-if="(data.distinctSongs ?? 0) > 10"
            >下方按歌曲 ID 展示其中 10 首。</template
          >
        </p>
        <div class="rankings section">
          <section>
            <h4>{{ tiedSongs ? '已记录歌曲' : '常听歌曲' }}</h4>
            <ol class="songs">
              <li v-for="(song, i) in data.songs" :key="i">
                <span v-if="tiedSongs" aria-hidden="true" class="disc"></span>
                <span v-else>{{ song.rank }}</span>
                <div>
                  <strong>{{ song.title }}</strong>
                  <p>{{ song.artists.join(' / ') || '未知歌手' }}</p>
                </div>
                <b>{{ amount(song.plays) }} 次</b>
              </li>
            </ol>
          </section>
          <section>
            <h4>常听歌手</h4>
            <ol v-if="data.artists.length" class="artists">
              <li v-for="a in data.artists" :key="a.id">
                <span>{{ a.rank }}</span>
                <div>
                  <strong>{{ a.name || '未知歌手' }}</strong>
                  <p>有记录 {{ a.observedDays }} 天</p>
                </div>
                <b>{{ amount(a.plays) }} 次</b>
              </li>
            </ol>
            <p class="empty" v-else>未取得有效的歌手信息。</p>
          </section>
        </div>
        <p class="caption">
          各展示最多 10 项，同次数并列。合唱中每位可识别歌手分别计入。<span
            v-if="data.incompleteCredits"
            >{{ amount(data.incompleteCredits) }} 条记录的歌手信息不全。</span
          >
        </p>
      </template>
      <p class="empty" v-else-if="coverage.reported || coverage.limited">
        本年只有分日报表，无法还原歌曲、歌手和收听时段。
      </p>
      <section class="footprints">
        <div class="row">
          <h4>网易云年度足迹</h4>
          <button :disabled="locked" @click="load(data.year, true)">
            {{ syncing ? '正在同步…' : '同步历年足迹' }}
          </button>
        </div>
        <div v-if="data.footprint" class="counters">
          <p>
            播放量原值 <strong>{{ amount(data.footprint.playNum) }}</strong>
          </p>
          <p>
            时长原值 <strong>{{ amount(data.footprint.playDuration) }}</strong>
          </p>
        </div>
        <p v-else>
          {{ data.footprintsAt ? '网易云未提供所选年份的足迹。' : '尚未同步年度足迹。' }}
        </p>
        <p class="caption">
          点击同步将访问网易云，单独保存历年汇总。播放量定义和时长单位待确认，不与本站统计相加。
          <span v-if="data.footprintsAt"
            >更新于
            {{
              new Date(data.footprintsAt).toLocaleDateString('zh-CN', {
                timeZone: 'Asia/Shanghai',
              })
            }}。</span
          >
        </p>
        <p v-if="message" role="status">{{ message }}</p>
        <p v-if="error" role="alert">{{ error }}</p>
      </section>
    </template>
  </section>
</template>
<style scoped>
.annual {
  --ink: #1e293b;
  --red: #ae2942;
  --line: #e5e9f0;
  color: #536276;
  font-size: 0.8125rem;
  line-height: 1.65;
  font-variant-numeric: tabular-nums;
  padding: 1.1rem 0 0.25rem;
  overflow-wrap: anywhere;
}
header,
.row,
.actions,
.counters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 0.5rem;
}
header,
.row {
  justify-content: space-between;
}
h3,
h4,
strong,
b {
  color: var(--ink);
  font-weight: 600;
}
h3 {
  font-size: 1rem;
}
h4 {
  font-size: 0.94rem;
}
button,
select {
  cursor: pointer;
  color: #334155;
  font: inherit;
  padding: 0.32rem 0.62rem;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
  background: white;
  min-width: 0;
}
button:disabled,
select:disabled {
  opacity: 0.45;
  cursor: default;
}
button:enabled:hover,
button[aria-pressed='true'] {
  border-color: #df9caf;
  background: #fff5f7;
  color: var(--red);
}
:focus-visible {
  outline: 2px solid #155e75;
  outline-offset: 2px;
}
[role='alert'],
.notice {
  color: #974014;
}
[role='status'] {
  color: #116246;
}
.cover {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  padding: 1.6rem 2rem;
  border-radius: 0.8rem;
  background: linear-gradient(110deg, #351d3b, #912440 67%, #e5745b);
  margin: 1rem 0;
  color: #ffe3da;
}
.cover-text {
  position: relative;
  max-width: 76%;
}
.cover-text p:first-child {
  letter-spacing: 0.12em;
}
.cover h4 {
  color: white;
  font-size: clamp(1.25rem, 2.5vw, 1.7rem);
  font-weight: 500;
  margin: 0.5rem 0;
  line-height: 1.4;
}
.cover b {
  color: #ffe6bc;
  font-size: 1.5em;
  line-height: 1;
}
.record {
  width: clamp(11rem, 32%, 17rem);
  position: absolute;
  top: 50%;
  right: 5%;
  transform: translateY(-50%) rotate(12deg);
  aspect-ratio: 1;
  display: grid;
  place-items: center;
  border-radius: 50%;
  box-shadow: -0.8rem 0.7rem 2rem #390d275e;
  background:
    repeating-radial-gradient(transparent 0 2px, #fff1 2.5px 3px),
    conic-gradient(
      #251529,
      #653d53 15%,
      #201626 32%,
      #1d1722 50%,
      #573749 65%,
      #1f1727 80%,
      #251529
    );
}
.record span {
  width: 37%;
  aspect-ratio: 1;
  display: grid;
  place-items: end center;
  padding-bottom: 6%;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #591935;
  background: radial-gradient(#371628 0 6%, #ffcd92 7% 10%, #ed9878 11%);
  border-radius: 50%;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  background: #f7f9fc;
  border: 1px solid var(--line);
  border-radius: 0.65rem;
}
.metrics div {
  padding: 0.65rem 1rem;
}
.metrics b {
  display: block;
  font-size: 1.28rem;
}
.source {
  margin-top: 0.9rem;
}
.source p + p,
.footprints p {
  margin-top: 0.25rem;
}
.section {
  margin-top: 1.15rem;
  padding-top: 1.05rem;
  border-top: 1px solid var(--line);
}
.caption {
  color: #64748b;
  margin-top: 0.6rem;
}
.bars {
  display: flex;
  gap: clamp(2px, 0.6vw, 0.65rem);
  margin: 0.8rem 0 0.5rem;
}
.bars button {
  display: grid;
  flex: 1;
  grid-template-rows: 7rem 1.55rem;
  gap: 0.35rem;
  align-items: end;
  justify-items: center;
  border: none;
  font-size: 0.75rem;
  padding: 0.3rem 0;
  border-radius: 0.3rem;
}
.bar {
  display: flex;
  align-items: end;
  width: min(72%, 2.6rem);
  height: 100%;
  border-radius: 0.3rem;
  background: #f2f4f8;
  overflow: hidden;
}
.bar i {
  width: 100%;
  border-radius: 0.3rem 0.3rem 0 0;
  background: #d57482;
}
.bars button:is(:hover, [aria-pressed='true']) i {
  background: var(--red);
}
.bar.missing {
  background: repeating-linear-gradient(-45deg, #f8fafc 0 4px, #e4e9f1 4px 6px);
}
.bar.zero {
  border-bottom: 3px solid #8998ab;
}
.hours button {
  grid-template-rows: 5rem 1.25rem;
  padding-bottom: 0.2rem;
}
.hours .bar {
  width: 88%;
}
.hours i {
  background: #4d9997;
}
.hours button:is(:hover, [aria-pressed='true']) i {
  background: #0f686a;
}
.inspect,
.footprints,
.empty {
  background: #f7f9fc;
  padding: 0.8rem 1rem;
  border-radius: 0.6rem;
}
.inspect strong {
  display: block;
  margin-bottom: 0.2rem;
}
.empty,
.footprints {
  margin-top: 1.1rem;
}
.tie-note {
  margin-top: 1rem;
  padding: 0.65rem 0.9rem;
  background: #f7f9fc;
  border-radius: 0.6rem;
}
.disc {
  display: block;
  border-radius: 50%;
  width: 1rem;
  height: 1rem;
  justify-self: center;
  background: radial-gradient(circle, #fff 0 12%, #d27582 13% 37%, #483749 38%);
}
.rankings {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1.8rem;
}
ol {
  padding: 0;
  list-style: none;
  margin: 0.5rem 0 0;
}
li {
  display: grid;
  grid-template-columns: 1.4rem minmax(0, 1fr) auto;
  align-items: center;
  gap: 0.55rem;
  padding: 0.45rem 0;
  border-bottom: 1px solid #f0f2f5;
}
li span {
  text-align: center;
  color: #64748b;
}
li:nth-child(-n + 3) span {
  color: var(--red);
  font-weight: 700;
}
li p {
  font-size: 0.75rem;
  color: #64748b;
}
.counters {
  gap: 1.5rem;
}
.counters strong {
  margin-left: 0.4rem;
  font-size: 1.06rem;
}
@media (max-width: 700px) {
  .cover {
    padding: 1.25rem 1rem;
  }
  .record {
    width: 10rem;
    right: -3rem;
  }
  .record span {
    font-size: 0.65rem;
  }
  .cover-text {
    max-width: 74%;
    font-size: 0.74rem;
  }
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .metrics div {
    padding: 0.5rem 0.7rem;
  }
  .rankings {
    grid-template-columns: minmax(0, 1fr);
    gap: 1rem;
  }
  .bars button {
    font-size: 0.65rem;
    white-space: nowrap;
  }
  .actions {
    gap: 0.3rem;
  }
  .actions button,
  select {
    padding: 0.32rem 0.46rem;
  }
  .counters {
    gap: 0.2rem 0.8rem;
  }
}
@media (max-width: 420px) {
  .record {
    right: -3.6rem;
  }
  .cover-text {
    max-width: 78%;
  }
  .cover h4 {
    font-size: 1rem;
  }
  .bars {
    gap: 1px;
  }
  .bars button {
    font-size: 0.61rem;
  }
}
</style>
