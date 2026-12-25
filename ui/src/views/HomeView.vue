<script setup lang="ts">
import { VPageHeader } from '@halo-dev/components'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import MusicIcon from '~icons/ri/album-line'
import ShieldIcon from '~icons/ri/shield-keyhole-line'
import QrIcon from '~icons/ri/qr-code-line'
import { AccountError, request, type Account, type Qr } from '../account'
import SyncPanel from './SyncPanel.vue'

const account = ref<Account>()
const qr = ref<Qr>()
const busy = ref(false)
const polling = ref(false)
const syncing = ref(false)
const confirming = ref(false)
const purge = ref(false)
const finalDelete = ref(false)
function beginUnbind() {
  purge.value = finalDelete.value = false
  confirming.value = true
}
const notice = ref('')
const error = ref('')
let timer: ReturnType<typeof setTimeout>
let disposed = false

const states = { unbound: '未绑定', bound: '已绑定', invalid: '登录已失效', locked: '凭据无法读取' }
const errors: Record<string, string> = {
  configuration: '请检查 Halo 容器挂载的存储密钥和授权服务令牌，然后重试。',
  unavailable: '暂时无法连接授权服务或网易云音乐，请稍后重试。',
  verification: '未能验证登录账号，请重新扫码。',
  expired: '二维码已过期或被替换，请重新扫码。',
  different: '账号与当前绑定不一致。请使用原账号，换号前需先解除绑定。',
  changed: '绑定信息已变更，请刷新状态后重试。',
  busy: '另一项授权操作正在进行，请稍后重试。',
  storage: '无法读写 Halo Secret，请检查存储状态。',
  forbidden: '需要音乐账号管理权限，请检查控制台登录状态和角色授权。',
}
const phase = computed(() => account.value?.phase)
const checked = computed(() =>
  account.value?.checkedAt
    ? new Date(account.value.checkedAt).toLocaleString('zh-CN', { hour12: false })
    : '',
)

function stop() {
  clearTimeout(timer)
  qr.value = undefined
}

function report(e: unknown) {
  error.value = (e instanceof AccountError && errors[e.message]) || '请求未完成，请刷新状态后重试。'
}

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = notice.value = ''
  try {
    await action()
  } catch (e) {
    report(e)
  } finally {
    busy.value = false
  }
}

function refresh() {
  return run(async () => {
    confirming.value = false
    account.value = await request<Account>('current', 'GET')
  })
}

function schedule() {
  timer = setTimeout(poll, 2500)
}

async function poll() {
  const current = qr.value
  if (!current || disposed) return
  polling.value = true
  try {
    if (Date.now() >= current.expiresAt) throw new AccountError('expired')
    const result = await request<Qr | Account>('poll', 'POST', undefined, current.session)
    if (qr.value !== current || disposed) return
    if ('revision' in result) {
      account.value = result
      notice.value = '已验证账号并保存登录凭据。'
      stop()
    } else {
      current.phase = result.phase
      if (current.phase === 'confirm') current.image = undefined
      schedule()
    }
  } catch (e) {
    if (qr.value !== current || disposed) return
    stop()
    report(e)
  } finally {
    polling.value = false
  }
}

function start() {
  return run(async () => {
    const result = await request<Qr>('qr', 'POST', account.value?.revision)
    if (disposed) return
    qr.value = result
    schedule()
  })
}

function cancel() {
  return run(async () => {
    const session = qr.value?.session
    stop()
    try {
      await request('qr', 'DELETE', undefined, session)
    } catch (e) {
      if (!(e instanceof AccountError) || e.message !== 'expired') throw e
    } finally {
      account.value = await request<Account>('current', 'GET')
    }
  })
}

function check() {
  return run(async () => {
    account.value = await request<Account>('check', 'POST', account.value?.revision)
    if (phase.value === 'bound') notice.value = '登录状态正常。'
  })
}

function unbind() {
  if (purge.value && !finalDelete.value) {
    finalDelete.value = true
    return
  }
  return run(async () => {
    confirming.value = false
    account.value = await request<Account>(
      'current',
      'DELETE',
      account.value?.revision,
      undefined,
      { purge: purge.value },
    )
    notice.value = purge.value ? '已解绑并删除该账号在本站保存的历史。' : '已解绑，历史已私密封存。'
  })
}

onMounted(refresh)
onBeforeUnmount(() => {
  disposed = true
  stop()
})
</script>

