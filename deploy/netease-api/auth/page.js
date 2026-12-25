'use strict'

const get = selector => document.querySelector(selector)
const owner = sessionStorage.localSession ||= crypto.randomUUID()
const messages = {
  idle: '本次测试已结束。可以再次扫码。',
  preparing: '正在向网易云申请登录二维码…',
  waiting: '请打开网易云音乐 App，使用「扫一扫」扫码。',
  confirm: '已扫码，请在手机上核对并确认登录。',
  verifying: '正在核对账号归属…',
  testing: '已确认账号，正在逐项检查数据',
  complete: '测试完成，已释放本次登录凭据。',
  limited: '上游限制了请求频率，本轮已停止。',
  expired: '二维码已失效，请重新生成。',
  qr_error: '暂时无法获取扫码状态，请重新生成。',
  auth_error: '没有确认有效的账号登录，请重新扫码。',
  busy: '另一个标签页已有测试，请返回原页面。会话将在 15 分钟内清除。',
}
const labels = {
  available: '可读取', empty: '返回空列表', unknown: '结构待核对',
  unauthorized: '需要授权', denied: '无访问权限', failed: '请求未成功',
}
let timer
let revision = 0
async function action(name) {
  clearTimeout(timer)
  const rev = ++revision
  try {
    const res = await fetch('/' + name, { method: 'POST', headers: { 'X-Local-Session': owner } })
    if (!res.ok) throw new Error()
    const state = await res.json()
    if (rev !== revision) return
    const { phase, image, results = [], total } = state
    const active = ['preparing', 'waiting', 'confirm', 'verifying', 'testing'].includes(phase)
    get('h1').textContent = state.verified ? '账号数据检查' : '网易云音乐扫码授权'
    get('#message').textContent = messages[phase] + (phase === 'testing' ? ' ' + results.length + ' / ' + total : '')
    get('#qr').hidden = !image
    if (image) get('#qr').src = image
    else get('#qr').removeAttribute('src')
    get('#start').hidden = !['idle','expired','qr_error','auth_error'].includes(phase)
    get('#clear').hidden = phase === 'busy' || phase === 'idle'
    get('#clear').textContent = active ? '取消本次测试' : '清除结果'
    get('progress').hidden = phase !== 'testing'
    get('progress').max = total || 1
    get('progress').value = results.length
    get('ol').replaceChildren(...results.map(item => {
      const row = document.createElement('li')
      row.textContent = item.label
      const status = document.createElement('span')
      status.textContent = labels[item.status] + (item.count ? ' · ' + item.count + ' 条' : '')
      if (item.status !== 'available') status.className = 'note'
      row.append(status)
      return row
    }))
    if (active) timer = setTimeout(() => action('state'), 1300)
  } catch {
    if (rev !== revision) return
    get('#message').textContent = '无法连接本地服务，请刷新页面。'
    get('#qr').hidden = true
  }
}
get('#start').onclick = () => action('start')
get('#clear').onclick = () => action('clear')
action('start')
