<script setup lang="ts">
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import {
  describe,
  label,
  lines,
  metrics,
  paired,
  point,
  shift,
  span,
  summarize,
  type Series,
  type Metric,
} from '../insights'

const props = defineProps<{ data: Series; metric: Metric; disabled: boolean }>()
const emit = defineEmits<{ change: [Record<string, string>] }>()
const from = ref(props.data.current.from)
const through = ref(props.data.current.through)
const compare = ref('previous')
const custom = ref(props.data.comparison?.from ?? from.value)
const cursor = ref(0)
const width = ref(800)
const plot = ref<HTMLElement>()
const height = 200
const current = computed(() => props.data.current.days.map((d) => point(d, props.metric)))
const reference = computed(() =>
  (props.data.comparison?.days ?? []).map((d) => point(d, props.metric)),
)
const summary = computed(() => summarize(current.value))
const prior = computed(() => summarize(reference.value))
const change = computed(() => paired(current.value, reference.value))
const ceiling = computed(() =>
  Math.max(
    4,
    4 * Math.ceil(Math.max(summary.value.peak?.value ?? 0, prior.value.peak?.value ?? 0) / 4),
  ),
)
const series = computed(() =>
  [reference.value, current.value].map((data) => lines(data, ceiling.value, width.value, height)),
)
const count = computed(() => current.value.length)
const x = (n: number) =>
  count.value === 1 ? width.value / 2 : (n * width.value) / (count.value - 1)
const acrossYears = computed(
  () => props.data.current.from.slice(0, 4) !== props.data.current.through.slice(0, 4),
)
const shortDate = (date: string) => (acrossYears.value ? date : date.slice(5))
const dates = computed(() => {
  const spacing = acrossYears.value ? 115 : 72
  const n = Math.min(count.value, Math.max(2, Math.min(6, Math.floor(width.value / spacing))))
  return Array.from({ length: n }, (_, i) => {
    const index = n === 1 ? 0 : Math.round((i * (count.value - 1)) / (n - 1))
    return { date: shortDate(current.value[index]!.day.date), x: x(index) }
  })
})
const rangeDays = computed(() => span(from.value, through.value))
const refFrom = computed(() => {
  if (!Number.isInteger(rangeDays.value) || rangeDays.value < 1 || rangeDays.value > 731) return ''
  if (compare.value === 'previous') return shift(from.value, -rangeDays.value)
  return compare.value === 'custom' ? custom.value : ''
})
const valid = computed(() => {
  const pattern = /^20\d\d-\d\d-\d\d$/
  return (
    pattern.test(from.value) &&
    pattern.test(through.value) &&
    from.value >= '2010-01-01' &&
    through.value <= props.data.today &&
    rangeDays.value >= 1 &&
    rangeDays.value <= 731 &&
    (compare.value === 'none' ||
      (pattern.test(refFrom.value) &&
        refFrom.value >= '2010-01-01' &&
        Number.isFinite(Date.parse(refFrom.value)) &&
        shift(refFrom.value, rangeDays.value - 1) <= props.data.today))
  )
})
const changed = computed(
  () =>
    from.value !== props.data.current.from ||
    through.value !== props.data.current.through ||
    refFrom.value !== (props.data.comparison?.from ?? ''),
)
const ticks = [0, 1, 2, 3, 4]
const delta = (n: number | null) => (n == null ? '—' : (n > 0 ? '+' : '') + label(n))
function apply() {
  if (!valid.value || props.disabled) return
  emit('change', {
    from: from.value,
    through: through.value,
    compare: compare.value === 'custom' ? custom.value : compare.value,
  })
}
function shortcut(days: number) {
  through.value = props.data.today
  from.value = shift(through.value, 1 - days)
  if (compare.value === 'custom') compare.value = 'previous'
  apply()
}
function inspect(event: PointerEvent) {
  if (!plot.value) return
  const r = plot.value.getBoundingClientRect()
  if (!r.width) return
  cursor.value = Math.max(
    0,
    Math.min(count.value - 1, Math.round(((event.clientX - r.left) / r.width) * (count.value - 1))),
  )
}
function choosePeak() {
  const peak = summary.value.peak
  cursor.value = peak ? current.value.indexOf(peak) : count.value - 1
}
watch(() => [props.data, props.metric], choosePeak, { immediate: true })
let observer: ResizeObserver | undefined
onMounted(() => {
  if (!plot.value || typeof ResizeObserver === 'undefined') return
  observer = new ResizeObserver(([entry]) => {
    if (entry?.contentRect.width) width.value = entry.contentRect.width
  })
  observer.observe(plot.value)
})
onBeforeUnmount(() => observer?.disconnect())
</script>

