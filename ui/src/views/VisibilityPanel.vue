<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Scope, Visibility } from '../account'

const props = defineProps<{ value: Visibility; disabled: boolean }>()
const emit = defineEmits<{ save: [Visibility]; cancel: [] }>()
const outputs = [
  { key: 'page', label: '档案页' },
  { key: 'api', label: 'REST API' },
  { key: 'finder', label: 'Finder' },
] as const
const fields = [
  ['nickname', '昵称'],
  ['avatar', '头像'],
  ['level', '网易云等级'],
  ['listenSongs', '累计听歌数'],
  ['week', '一周排行'],
  ['all', '历史排行'],
  ['playCounts', '排行播放次数'],
  ['created', '自建公开歌单'],
  ['collected', '收藏公开歌单'],
  ['likeCount', '喜欢的歌曲数'],
  ['likes', '喜欢的歌曲列表'],
  ['artwork', '歌曲与歌单封面'],
  ['recent', '最近播放'],
  ['playTime', '具体播放时间'],
  ['artists', '常听歌手排行'],
  ['daily', '每日听歌统计'],
  ['dayTracks', '每日曲目'],
  ['calendar', '听歌日历与热力图'],
  ['trends', '历史趋势图'],
  ['annual', '年度听歌报告'],
] as const
const details = [
  ['annualMonths', '每月收听与覆盖天数'],
  ['annualHours', '24 小时收听分布'],
  ['annualSongs', '年度歌曲与次数'],
  ['annualArtists', '年度歌手与次数'],
] as const
function copy(value: Visibility): Visibility {
  return { page: [...value.page], api: [...value.api], finder: [...value.finder] }
}
function signature(value: Visibility) {
  return outputs.map(({ key }) => [...value[key]].sort().join(',')).join('|')
}
const original = signature(props.value)
const draft = ref(copy(props.value))
const annualPage = computed(() => draft.value.page.includes('annual'))
watch(annualPage, (enabled) => {
  if (!enabled) {
    draft.value.page = draft.value.page.filter((key) => !details.some(([name]) => name === key))
  }
})
const confirm = ref(false)
const stale = computed(() => signature(props.value) !== original)
const changed = computed(() => original !== signature(draft.value))
const additions = computed(() =>
  outputs.flatMap(({ key, label }) => {
    const choices = key === 'page' ? [...fields, ...details] : fields
    const added = choices.filter(
      ([name]) => draft.value[key].includes(name) && !props.value[key].includes(name),
    )
    return added.length ? [label + ' · ' + added.map(([, name]) => name).join('、')] : []
  }),
)

function toggle(key: Scope) {
  draft.value[key] = draft.value[key].length ? [] : fields.map(([name]) => name)
}
function save() {
  if (stale.value || props.disabled || !changed.value) return
  if (!confirm.value && additions.value.length) {
    confirm.value = true
    return
  }
  emit('save', copy(draft.value))
}
</script>

<template>
  <section class="privacy" aria-labelledby="scope-title">
    <h3 id="scope-title">公开范围</h3>
    <p>独立档案页、公开 REST API 和主题 Finder 可分别授权。清空某一列可关闭对应入口。</p>
    <p>
      具体播放时间仅随同一列中已公开的最近播放或每日曲目显示。年报默认公开年度汇总，日历与趋势展示相对强度。
    </p>
    <table>
      <thead>
        <tr>
          <th scope="col">数据项</th>
          <th v-for="out in outputs" :key="out.key" scope="col">
            {{ out.label }}
            <button
              type="button"
              :aria-label="out.label + (draft[out.key].length ? '清空' : '全选')"
              :disabled="disabled || confirm"
              @click="toggle(out.key)"
            >
              {{ draft[out.key].length ? '清空' : '全选' }}
            </button>
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="[name, title] in fields" :key="name" :class="{ start: name === 'recent' }">
          <th scope="row">{{ title }}</th>
          <td v-for="out in outputs" :key="out.key">
            <label
              ><input
                v-model="draft[out.key]"
                :aria-label="out.label + ' · ' + title"
                :disabled="disabled || confirm"
                type="checkbox"
                :value="name"
            /></label>
          </td>
        </tr>
      </tbody>
    </table>
    <fieldset v-if="annualPage" class="year-options" :disabled="disabled || confirm">
      <legend>档案页 · 年报详情</legend>
      <p>以下内容需单独勾选，适用于所有年份，可能包含明细过期前的统计。「全选」仅选择上表项目。</p>
      <div>
        <label v-for="[key, title] in details" :key="key">
          <input v-model="draft.page" type="checkbox" :value="key" />
          {{ title }}
        </label>
      </div>
    </fieldset>
    <p>
      播放次数和封面随已勾选的列表展示。公开喜欢的歌曲列表将包含歌曲
      ID，访客可由此得知数量。头像和封面由网易云图片服务加载。
    </p>
    <p v-if="stale" role="alert">其他操作已更改公开范围，请关闭后重新设置。</p>
    <div v-else-if="confirm" class="review" role="alert">
      <strong>以下新增内容将允许访客读取</strong>
      <p v-for="line in additions" :key="line">{{ line }}</p>
    </div>
    <div class="actions">
      <button :disabled="disabled" @click="confirm ? (confirm = false) : emit('cancel')">
        {{ confirm ? '返回修改' : '取消' }}
      </button>
      <button class="primary" :disabled="disabled || stale || !changed" @click="save">
        {{ confirm ? '确认公开' : '保存公开范围' }}
      </button>
    </div>
  </section>
</template>

<style scoped>
.privacy {
  margin: 1rem 0;
  padding: 1rem;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 0.65rem;
  font-size: 0.8125rem;
  color: #334155;
}
h3 {
  font-size: 0.95rem;
  font-weight: 600;
}
p {
  margin: 0.35rem 0;
  color: #526075;
}
table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  margin: 0.75rem 0;
  background: white;
}
th,
td {
  text-align: center;
  border-bottom: 1px solid #edf0f3;
  padding: 0.12rem 0.25rem;
  font-weight: 400;
}
.start {
  border-top: 2px solid #cbd5e1;
}
.year-options {
  min-width: 0;
  padding: 0.8rem;
  margin: 1rem 0;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
}
.year-options legend {
  font-weight: 600;
  padding-inline: 0.4rem;
}
.year-options div {
  display: flex;
  flex-wrap: wrap;
  gap: 0.2rem 1.6rem;
}
.year-options label {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  justify-content: flex-start;
}
thead th {
  font-weight: 600;
  padding: 0.5rem 0;
}
th:first-child {
  width: 37%;
  text-align: left;
  padding-left: 0.7rem;
}
label {
  display: grid;
  place-items: center;
  min-height: 2.1rem;
  cursor: pointer;
}
input {
  width: 1rem;
  height: 1rem;
  accent-color: #bd3341;
  cursor: pointer;
}
thead button {
  display: block;
  margin: auto;
  font-size: 0.75rem;
  color: #ad303e;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 0.5rem;
  margin-top: 0.8rem;
}
.actions button {
  padding: 0.38rem 0.7rem;
  background: white;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
}
.actions .primary {
  background: #bd3341;
  color: white;
  border-color: #bd3341;
}
button:disabled {
  opacity: 0.55;
}
.review {
  padding: 0.75rem;
  background: #fff4e5;
  border-radius: 0.5rem;
  color: #8a4012;
}
@media (max-width: 550px) {
  .privacy {
    padding: 0.6rem;
    font-size: 0.75rem;
  }
  th:first-child {
    width: 36%;
    padding-left: 0.25rem;
  }
  thead th {
    font-size: 0.7rem;
  }
}
</style>
