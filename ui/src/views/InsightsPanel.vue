<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { request, AccountError } from '../account'
import { metrics, type Metric, type Series } from '../insights'
import HeatCalendar from './HeatCalendar.vue'
import TrendChart from './TrendChart.vue'

const props = defineProps<{ mode: 'calendar' | 'trends'; revision: string; disabled: boolean }>()
const emit = defineEmits<{ refresh: [] }>()
const metric = ref<Metric>('musicDurationRaw')
const dataset = shallowRef<Series>()
const error = ref('')
const loading = ref(false)
const locked = computed(() => props.disabled || loading.value)
const issues = computed(() =>
  [dataset.value?.current, dataset.value?.comparison].some(
    (p) => Object.keys(p?.reportIssues ?? {}).length,
  ),
)
let generation = 0
let last: Record<string, string> = {}
async function load(query = last) {
  const id = ++generation
  loading.value = true
  error.value = ''
  try {
    const next = await request<Series>(props.mode, 'GET', props.revision, undefined, { query })
    if (id !== generation) return
    last = query
    dataset.value = next
  } catch (e) {
    if (id !== generation) return
    const reason = e instanceof AccountError ? e.message : ''
    if (reason !== 'settings') dataset.value = undefined
    error.value =
      reason === 'settings'
        ? '请检查日期范围和对照时段。'
        : reason === 'changed'
          ? '账号或历史已更新，请刷新后重试。'
          : '暂时无法读取本地统计，请刷新后重试。'
    if (reason === 'changed' || reason === 'forbidden') emit('refresh')
  } finally {
    if (id === generation) loading.value = false
  }
}
onMounted(() => load())
onBeforeUnmount(() => generation++)
</script>

<template>
  <section
    class="insights"
    :aria-busy="loading"
    :aria-label="mode === 'calendar' ? '听歌日历与热力图' : '历史趋势分析'"
  >
    <div class="insight-head">
      <div>
        <h3>{{ mode === 'calendar' ? '听歌日历与热力图' : '历史趋势分析' }}</h3>
        <p>仅管理后台可见 · 北京时间</p>
      </div>
      <div class="tools">
        <select v-model="metric" aria-label="统计指标" :disabled="locked">
          <option v-for="(name, key) in metrics" :key="key" :value="key">{{ name }}</option>
        </select>
        <button :disabled="locked" @click="load()">{{ loading ? '读取中…' : '刷新统计' }}</button>
      </div>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="dataset">
      <p v-if="metric === 'musicDurationRaw' ? issues : dataset.recentIssue" class="notice">
        所选来源有同步异常，图表仅展示已保存的数据。可在「最近播放」核对缺口。
      </p>
      <HeatCalendar
        v-if="mode === 'calendar'"
        :data="dataset"
        :metric="metric"
        :disabled="locked"
        :revision="revision"
        @change="load($event)"
        @refresh="load()"
      />
      <TrendChart
        v-else
        :data="dataset"
        :metric="metric"
        :disabled="locked"
        @change="load($event)"
      />
      <p class="footnote" v-if="metric === 'musicDurationRaw'">
        网易云月报与当月实时报表 · 仅音乐时长，单位待确认。0
        表示原值为零，不能据此判断没有播放。受限值不参与比较。
      </p>
      <p class="footnote" v-else>
        仅覆盖已获取的播放记录，重复播放可能被合并。缺少记录的日期不填零。{{
          metric === 'knownArtists' ? '歌手按有效 ID 去重，缺少 ID 的歌手未计入。' : ''
        }}
      </p>
    </template>
  </section>
</template>

<style scoped>
.insights {
  padding: 1.1rem 0 0.25rem;
  font-size: 0.8125rem;
  color: #536276;
  font-variant-numeric: tabular-nums;
  --ink: #1e293b;
  --accent: #b52842;
  --line: #e2e8f0;
}
.insight-head,
.insights :deep(.tools) {
  display: flex;
  align-items: center;
  gap: 0.55rem;
  flex-wrap: wrap;
}
.insight-head {
  justify-content: space-between;
  margin-bottom: 1rem;
}
h3,
.insights :deep(strong) {
  color: var(--ink);
  font-weight: 600;
}
h3 {
  font-size: 1rem;
}
.insights :deep(button:not(.tile)),
.insights :deep(select),
.insights :deep(input:not([type='range'])) {
  min-width: 0;
  max-width: 100%;
  background: white;
  color: #334155;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
  font: inherit;
  line-height: 1.6;
  padding: 0.34rem 0.65rem;
}
.insights :deep(button),
.insights :deep(select) {
  cursor: pointer;
}
.insights :deep(button:disabled),
.insights :deep(select:disabled) {
  opacity: 0.47;
  cursor: default;
}
.insights :deep(button:not(.tile):hover:enabled),
.insights :deep(button:not(.tile)[aria-pressed='true']) {
  color: var(--accent);
  border-color: #e0a3ae;
  background: #fff5f6;
}
.insights :deep(:focus-visible) {
  outline: 2px solid #155e75;
  outline-offset: 2px;
}
.insights :deep(.numbers) {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1px;
  border-radius: 0.6rem;
  background: var(--line);
  border: 1px solid var(--line);
  overflow: hidden;
  margin: 1rem 0;
}
.insights :deep(.numbers > div) {
  background: #f8fafc;
  padding: 0.75rem 0.9rem;
}
.insights :deep(.numbers b) {
  display: block;
  color: var(--ink);
  font-size: 1.18rem;
  font-weight: 600;
  line-height: 1.55;
}
.insights :deep([role='alert']),
.notice {
  color: #974014;
  margin: 0.6rem 0;
}
.footnote {
  margin: 1rem 0 0;
  padding-top: 0.8rem;
  border-top: 1px solid var(--line);
  color: #64748b;
}
@media (max-width: 600px) {
  .insights :deep(.numbers) {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .insights :deep(.numbers > div) {
    padding: 0.55rem 0.7rem;
  }
  .insights :deep(.tools) {
    gap: 0.4rem;
  }
}
</style>
