<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import RefreshIcon from '~icons/ri/refresh-line'
import HeartIcon from '~icons/ri/heart-fill'
import { AccountError, request, type Account, type Visibility } from '../account'
import AnnualPanel from './AnnualPanel.vue'
import InsightsPanel from './InsightsPanel.vue'
import StatisticsPanel from './StatisticsPanel.vue'
import HistoryPanel from './HistoryPanel.vue'
import VisibilityPanel from './VisibilityPanel.vue'

type Section<T> = { data?: T | null; updatedAt: number; error?: string | null }
type Profile = { nickname: string; level?: number; listenSongs?: number }
type Track = { rank: number; id: string; title: string; artists: string; playCount?: number }
type Playlist = { id: string; title: string; owned: boolean; trackCount?: number }
type Archive = {
  minutes: number
  visibility: Visibility
  lastAttempt: number
  source: 'auto' | 'manual'
  profile: Section<Profile>
  week: Section<Track[]>
  all: Section<Track[]>
  playlists: Section<Playlist[]>
  likes: Section<string[]>
}
type State = { account: Account; archive?: Archive; nextRun: number; syncing: boolean }

const props = defineProps<{ revision: string; disabled: boolean }>()
const emit = defineEmits<{ update: [Account]; working: [boolean] }>()
const state = ref<State>()
const data = computed(() => state.value?.archive)
const running = ref(false)
const historyBusy = ref(false)
const extra = ref<'recent' | 'artists' | 'daily' | 'calendar' | 'trends' | 'annual'>()
const extraTabs = {
  recent: '最近播放',
  artists: '常听歌手',
  daily: '每日听歌统计',
  calendar: '听歌日历',
  trends: '历史趋势',
  annual: '年度听歌报告',
} as const
function historyWorking(value: boolean) {
  historyBusy.value = value
  emit('working', value)
}
const busy = computed(
  () => props.disabled || historyBusy.value || running.value || state.value?.syncing === true,
)
const message = ref('')
const error = ref('')
const minutes = ref(60)
const options = [
  [0, '仅手动'],
  [1, '每分钟（测试）'],
  [15, '每 15 分钟'],
  [30, '每 30 分钟'],
  [60, '每小时'],
  [360, '每 6 小时'],
  [1440, '每天'],
] as const
const labels = {
  profile: '个人资料',
  week: '一周排行',
  all: '历史排行',
  playlists: '公开歌单',
  likes: '喜欢的音乐',
}
const tabs = ['week', 'all', 'playlists'] as const
const active = ref<(typeof tabs)[number]>('week')
const page = ref(1)
const size = 10
const section = computed(() => data.value?.[active.value])
const rows = computed(() => section.value?.data ?? [])
const pages = computed(() => Math.max(1, Math.ceil(rows.value.length / size)))
const visible = computed(() => rows.value.slice((page.value - 1) * size, page.value * size))
const likes = computed(() => new Set(data.value?.likes.data || []))
const created = computed(() => data.value?.playlists.data?.filter((p) => p.owned).length ?? 0)
const editing = ref(false)
const visibilityLabel = computed(() => {
  const value = data.value?.visibility
  if (!value) return ''
  const keys = active.value === 'playlists' ? ['created', 'collected'] : [active.value]
  const outputs = []
  if (keys.some((key) => value.page.includes(key))) outputs.push('档案页')
  if (keys.some((key) => value.api.includes(key))) outputs.push('REST API')
  if (keys.some((key) => value.finder.includes(key))) outputs.push('主题')
  return outputs.length ? '公开至 ' + outputs.join(' / ') : '仅管理后台可见'
})
const errors: Record<string, string> = {
  denied: '访问权限已撤回，数据已清除',
  unavailable: '暂时无法连接服务',
  configuration: '请检查服务证书和令牌',
  malformed: '数据格式异常',
  limited: '请求过于频繁',
  timeout: '请求超时',
  limit: '数据超过存储限制',
  different: '账号不匹配，已暂停同步，请重新授权',
  storage: '本地快照读写失败',
  changed: '账号或快照已更新，请刷新后重试',
  busy: '其他操作正在进行，请稍后重试',
  forbidden: '需要音乐账号管理权限',
  settings: '设置无效，请刷新后重试',
}