<template>
  <div class="trends">
    <div class="tools presets">
      <button
        v-for="n in [7, 30, 90, 365]"
        :key="n"
        :disabled="disabled"
        :aria-pressed="count === n && data.current.through === data.today"
        @click="shortcut(n)"
      >
        近 {{ n }} 天
      </button>
    </div>
    <form @submit.prevent="apply" class="tools period">
      <label
        >从
        <input
          v-model="from"
          type="date"
          min="2010-01-01"
          :max="data.today"
          aria-label="开始日期"
          required
      /></label>
      <label
        >至
        <input
          v-model="through"
          type="date"
          :min="from || '2010-01-01'"
          :max="data.today"
          aria-label="结束日期"
          required
      /></label>
      <select v-model="compare" aria-label="对照时段">
        <option value="previous">前一等长时段</option>
        <option value="custom">自选对照起点</option>
        <option value="none">不对比</option>
      </select>
      <input
        v-if="compare === 'custom'"
        v-model="custom"
        type="date"
        min="2010-01-01"
        :max="data.today"
        aria-label="对照开始日期"
        required
      />
      <button :disabled="disabled || !valid || !changed" type="submit">应用范围</button>
    </form>
    <p v-if="!valid" role="alert">
      请选择 2010 年至今天的连续 1 至 731 天，对照时段也需在此范围内。
    </p>
    <p v-else-if="changed" class="pending">
      点击「应用范围」更新图表。{{
        refFrom ? '对照期 ' + refFrom + ' 至 ' + shift(refFrom, rangeDays - 1) : ''
      }}
    </p>
    <div class="numbers">
      <div>
        当前可用日期<b>{{ summary.known }} / {{ count }} 天</b>
      </div>
      <div>
        可用日均值<b>{{ label(summary.mean) }}</b>
      </div>
      <div>
        单日最高<b
          >{{ label(summary.peak?.value) }}
          <small v-if="summary.peak">{{ shortDate(summary.peak.day.date) }}</small></b
        >
      </div>
      <div v-if="data.comparison">
        {{ change.n && change.percent == null ? '配对日均差值' : '配对日均变化' }}
        <b>{{ change.percent != null ? delta(change.percent) + '%' : delta(change.difference) }}</b>
        <small v-if="change.n < count" class="coverage"
          >可比 {{ change.n }} / {{ count }} 对日期</small
        >
      </div>
      <div v-else>
        数值大于零<b>{{ summary.known ? summary.positive : '—' }} 天</b>
      </div>
    </div>
    <div class="ranges">
      <div>
        <i></i><strong>{{ data.current.from }} 至 {{ data.current.through }}</strong>
        <span
          >缺失 {{ summary.missing }} 天<span v-if="summary.limited">
            · 受限 {{ summary.limited }} 天</span
          ><span v-if="summary.provisional"> · 待结算 {{ summary.provisional }} 天</span></span
        >
      </div>
      <div v-if="data.comparison">
        <i class="previous"></i
        ><strong>{{ data.comparison.from }} 至 {{ data.comparison.through }}</strong>
        <span
          >缺失 {{ prior.missing }} 天<span v-if="prior.limited">
            · 受限 {{ prior.limited }} 天</span
          ><span v-if="prior.provisional"> · 待结算 {{ prior.provisional }} 天</span></span
        >
      </div>
    </div>
    <div class="graph">
      <div class="axis" aria-hidden="true">
        <span v-for="n in ticks" :key="n">{{ label(((4 - n) * ceiling) / 4) }}</span>
      </div>
      <div ref="plot" class="plot" @pointermove="inspect" @pointerdown="inspect">
        <svg
          :viewBox="'0 0 ' + width + ' ' + height"
          width="100%"
          :height="height"
          preserveAspectRatio="none"
          role="img"
          :aria-label="metrics[metric] + '逐日变化，缺失日期留空'"
        >
          <line
            v-for="n in ticks"
            :key="n"
            x1="0"
            :x2="width"
            :y1="(n * height) / 4"
            :y2="(n * height) / 4"
            stroke="#e2e8f0"
          />
          <g
            v-for="(s, index) in series"
            :key="index"
            :class="index ? 'primary-line' : 'comparison-line'"
          >
            <polyline
              v-for="(path, j) in s.paths"
              :key="'p' + j"
              :points="path"
              :stroke-dasharray="index ? undefined : '5 4'"
              stroke="currentColor"
              stroke-width="2"
              fill="none"
              stroke-linejoin="round"
            />
            <circle
              v-for="pt in s.dots"
              :key="pt.i"
              :cx="pt.x"
              :cy="pt.y"
              :r="pt.i === cursor ? 5 : count > 120 ? 1.65 : 3"
              fill="currentColor"
              :stroke="pt.i === cursor ? 'white' : 'none'"
              stroke-width="1.5"
            />
          </g>
          <line
            :x1="x(cursor)"
            :x2="x(cursor)"
            y1="0"
            :y2="height"
            stroke="#475569"
            stroke-dasharray="3 4"
          />
        </svg>
        <div v-if="!summary.known && !prior.known" class="empty">所选时段暂无可用数据</div>
        <div class="dates" :class="{ single: count === 1 }">
          <span v-for="tick in dates" :key="tick.x" :style="{ left: tick.x + 'px' }">{{
            tick.date
          }}</span>
        </div>
      </div>
    </div>
    <div class="inspector">
      <div class="readings" aria-live="polite">
        <strong>{{ metrics[metric] }}</strong>
        <span v-if="current[cursor]" class="primary-line">{{ describe(current[cursor]!) }}</span>
        <span v-if="reference[cursor]" class="comparison-line">{{
          describe(reference[cursor]!)
        }}</span>
      </div>
      <div v-if="count > 1" class="scrub">
        <button aria-label="前一天" :disabled="cursor === 0" @click="cursor--">‹</button>
        <input
          v-model.number="cursor"
          type="range"
          aria-label="逐日查看"
          min="0"
          :max="count - 1"
          :aria-valuetext="current[cursor]?.day.date"
        />
        <button aria-label="后一天" :disabled="cursor === count - 1" @click="cursor++">›</button>
      </div>
    </div>
    <p v-if="data.comparison" class="note">
      <template v-if="change.n"
        >按时段起点对齐，共 {{ change.n }} 对日期可比。配对日均 {{ label(change.mean) }}，对照日均
        {{ label(change.previous) }}，差值 {{ delta(change.difference) }}。<span
          v-if="change.percent == null"
          >对照均值为零，不计算百分比。</span
        ></template
      >
      <template v-else>没有两边都有值的对应日期，无法计算变化。</template>
    </p>
    <p class="note">
      缺失和受限日期留空，不计入均值。{{
        summary.provisional || prior.provisional ? '待结算值可能变化。' : ''
      }}
    </p>
  </div>