<template>
  <VPageHeader title="网易云音乐档案">
    <template #icon><MusicIcon /></template>
  </VPageHeader>
  <main class="music" aria-labelledby="account-title">
    <header>
      <h2 id="account-title">网易云音乐账号</h2>
      <span v-if="account" class="badge" :class="account.phase">{{ states[account.phase] }}</span>
    </header>
    <section v-if="qr" class="panel qr">
      <template v-if="qr.phase === 'waiting'">
        <img :src="qr.image" alt="网易云音乐登录二维码" width="196" height="196" />
        <h3>请用网易云音乐 App 扫码</h3>
        <p>二维码两分钟内有效，确认前请核对手机上的登录信息。</p>
      </template>
      <template v-else>
        <QrIcon class="scan" aria-hidden="true" />
        <h3>已扫码，等待手机确认</h3>
        <p>请在网易云音乐 App 中确认登录。</p>
      </template>
      <button :disabled="busy || polling" @click="cancel">取消扫码</button>
    </section>
    <section v-else-if="account" class="panel" :class="{ compact: phase === 'bound' }">
      <div class="album" aria-hidden="true">
        <div class="vinyl"></div>
        <div class="sleeve"><MusicIcon /></div>
      </div>
      <div class="details">
        <template v-if="phase === 'unbound'">
          <h3>绑定你的音乐账号</h3>
          <p>使用网易云音乐 App 扫码授权，无需输入密码。</p>
        </template>
        <template v-else-if="phase === 'locked'">
          <h3>无法解密已保存的账号</h3>
          <p>请恢复原存储密钥并刷新状态，或解除绑定后重新扫码。</p>
        </template>
        <template v-else>
          <h3>{{ account.nickname || '网易云音乐用户' }}</h3>
          <p>UID ····{{ account.uidTail }}</p>
          <p>上次检查 {{ checked }}</p>
          <p v-if="phase === 'invalid'" class="danger">
            登录凭据已清除，历史已私密封存。请用同一账号重新扫码。
          </p>
        </template>
      </div>
      <template v-if="confirming">
        <div class="unbind">
          <template v-if="!finalDelete">
            <p>解绑将清除本站凭据与快照，停止同步并撤回全部公开授权，不影响手机登录。</p>
            <label
              ><input v-model="purge" type="radio" :value="false" />
              私密封存历史（按原期限保留明细，同一账号重新授权后恢复）</label
            >
            <label v-if="phase !== 'locked'"
              ><input v-model="purge" type="radio" :value="true" /> 彻底删除历史</label
            >
          </template>
          <p v-else class="danger" role="alert">
            确认永久删除当前账号在本站的全部播放明细、统计汇总和年度报告？此操作无法撤销，不影响其他账号。
          </p>
          <div class="actions">
            <button @click="confirming = false">取消</button>
            <button class="primary" :disabled="busy" @click="unbind">
              {{ finalDelete ? '永久删除并解绑' : purge ? '下一步' : '确认解绑' }}
            </button>
          </div>
        </div>
      </template>
      <div v-else class="actions">
        <button v-if="phase === 'bound'" :disabled="busy || syncing" @click="check">
          检查登录状态
        </button>
        <button
          v-if="phase !== 'locked'"
          :class="{ primary: phase !== 'bound' }"
          :disabled="busy || syncing"
          @click="start"
        >
          <QrIcon aria-hidden="true" />{{ phase === 'unbound' ? '扫码绑定' : '重新扫码' }}
        </button>
        <button
          v-if="phase !== 'unbound'"
          class="danger"
          :disabled="busy || syncing"
          @click="beginUnbind"
        >
          解除绑定
        </button>
      </div>
    </section>
    <div v-if="error" role="alert">
      {{ error }} <button :disabled="busy" @click="refresh">刷新状态</button>
    </div>
    <p v-if="busy || notice" role="status">{{ busy ? '正在处理，请稍候…' : notice }}</p>
    <SyncPanel
      v-if="account && phase === 'bound' && !qr && !confirming"
      :revision="account.revision"
      :disabled="busy"
      @update="account = $event"
      @working="syncing = $event"
    />
    <footer>
      <ShieldIcon
        aria-hidden="true"
      />登录凭据、快照与历史加密保存在本站。公开内容可由访客读取，请按需授权。
    </footer>
  </main>
</template>

