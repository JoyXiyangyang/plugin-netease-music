<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  describe,
  firstWeekday,
  label,
  level,
  metrics,
  point,
  shift,
  streak,
  summarize,
  type Day,
  type Metric,
  type Series,
} from '../insights'
import CalendarDay from './CalendarDay.vue'

const props = defineProps<{ data: Series; metric: Metric; revision: string; disabled: boolean }>()
const emit = defineEmits<{ change: [Record<string, string>]; refresh: [] }>()
const selected = ref<Day>()
const hovered = ref('')
const mode = ref<'month' | 'year'>('month')
const anchor = computed(() => props.data.current.from.slice(0, 7))
const year = computed(() => anchor.value.slice(0, 4))
const annual = computed(() => mode.value === 'year')
const period = computed(() => (annual.value ? year.value : anchor.value))
const current = computed(() => props.data.today.slice(0, annual.value ? 4 : 7))
const weeks = ['一', '二', '三', '四', '五', '六', '日']
const points = computed(() => props.data.current.days.map((d) => point(d, props.metric)))
const counts = computed(() => summarize(points.value))
const max = computed(() => counts.value.peak?.value ?? 0)
const preview = computed(() => points.value.find((p) => p.day.date === hovered.value))
const months = computed(() => {
  const map = new Map<string, typeof points.value>()
  for (const p of points.value) {
    const id = p.day.date.slice(0, 7)
    if (!map.has(id)) map.set(id, [])
    map.get(id)!.push(p)
  }
  return [...map].map(([key, days]) => ({ key, days, offset: firstWeekday(key + '-01') }))
})
const years = computed(() =>
  Array.from(
    { length: Number(props.data.today.slice(0, 4)) - 2009 },
    (_, i) => Number(props.data.today.slice(0, 4)) - i,
  ),
)

function refresh() {
  selected.value = undefined
  emit('refresh')
}
function open(value: string) {
  if (props.disabled) return
  if (value.length === 4) {
    if (!years.value.includes(Number(value))) return
  } else if (
    !/^20\d\d-(0[1-9]|1[0-2])$/.test(value) ||
    value < '2010-01' ||
    value > props.data.today.slice(0, 7)
  )
    return
  emit('change', { period: value })
}
function switchMode(asYear: boolean) {
  if (asYear === annual.value) return
  if (asYear) open(year.value)
  else
    open(
      year.value === props.data.today.slice(0, 4)
        ? props.data.today.slice(0, 7)
        : year.value + '-01',
    )
}
function input(e: Event) {
  const control = e.target as HTMLInputElement
  open(control.value)
  control.value = period.value
}
function move(delta: number) {
  if (annual.value) open(String(Number(year.value) + delta))
  else open(shift(anchor.value + '-01', delta > 0 ? 31 : -1).slice(0, 7))
}
function navigate(e: KeyboardEvent, date: string) {
  const delta: Record<string, number> = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 }
  const n = delta[e.key]
  if (n == null) return
  e.preventDefault()
  const target = (e.currentTarget as HTMLElement)
    .closest('.calendar')
    ?.querySelector<HTMLButtonElement>('[data-date="' + shift(date, n) + '"]')
  target?.focus()
}
watch(
  () => props.data,
  () => {
    selected.value = undefined
    hovered.value = ''
    // Annual and January-to-date windows can have the same endpoints.
    mode.value = props.data.granularity === 'year' ? 'year' : 'month'
  },
  { immediate: true },
)
</script>