</template>

<style scoped>
.period {
  margin-top: 0.7rem;
}
.period label {
  display: flex;
  align-items: center;
  gap: 0.4rem;
  min-width: 0;
}
.pending,
.note {
  margin-top: 0.5rem;
}
.numbers small {
  font-size: 0.76rem;
  font-weight: 400;
  color: #64748b;
}
.ranges > div,
.scrub,
.readings {
  display: flex;
  align-items: center;
  gap: 0.6rem;
}
.ranges > div,
.readings {
  flex-wrap: wrap;
  row-gap: 0.15rem;
}
.ranges > div + div {
  margin-top: 0.35rem;
}
.ranges i {
  width: 1.45rem;
  border-top: 3px solid var(--accent);
}
.ranges i.previous {
  border-top: 2px dashed #187980;
}
.primary-line {
  color: var(--accent);
}
.comparison-line {
  color: #167078;
}
.graph {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 0.85rem;
  margin: 1.4rem 0.5rem 2.35rem 0;
}
.axis,
.dates {
  font-size: 0.71rem;
  color: #64748b;
  display: flex;
  justify-content: space-between;
}
.axis {
  flex-direction: column;
  align-items: flex-end;
  line-height: 1;
  height: 212px;
  margin: -6px 0;
}
.plot {
  position: relative;
  height: 200px;
  touch-action: pan-y;
  cursor: crosshair;
}
.plot svg {
  display: block;
  overflow: visible;
}
.dates {
  position: absolute;
  inset: auto 0 -1.65rem;
}
.dates span {
  position: absolute;
  bottom: 0;
  transform: translateX(-50%);
  white-space: nowrap;
}
.dates:not(.single) span:first-child {
  transform: none;
}
.dates:not(.single) span:last-child {
  transform: translateX(-100%);
}
.numbers .coverage {
  color: #854006;
}
.empty {
  position: absolute;
  top: 42%;
  left: 50%;
  transform: translateX(-50%);
  padding: 0.5rem;
  background: #fff;
  white-space: nowrap;
}
.inspector {
  background: #f6f8fb;
  border: 1px solid var(--line);
  border-radius: 0.55rem;
  padding: 0.75rem 0.9rem;
}
.readings {
  column-gap: 1.2rem;
}
.scrub {
  margin-top: 0.5rem;
}
.scrub input {
  flex: 1;
  min-width: 0;
  accent-color: var(--accent);
  cursor: pointer;
}
.scrub button {
  font-size: 1rem;
}
@media (max-width: 600px) {
  .trends .tools.presets {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 4px;
  }
  .trends .tools.presets button {
    padding: 0.3rem 0;
    font-size: clamp(0.67rem, 3.1vw, 0.78rem);
    white-space: nowrap;
  }
  .period label {
    width: 100%;
  }
  .period input {
    flex: 1;
  }
  .ranges > div > span {
    flex-basis: 100%;
    padding-left: 2rem;
  }
  .readings {
    display: grid;
    gap: 0.2rem;
  }
}
</style>