<style scoped>
.unbind {
  flex-basis: 100%;
  text-align: left;
  padding: 1rem;
  background: #fff8f6;
  border-radius: 0.5rem;
}
.unbind label {
  display: block;
  margin: 0.65rem 0;
  cursor: pointer;
}
.unbind input {
  accent-color: #bd3341;
}
.unbind .actions {
  justify-content: flex-end;
}
.music {
  margin: 1rem;
  min-width: 0;
  border: 1px solid #e5e7eb;
  border-radius: 0.75rem;
  background: white;
  color: #526075;
  font-size: 0.875rem;
  line-height: 1.7;
  overflow-wrap: anywhere;
}
header,
footer,
.actions,
button {
  display: flex;
  align-items: center;
  gap: 0.625rem;
}
header,
footer {
  padding: 1rem 1.25rem;
}
header {
  justify-content: space-between;
  border-bottom: 1px solid #edf0f3;
}
footer {
  border-top: 1px solid #edf0f3;
  font-size: 0.8125rem;
}
footer svg {
  flex-shrink: 0;
  font-size: 1.125rem;
  color: #64748b;
}
h2,
h3 {
  color: #1e293b;
  font-weight: 600;
}
h2 {
  font-size: 1rem;
}
h3 {
  margin-bottom: 0.375rem;
  font-size: 1.125rem;
}
.badge {
  padding: 0.125rem 0.625rem;
  border-radius: 2rem;
  background: #f1f5f9;
  font-size: 0.75rem;
}
.bound {
  background: #e5f7ee;
  color: #116246;
}
.invalid,
.locked {
  background: #fff4dc;
  color: #93420e;
}
.panel {
  padding: clamp(2rem, 8vh, 4.5rem) 1rem;
  text-align: center;
}
.actions {
  justify-content: center;
  flex-wrap: wrap;
  margin-top: 1.5rem;
}
button {
  justify-content: center;
  padding: 0.375rem 0.875rem;
  border: 1px solid #d7dce3;
  border-radius: 0.4rem;
  background: white;
  color: #334155;
  cursor: pointer;
  font-weight: 500;
}
button:hover {
  filter: brightness(0.95);
}
button:disabled {
  opacity: 0.55;
  cursor: wait;
}
.primary {
  background: #bd3341;
  color: white;
  border-color: #bd3341;
}
.danger,
[role='alert'] {
  color: #b42335;
}
p.danger {
  margin-top: 1rem;
}
[role='status'],
[role='alert'] {
  text-align: center;
  padding: 1rem;
}
[role='status'] {
  color: #116246;
}
[role='alert'] button,
.qr button {
  margin: 1rem auto 0;
}
.qr img,
.scan {
  display: block;
  margin: 0 auto 1rem;
}
.scan {
  color: #178458;
  font-size: 4rem;
}
.album {
  position: relative;
  width: 8rem;
  margin: 0 auto 1.75rem;
}
.sleeve,
.vinyl {
  width: 5.5rem;
  height: 5.5rem;
  box-shadow: 0 5px 12px rgb(23 23 23 / 12%);
}
.vinyl {
  position: absolute;
  right: 0;
  border-radius: 50%;
  background:
    radial-gradient(circle, #fff 3%, #cb4247 4% 25%, transparent 26%),
    repeating-radial-gradient(#292b33 0 2px, #3b3e47 2px 3px);
}
.sleeve {
  position: relative;
  display: grid;
  place-items: center;
  background: linear-gradient(145deg, #ed806a, #bf333f);
  border-radius: 0.35rem;
  transform: rotate(-6deg);
  color: white;
  font-size: 2.5rem;
}
.compact {
  padding: 1.25rem;
  display: flex;
  align-items: center;
  text-align: left;
  gap: 1rem;
  flex-wrap: wrap;
}
.compact .album {
  margin: 0;
  width: 4.5rem;
}
.compact .sleeve,
.compact .vinyl {
  width: 3.25rem;
  height: 3.25rem;
  font-size: 1.6rem;
}
.compact .details {
  flex: 1 1 12rem;
}
.compact h3 {
  margin: 0;
}
.compact p {
  font-size: 0.8rem;
}
.compact .actions,
.compact p.danger {
  margin: 0;
}
@media (max-width: 520px) {
  .compact .actions {
    justify-content: flex-start;
    gap: 0.375rem;
  }
  .compact button {
    padding: 0.35rem 0.55rem;
    font-size: 0.8rem;
  }
}
</style>
