import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import HomeView from '../views/HomeView.vue'

vi.mock('../views/SyncPanel.vue', () => ({ default: { template: '<div />' } }))

vi.mock('@halo-dev/components', () => ({
  VPageHeader: { props: ['title'], template: '<h1>{{ title }}</h1>' },
}))

type RequestOptions = { method: string; headers: Record<string, string> }
const fetchMock = vi.fn<(url: string, options: RequestOptions) => Promise<Response>>()
const unbound = { phase: 'unbound', revision: 'none' }
const bound = {
  phase: 'bound',
  revision: '1',
  nickname: '测试用户',
  uidTail: '7890',
  checkedAt: 12345678,
}
const qr = {
  phase: 'waiting',
  session: 'test-session',
  image: 'data:image/png;base64,YQ==',
  expiresAt: Date.now() + 120000,
}

function reply(value: object, status = 200) {
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify(value), { status }))
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('fetch', fetchMock)
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  fetchMock.mockReset()
})

it('binds only after confirmation and stops polling', async () => {
  reply(unbound)
  reply(qr)
  reply({ phase: 'confirm' })
  reply(bound)
  const view = mount(HomeView)
  await flushPromises()
  expect(view.text()).toContain('未绑定')
  await view.get('button').trigger('click')
  await flushPromises()
  expect(view.get('img').attributes('src')).toBe(qr.image)
  await vi.advanceTimersByTimeAsync(2500)
  expect(view.text()).toContain('等待手机确认')
  expect(view.find('img').exists()).toBe(false)
  await vi.advanceTimersByTimeAsync(8000)
  expect(view.text()).toContain('测试用户')
  expect(view.text()).toContain('····7890')
  expect(fetchMock).toHaveBeenCalledTimes(4)
  expect(fetchMock.mock.calls[2]?.[1].headers['X-Netease-Session']).toBe(qr.session)
  view.unmount()
})

it('checks the binding and requires explicit confirmation before deleting it', async () => {
  reply(bound)
  reply({ ...bound, phase: 'invalid', revision: '2' })
  reply(unbound)
  const view = mount(HomeView)
  await flushPromises()
  const click = async (text: string) => {
    await view
      .findAll('button')
      .find((b) => b.text() === text)!
      .trigger('click')
    await flushPromises()
  }
  await click('检查登录状态')
  expect(view.text()).toContain('登录已失效')
  await click('解除绑定')
  await click('取消')
  expect(fetchMock).toHaveBeenCalledTimes(2)
  await click('解除绑定')
  await click('确认解绑')
  expect(fetchMock.mock.calls[2]?.[1].method).toBe('DELETE')
  expect(fetchMock.mock.calls[2]?.[1].headers['X-Netease-Revision']).toBe('2')
  expect(view.text()).toContain('未绑定')
  expect(view.text()).not.toContain('测试用户')
  view.unmount()
})

it('does not display raw service failures or poll an expired QR again', async () => {
  reply(unbound)
  reply(qr)
  reply({ error: 'expired', detail: 'private-error-text' }, 410)
  const view = mount(HomeView)
  await flushPromises()
  await view.get('button').trigger('click')
  await flushPromises()
  await vi.advanceTimersByTimeAsync(8000)
  expect(view.get('[role=alert]').text()).toContain('已过期')
  expect(view.text()).not.toContain('private-error-text')
  expect(view.find('img').exists()).toBe(false)
  expect(fetchMock).toHaveBeenCalledTimes(3)
  view.unmount()
})

it('stops polling when leaving the console', async () => {
  reply(unbound)
  reply(qr)
  const view = mount(HomeView)
  await flushPromises()
  await view.get('button').trigger('click')
  await flushPromises()
  view.unmount()
  await vi.advanceTimersByTimeAsync(8000)
  expect(fetchMock).toHaveBeenCalledTimes(2)
})
it('defaults to sealing, cancels permanent deletion and sends both confirmations only on the last step', async () => {
  reply(bound)
  reply(unbound)
  const view = mount(HomeView)
  await flushPromises()
  const click = async (name: string) => {
    await view
      .findAll('button')
      .find((b) => b.text() === name)!
      .trigger('click')
    await flushPromises()
  }
  await click('解除绑定')
  expect((view.get('input').element as HTMLInputElement).checked).toBe(true)
  await view.findAll('input')[1]!.setValue()
  await click('下一步')
  expect(view.text()).toContain('年度报告')
  await click('取消')
  expect(fetchMock).toHaveBeenCalledTimes(1)
  expect(view.text()).toContain('测试用户')
  await click('解除绑定')
  expect((view.get('input').element as HTMLInputElement).checked).toBe(true)
  await view.findAll('input')[1]!.setValue()
  await click('下一步')
  await click('永久删除并解绑')
  expect(fetchMock.mock.calls[1]?.[1].headers).toMatchObject({
    'X-Netease-History': 'delete',
    'X-Netease-Confirm': 'delete-history',
  })
  view.unmount()
})