const problems = computed(() => {
  const archive = data.value
  if (!archive) return []
  return (Object.keys(labels) as (keyof typeof labels)[]).flatMap((key) => {
    const item = archive[key]
    if (!item.error) return []
    return [
      labels[key] +
        ' · ' +
        (errors[item.error] ?? '同步失败') +
        (item.updatedAt ? '，保留 ' + date(item.updatedAt) + ' 的数据' : ''),
    ]
  })
})

function date(value: number) {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '尚未更新'
}

let timer: ReturnType<typeof setTimeout>
let disposed = false
let loading = false
async function load(
  action: 'snapshot' | 'sync' | 'schedule' | 'visibility' = 'snapshot',
  visibility?: Visibility,
) {
  if (loading || disposed) return
  if (historyBusy.value) {
    clearTimeout(timer)
    timer = setTimeout(() => load(), 3000)
    return
  }
  clearTimeout(timer)
  loading = true
  const write = action !== 'snapshot'
  const previousRevision = props.revision
  if (write) {
    message.value = ''
    running.value = true
    emit('working', true)
  }
  try {
    const next = await request<State>(
      action,
      write ? 'POST' : 'GET',
      props.revision,
      undefined,
      action === 'schedule' ? { minutes: minutes.value } : visibility,
    )
    if (disposed || (props.revision !== previousRevision && !write)) return
    if (!state.value || action === 'schedule' || next.archive?.minutes !== data.value?.minutes) {
      minutes.value = next.archive?.minutes ?? 0
    }
    error.value = ''
    if (next.archive?.lastAttempt !== data.value?.lastAttempt) {
      page.value = 1
      message.value = ''
    }
    state.value = next
    emit('update', next.account)
    if (action === 'sync' && !problems.value.length) message.value = '快照已更新'
    if (action === 'schedule') message.value = '设置已保存'
    if (action === 'visibility') {
      editing.value = false
      message.value = '公开范围已保存'
    }
  } catch (e) {
    error.value = (e instanceof AccountError && errors[e.message]) || '请求未完成，请刷新快照后重试'
  } finally {
    loading = false
    if (!disposed) {
      running.value = false
      if (!historyBusy.value) emit('working', false)
      timer = setTimeout(() => load(), state.value?.syncing ? 3000 : 15000)
    }
  }
}

function selectTab(tab: (typeof tabs)[number]) {
  extra.value = undefined
  active.value = tab
  page.value = 1
}

watch(
  () => props.revision,
  (revision) => {
    if (state.value?.account.revision !== revision) void load()
  },
)
onMounted(() => load())
onBeforeUnmount(() => {
  disposed = true
  clearTimeout(timer)
})
</script>

