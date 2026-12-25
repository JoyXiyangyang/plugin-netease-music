import { mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { request } from '../account'
import VisibilityPanel from '../views/VisibilityPanel.vue'

it('sends visibility as JSON even though it shares the page key with pagination', async () => {
  const fetcher = vi.fn<typeof fetch>(async () => Response.json({}))
  vi.stubGlobal('fetch', fetcher)
  try {
    const fields = { page: ['recent', 'playTime'], api: ['daily'], finder: ['annual'] }
    await request('visibility', 'POST', 'rev', undefined, fields)
    expect(fetcher).toHaveBeenCalledWith(
      expect.stringMatching(/accounts\/visibility$/),
      expect.objectContaining({ body: JSON.stringify(fields) }),
    )
    await request('history', 'GET', 'rev', undefined, { page: 3 })
    expect(fetcher).toHaveBeenLastCalledWith(
      expect.stringMatching(/history\?page=3$/),
      expect.anything(),
    )
  } finally {
    vi.unstubAllGlobals()
  }
})

const closed = { page: [], api: [], finder: [] }

it('requires a second opt-in for page details and revokes them with the annual report', async () => {
  const view = mount(VisibilityPanel, { props: { value: closed, disabled: false } })
  await view.get('[aria-label="档案页全选"]').trigger('click')
  expect(view.findAll('.year-options input:checked')).toHaveLength(0)
  expect(view.findAll('.year-options input')).toHaveLength(4)
  await view.get('[value="annualSongs"]').setValue(true)
  await view.get('.primary').trigger('click')
  expect(view.get('.review').text()).toContain('年度歌曲与次数')
  await view.get('.actions button').trigger('click')
  await view.get('[aria-label="档案页 · 年度听歌报告"]').setValue(false)
  expect(view.find('.year-options').exists()).toBe(false)
  await view.get('.primary').trigger('click')
  await view.get('.primary').trigger('click')
  expect(JSON.stringify(view.emitted('save'))).not.toContain('annualSongs')
  view.unmount()
})

it('requires an explicit confirmation and only sends selected fields for each output', async () => {
  const view = mount(VisibilityPanel, { props: { value: closed, disabled: false } })
  expect(view.findAll('input[type=checkbox]')).toHaveLength(60)
  await view.get('[aria-label="档案页 · 一周排行"]').setValue(true)
  await view.get('[aria-label="REST API · 历史排行"]').setValue(true)
  await view.get('[aria-label="Finder · 昵称"]').setValue(true)
  await view.get('.primary').trigger('click')
  expect(view.emitted('save')).toBeUndefined()
  expect(view.get('.review').text()).toContain('一周排行')
  await view.get('.primary').trigger('click')
  expect(view.emitted('save')).toEqual([[{ page: ['week'], api: ['all'], finder: ['nickname'] }]])
  expect(closed.page).toEqual([])
  view.unmount()
})

it('clears one channel without expanding the other two', async () => {
  const value = { page: ['week'], api: ['level'], finder: ['created'] }
  const view = mount(VisibilityPanel, { props: { value, disabled: false } })
  await view.get('[aria-label="档案页清空"]').trigger('click')
  await view.get('.primary').trigger('click')
  expect(view.emitted('save')).toEqual([[{ ...value, page: [] }]])
  view.unmount()
})

it('prevents overwriting newer permissions from a stale form', async () => {
  const view = mount(VisibilityPanel, { props: { value: closed, disabled: false } })
  await view.get('[aria-label="Finder全选"]').trigger('click')
  await view.setProps({ value: { ...closed, page: ['week'] } })
  expect(view.get('[role=alert]').text()).toContain('已更改公开范围')
  expect(view.get('.primary').attributes('disabled')).toBeDefined()
  view.unmount()
})