<template>
  <div class="calendar">
    <div class="toolbar">
      <div class="tools">
        <button :aria-pressed="!annual" :disabled="disabled" @click="switchMode(false)">
          月历
        </button>
        <button :aria-pressed="annual" :disabled="disabled" @click="switchMode(true)">
          全年热力图
        </button>
      </div>
      <div class="tools">
        <button :disabled="disabled || period <= (annual ? '2010' : '2010-01')" @click="move(-1)">
          {{ annual ? '上年' : '上月' }}
        </button>
        <select
          v-if="annual"
          aria-label="日历年份"
          :value="period"
          :disabled="disabled"
          @change="input"
        >
          <option v-for="y in years" :key="y" :value="String(y)">{{ y }} 年</option>
        </select>
        <input
          v-else
          type="month"
          aria-label="日历月份"
          :value="period"
          min="2010-01"
          :max="current"
          :disabled="disabled"
          @change="input"
        />
        <button :disabled="disabled || period >= current" @click="move(1)">
          {{ annual ? '下年' : '下月' }}
        </button>
        <button v-if="period !== current" :disabled="disabled" @click="open(current)">
          {{ annual ? '今年' : '本月' }}
        </button>
      </div>
    </div>
    <div class="numbers">
      <div>
        可用日期<b>{{ counts.known }} / {{ points.length }} 天</b>
      </div>
      <div>
        数值大于零<b>{{ counts.known ? counts.positive : '—' }} 天</b>
      </div>
      <div>
        最长连续正值<b>{{ counts.known ? streak(points) : '—' }} 天</b>
      </div>
      <div>
        单日最高<b
          >{{ label(counts.peak?.value) }}
          <small v-if="counts.peak">{{ counts.peak.day.date.slice(5) }}</small></b
        >
      </div>
    </div>
    <div class="legend">
      <span>低</span>
      <i v-for="i in 4" :key="i" :class="'heat' + i"></i>
      <span>高</span>
      <i class="zero"></i>0 <i class="gap"></i>缺失 {{ counts.missing }} 天
      <span v-if="counts.provisional">◦ 待结算 {{ counts.provisional }} 天</span>
      <span v-if="counts.limited">! 受限 {{ counts.limited }} 天</span>
    </div>
    <p class="preview" aria-live="polite">
      {{
        preview
          ? metrics[metric] + ' · ' + describe(preview)
          : '颜色按所选时段内的相对数值显示。点击日期查看当天统计与曲目。'
      }}
    </p>
    <div class="months" :class="{ annual }">
      <section v-for="m in months" :key="m.key" class="month">
        <button v-if="annual" class="jump" :disabled="disabled" @click="open(m.key)">
          {{ Number(m.key.slice(5)) }} 月 ↗
        </button>
        <div class="grid">
          <span v-for="w in weeks" :key="w" aria-hidden="true">{{ w }}</span>
          <span v-for="n in m.offset" :key="'spacer' + n"></span>
          <button
            v-for="p in m.days"
            :key="p.day.date"
            :data-date="p.day.date"
            type="button"
            class="tile"
            :class="[level(p, max), { today: p.day.date === data.today }]"
            :disabled="disabled"
            :title="describe(p)"
            :aria-label="metrics[metric] + ' ' + describe(p)"
            @mouseenter="hovered = p.day.date"
            @mouseleave="hovered = ''"
            @focus="hovered = p.day.date"
            @blur="hovered = ''"
            @keydown="navigate($event, p.day.date)"
            @click="selected = p.day"
          >
            <span>{{ Number(p.day.date.slice(8)) }}</span>
            <strong v-if="!annual">{{ label(p.value) }}</strong>
            <em v-if="p.limited || p.provisional">{{ p.limited ? '!' : '◦' }}</em>
          </button>
        </div>
      </section>
    </div>
    <CalendarDay
      v-if="selected"
      :key="selected.date"
      :day="selected"
      :version="data.version"
      :revision="revision"
      @close="selected = undefined"
      @refresh="refresh"
    />
  </div>
</template>
<style scoped>
.toolbar,
.legend {
  display: flex;
  gap: 0.6rem;
  align-items: center;
  flex-wrap: wrap;
}
.toolbar {
  justify-content: space-between;
}
.numbers small {
  font-size: 0.76rem;
  font-weight: 400;
  color: #64748b;
}
.legend {
  gap: 0.35rem;
}
.legend i {
  width: 0.92rem;
  height: 0.92rem;
  border-radius: 0.19rem;
}
.legend i.zero,
.legend i.gap,
.legend span:nth-of-type(n + 3) {
  margin-left: 0.55rem;
}
.preview {
  margin: 0.65rem 0;
  color: #536276;
  min-height: 1.5em;
}
.grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 0.38rem;
}
.grid > span {
  text-align: center;
  color: #64748b;
}
.tile {
  min-width: 0;
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: space-between;
  gap: 0.2rem;
  min-height: 4.5rem;
  padding: 0.4rem 0.62rem;
  border-radius: 0.5rem;
  border: 1px solid transparent;
  line-height: 1.45;
  color: #4a2430;
  font-size: 0.85rem;
}
.grid .tile strong {
  color: inherit;
  align-self: flex-end;
  font-size: 1rem;
}
.tile em {
  position: absolute;
  right: 6px;
  top: 1px;
  line-height: 1;
  font-size: 1.05rem;
  font-style: normal;
}
.tile.today {
  border-color: #303949;
}
.tile:hover:enabled {
  box-shadow: 0 0 0 2px #41526a;
}
.heat1 {
  background: #fde5dc;
}
.heat2 {
  background: #f7ae9b;
}
.heat3 {
  background: #c63f55;
  color: white;
}
.heat4 {
  background: #801d45;
  color: white;
}
.zero {
  background: #eef1f6;
  color: #475569;
}
.gap {
  background: repeating-linear-gradient(-45deg, #f8fafc 0 4px, #e9edf3 4px 6px);
  color: #59687c;
  border-color: #e3e8ef;
}
.limited {
  background: #fff1cf;
  color: #854006;
}
.annual {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 205px), 1fr));
  gap: 1.15rem 1rem;
}
.annual .grid {
  gap: 3px;
  font-size: 0.7rem;
}
.annual .month .jump {
  margin-bottom: 0.5rem;
  border: none;
  padding: 0 0.15rem;
  color: var(--ink);
  font-weight: 600;
}
.annual .tile {
  align-items: center;
  justify-content: center;
  font-size: 0.68rem;
  min-height: 0;
  aspect-ratio: 1;
  padding: 0;
  border-radius: 0.27rem;
}
.annual .tile em {
  right: 0;
  top: -2px;
  font-size: 0.7rem;
}
@media (max-width: 600px) {
  .preview {
    min-height: 3em;
  }
  .grid {
    gap: 3px;
  }
  .tile {
    padding: 0.26rem 0.18rem;
    min-height: 3.45rem;
    font-size: 0.72rem;
    border-radius: 0.35rem;
  }
  .grid .tile strong {
    font-size: 0.73rem;
    align-self: center;
  }
  .tile em {
    right: 2px;
    top: 1px;
    font-size: 0.8rem;
  }
  .annual .tile {
    font-size: 0.8rem;
    aspect-ratio: 1.4;
  }
  .toolbar input {
    width: 8rem;
  }
}
</style>