<template>
  <section class="snapshot" aria-labelledby="snap-title">
    <div class="toolbar">
      <div>
        <h2 id="snap-title">本地快照</h2>
        <p v-if="data?.lastAttempt">
          {{ data.source === 'auto' ? '自动同步' : '手动同步' }} · {{ date(data.lastAttempt) }}
        </p>
        <p v-else>首次同步后可在此查看数据</p>
      </div>
      <div class="controls">
        <button :disabled="busy" @click="load()">刷新快照</button>
        <button class="primary" :disabled="busy || !data" @click="load('sync')">
          <RefreshIcon aria-hidden="true" />{{ running || state?.syncing ? '处理中…' : '立即同步' }}
        </button>
      </div>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="data">
      <div class="settings">
        <div class="controls">
          <label for="interval">同步周期</label>
          <select id="interval" v-model.number="minutes" :disabled="busy">
            <option v-for="[value, name] in options" :key="value" :value="value">{{ name }}</option>
          </select>
          <button v-if="minutes !== data.minutes" :disabled="busy" @click="load('schedule')">
            保存周期
          </button>
          <span v-else-if="data.minutes">{{
            state?.nextRun ? '下次约 ' + date(state.nextRun) : '等待首次自动同步'
          }}</span>
        </div>
        <div class="controls">
          <a v-if="data.visibility?.page.length" href="/music" target="_blank" rel="noopener"
            >查看档案页 ↗</a
          >
          <button :disabled="busy" @click="editing = !editing">设置公开范围</button>
        </div>
      </div>
      <VisibilityPanel
        v-if="editing"
        :value="data.visibility"
        :disabled="busy"
        @cancel="editing = false"
        @save="load('visibility', $event)"
      />
      <p v-if="message" role="status">{{ message }}</p>
      <ul v-if="problems.length" role="alert">
        <li v-for="item in problems" :key="item">{{ item }}</li>
      </ul>
      <div class="stats">
        <div>
          <span>网易云等级</span
          ><strong>{{
            data.profile.data?.level != null ? 'Lv.' + data.profile.data.level : '—'
          }}</strong>
        </div>
        <div>
          <span>累计听歌</span><strong>{{ data.profile.data?.listenSongs ?? '—' }}</strong>
        </div>
        <div>
          <span>喜欢的音乐</span><strong>{{ data.likes.data?.length ?? '—' }}</strong>
        </div>
        <div>
          <span>自建 / 收藏歌单</span
          ><strong>{{
            data.playlists.data ? created + ' / ' + (data.playlists.data.length - created) : '—'
          }}</strong>
        </div>
      </div>
      <div class="tabs">
        <button
          v-for="tab in tabs"
          :key="tab"
          :disabled="historyBusy"
          :aria-pressed="!extra && active === tab"
          @click="selectTab(tab)"
        >
          {{ labels[tab] }} <span>{{ data[tab].data?.length ?? '—' }}</span>
        </button>
        <button
          v-for="(label, key) in extraTabs"
          :key="key"
          :disabled="historyBusy"
          :aria-pressed="extra === key"
          @click="extra = key"
        >
          {{ label }}
        </button>
      </div>
      <HistoryPanel
        v-if="extra === 'recent'"
        :revision="revision"
        :disabled="busy"
        @working="historyWorking"
        @refresh="load()"
      />
      <AnnualPanel
        v-else-if="extra === 'annual'"
        :key="revision"
        :revision="revision"
        :disabled="busy"
        @working="historyWorking"
        @refresh="load()"
      />
      <InsightsPanel
        v-else-if="extra === 'calendar' || extra === 'trends'"
        :key="extra + revision"
        :mode="extra"
        :revision="revision"
        :disabled="busy"
        @refresh="load()"
      />
      <StatisticsPanel
        v-else-if="extra"
        :mode="extra"
        :revision="revision"
        :disabled="busy"
        @refresh="load()"
      />
      <template v-else>
        <div class="stamp">
          <span>{{ section?.updatedAt ? '更新于 ' + date(section.updatedAt) : '暂无快照' }}</span>
          <span>{{ visibilityLabel }}</span>
        </div>
        <ol v-if="visible.length" class="rows">
          <li v-for="row in visible" :key="row.id">
            <template v-if="'rank' in row">
              <span class="rank">{{ row.rank }}</span>
              <div class="title">
                <strong>{{ row.title }}</strong>
                <HeartIcon v-if="likes.has(row.id)" class="heart" aria-label="喜欢的音乐" />
                <p>{{ row.artists }}</p>
              </div>
              <span>{{ row.playCount != null ? row.playCount + ' 次' : '—' }}</span>
            </template>
            <template v-else>
              <span>{{ row.owned ? '自建' : '收藏' }}</span>
              <strong class="title">{{ row.title }}</strong>
              <span>{{ row.trackCount != null ? row.trackCount + ' 首' : '—' }}</span>
            </template>
          </li>
        </ol>
        <p v-else class="empty">{{ section?.updatedAt ? '当前列表为空' : '尚无可显示的数据' }}</p>
        <div v-if="pages > 1" class="pagination">
          <button :disabled="page <= 1" @click="page--">上一页</button>
          {{ page }} / {{ pages }}
          <button :disabled="page >= pages" @click="page++">下一页</button>
        </div>
      </template>
    </template>
  </section>
