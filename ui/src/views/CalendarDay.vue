<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import { type Day, label, metrics } from '../insights'
import { request, AccountError } from '../account'

type Details = {
  version: number
  date: string
  expired: boolean
  total: number
  page: number
  size: number
  rows: { time: number; title: string; artists: string[] }[]
}
const props = defineProps<{ day: Day; revision: string; version: number }>()
const emit = defineEmits<{ close: []; refresh: [] }>()
const modal = ref<HTMLDialogElement>()
const result = ref<Details>()
const loading = ref(false)
const error = ref('')
const stale = ref(false)
const pages = computed(() => (result.value ? Math.ceil(result.value.total / result.value.size) : 0))
const clock = (time: number) => new Date(time + 28800000).toISOString().slice(11, 19)
let disposed = false
async function load(page = 1) {
  if (loading.value || props.day.expired || !props.day.recordedPlays) return
  loading.value = true
  error.value = ''
  try {
    const data = await request<Details>('day-tracks', 'GET', props.revision, undefined, {
      query: { date: props.day.date, page: String(page), version: String(props.version) },
    })
    if (disposed) return
    if (data.version !== props.version || data.date !== props.day.date)
      throw new AccountError('changed')
    result.value = data
    modal.value?.querySelector('ol')?.scrollTo?.(0, 0)
  } catch (e) {
    result.value = undefined
    stale.value = e instanceof AccountError && ['changed', 'forbidden'].includes(e.message)
    error.value = stale.value ? '账号或历史数据已更新，请刷新日历。' : '读取当日曲目失败，请重试。'
  } finally {
    loading.value = false
  }
}
onMounted(() => {
  modal.value?.showModal()
  void load()
})
onBeforeUnmount(() => {
  disposed = true
  modal.value?.close()
})
</script>

<template>
  <dialog
    ref="modal"
    class="day-modal"
    aria-labelledby="day-heading"
    @cancel.prevent="emit('close')"
  >
    <header>
      <h4 id="day-heading">{{ day.date }} · 当日听歌</h4>
      <button aria-label="关闭当日详情" autofocus @click="emit('close')">关闭</button>
    </header>
    <dl>
      <div v-for="(title, key) in metrics" :key="key">
        <dt>{{ title }}</dt>
        <dd>{{ label(day[key]) }}</dd>
      </div>
    </dl>
    <p>
      {{
        day.reportSource
          ? day.provisional
            ? '网易云实时报表 · 待结算'
            : '网易云月报'
          : '当日缺少报表'
      }}{{ day.limited ? ' · 时长受限' : '' }} · 时长单位待确认
    </p>
    <p v-if="day.incompleteCredits">{{ day.incompleteCredits }} 条记录的歌手信息不全。</p>
    <p v-if="day.expired || result?.expired" class="empty">明细已过期，仍保留当日汇总。</p>
    <p v-else-if="!day.recordedPlays" class="empty">
      {{
        day.reportSource
          ? '仅有报表，无法从时长还原当日曲目。'
          : '当日数据缺失，无法确认是否有播放。'
      }}
    </p>
    <div v-else-if="error" role="alert">
      {{ error }}
      <button @click="stale ? emit('refresh') : load()">{{ stale ? '刷新日历' : '重试' }}</button>
    </div>
    <template v-else-if="result">
      <h5>当日曲目 · {{ result.total }} 条</h5>
      <p>北京时间 · 仅覆盖已获取的记录</p>
      <ol tabindex="0" aria-label="当日曲目">
        <li v-for="(row, n) in result.rows" :key="row.time + '-' + n">
          <time :datetime="new Date(row.time).toISOString()">{{ clock(row.time) }}</time>
          <div>
            <strong>{{ row.title }}</strong>
            <p>{{ row.artists.join(' / ') || '未知歌手' }}</p>
          </div>
        </li>
      </ol>
      <footer v-if="pages > 1">
        <button :disabled="loading || result.page === 1" @click="load(result.page - 1)">
          上一页
        </button>
        {{ result.page }} / {{ pages }}
        <button :disabled="loading || result.page === pages" @click="load(result.page + 1)">
          下一页
        </button>
      </footer>
    </template>
    <p v-else-if="loading" role="status" class="empty">正在读取当日曲目…</p>
  </dialog>
</template>

<style scoped>
.day-modal {
  position: fixed;
  inset: 0;
  margin: auto;
  width: min(33rem, calc(100vw - 2rem));
  max-height: 90dvh;
  overflow: auto;
  padding: 1.2rem;
  border: none;
  border-radius: 0.85rem;
  color: #526075;
  background: white;
  box-shadow: 0 16px 60px #16203330;
  font-size: 0.8125rem;
  overscroll-behavior: contain;
}
.day-modal::backdrop {
  background: #13203466;
}
header,
li,
footer {
  display: flex;
  align-items: center;
  gap: 1rem;
}
header {
  justify-content: space-between;
}
h4,
h5,
dd {
  color: #1e293b;
  font-weight: 600;
  font-size: 1rem;
}
h5 {
  margin-top: 1rem;
  font-size: 0.92rem;
}
dl {
  margin: 1rem 0 0.7rem;
  background: #f6f8fb;
  border-radius: 0.6rem;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: 0.85rem;
  gap: 0.6rem;
}
dd {
  margin: 0.2rem 0 0;
}
ol {
  list-style: none;
  max-height: 42dvh;
  overflow: auto;
  padding: 0;
  margin: 0.6rem 0 0;
  overscroll-behavior: contain;
}
li {
  border-top: 1px solid #edf0f3;
  padding: 0.55rem 0;
}
li > div {
  min-width: 0;
  overflow-wrap: anywhere;
}
time {
  color: #64748b;
}
footer {
  justify-content: center;
  padding-top: 0.6rem;
}
.empty {
  margin-top: 1.1rem;
  border-top: 1px solid #edf0f3;
  padding-top: 1rem;
}
@media (max-width: 500px) {
  dl {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
