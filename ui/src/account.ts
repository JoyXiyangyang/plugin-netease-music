export type Account = {
  phase: 'unbound' | 'bound' | 'invalid' | 'locked'
  revision: string
  nickname: string
  uidTail: string
  checkedAt: number
}

export type Qr = {
  phase: 'waiting' | 'confirm'
  session: string
  image?: string
  expiresAt: number
}

export class AccountError extends Error {}

export type Scope = 'page' | 'api' | 'finder'
export type Visibility = Record<Scope, string[]>

export async function request<T>(
  resource:
    | 'current'
    | 'qr'
    | 'check'
    | 'poll'
    | 'snapshot'
    | 'schedule'
    | 'sync'
    | 'visibility'
    | 'annual'
    | 'footprints'
    | 'history'
    | 'calendar'
    | 'day-tracks'
    | 'trends'
    | 'daily'
    | 'artists'
    | 'retention'
    | 'backfill',
  method: 'GET' | 'POST' | 'DELETE',
  revision?: string,
  session?: string,
  settings?:
    | { minutes: number }
    | Visibility
    | { query: Record<string, string> }
    | { page: number }
    | { month: string }
    | { retention: number; version: number; confirmed: boolean }
    | { purge: boolean },
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Netease-Action': 'console',
    Accept: 'application/json',
  }
  if (revision) headers['X-Netease-Revision'] = revision
  if (session) headers['X-Netease-Session'] = session
  let body: string | undefined
  let query = ''
  if (settings && 'minutes' in settings) {
    headers['X-Netease-Minutes'] = String(settings.minutes)
  } else if (settings && 'query' in settings) {
    const params = new URLSearchParams(settings.query)
    if (params.size) query = '?' + params.toString()
  } else if (settings && 'page' in settings && typeof settings.page === 'number') {
    query = '?page=' + settings.page
  } else if (settings && 'month' in settings) {
    headers['X-Netease-Month'] = settings.month
  } else if (settings && 'retention' in settings) {
    headers['X-Netease-Retention'] = String(settings.retention)
    headers['X-Netease-History-Version'] = String(settings.version)
    if (settings.confirmed) headers['X-Netease-Confirm'] = 'shorten'
  } else if (settings && 'purge' in settings) {
    headers['X-Netease-History'] = settings.purge ? 'delete' : 'seal'
    if (settings.purge) headers['X-Netease-Confirm'] = 'delete-history'
  } else if (settings) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(settings)
  }
  const response = await fetch(
    '/apis/console.netease-music.local/v1alpha1/accounts/' + resource + query,
    {
      method,
      headers,
      ...(method === 'POST' && body ? { body } : {}),
      credentials: 'same-origin',
      cache: 'no-store',
      redirect: 'error',
      signal: AbortSignal.timeout(resource === 'sync' ? 55000 : 25000),
    },
  )
  if (response.status === 401 || response.status === 403) throw new AccountError('forbidden')
  const data = await response.json()
  if (!response.ok) throw new AccountError(data.error)
  return data
}