</template>

<style scoped>
.snapshot {
  border-top: 1px solid #edf0f3;
  padding: 1.25rem;
}
h2,
strong {
  font-weight: 600;
  color: #1e293b;
}
h2 {
  font-size: 1rem;
}
p,
.settings,
.stamp,
.stats span,
.rows li > span {
  color: #64748b;
  font-size: 0.8125rem;
}
.toolbar,
.controls,
.settings,
.tabs,
.rows li,
.pagination,
.stamp,
button {
  display: flex;
  align-items: center;
  gap: 0.6rem;
}
.settings,
.toolbar,
.stamp {
  justify-content: space-between;
  flex-wrap: wrap;
}
.settings,
.controls {
  flex-wrap: wrap;
}
button,
select {
  border: 1px solid #d7dce3;
  padding: 0.375rem 0.7rem;
  border-radius: 0.4rem;
  color: #334155;
  background: white;
  cursor: pointer;
  font-weight: 500;
  font-size: 0.8125rem;
}
button:disabled {
  opacity: 0.5;
  cursor: default;
}
button:hover:enabled {
  filter: brightness(0.95);
}
.primary {
  color: white;
  border-color: #bd3341;
  background: #bd3341;
}
.settings {
  margin: 1rem 0;
}
select {
  padding-right: 1.6rem;
}
[role='alert'],
.warning {
  padding: 0.75rem;
  color: #994110;
  background: #fff7ed;
  border-radius: 0.5rem;
  margin: 1rem 0;
}
[role='status'] {
  color: #116246;
}
.stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  border-radius: 0.6rem;
  background: #f6f8fb;
  margin: 1rem 0;
}
.stats div {
  padding: 1rem;
}
.stats strong {
  display: block;
  font-size: 1.35rem;
  font-variant-numeric: tabular-nums;
}
.tabs {
  flex-wrap: wrap;
  border-bottom: 1px solid #e5e7eb;
  gap: 0.25rem 1.25rem;
}
.tabs button {
  border: none;
  padding: 0.65rem 0;
  border-radius: 0;
  border-bottom: 2px solid transparent;
}
.tabs button[aria-pressed='true'] {
  color: #bd3341;
  border-color: currentColor;
  font-weight: 600;
}
.tabs span {
  font-size: 0.75rem;
}
.stamp {
  margin: 0.75rem 0;
}
.rows {
  list-style: none;
  padding: 0;
  margin: 0;
}
.rows li {
  padding: 0.65rem 0;
  border-bottom: 1px solid #f1f5f9;
  gap: 1rem;
}
.rank {
  min-width: 1.5rem;
  font-variant-numeric: tabular-nums;
  text-align: center;
}
.title {
  flex: 1;
  min-width: 0;
}
.heart {
  display: inline;
  color: #bd3341;
  font-size: 0.8rem;
}
.pagination {
  justify-content: center;
  margin-top: 1rem;
}
.empty {
  text-align: center;
  padding: 2rem;
}
@media (max-width: 600px) {
  .stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .tabs {
    gap: 0.85rem;
  }
  .tabs button {
    gap: 0.25rem;
    font-size: 0.75rem;
  }
  .snapshot {
    padding: 0.9rem;
  }
}
</style>
