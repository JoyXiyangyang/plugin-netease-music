export type Day = {
  date: string
  recordedPlays?: number | null
  distinctSongs?: number | null
  knownArtists?: number | null
  incompleteCredits?: number | null
  expired: boolean
  musicDurationRaw?: number | null
  reportSource?: string | null
  limited: boolean
  provisional: boolean
}
export type Period = {
  from: string
  through: string
  days: Day[]
  reportIssues?: Record<string, string>
}
export type Series = {
  granularity: 'month' | 'year' | 'range'
  today: string
  version: number
  current: Period
  comparison?: Period | null
  recentIssue?: string
}
export const metrics = {
  musicDurationRaw: '音乐时长原值',
  recordedPlays: '已记录次数',
  distinctSongs: '不同歌曲数',
  knownArtists: '已识别歌手数',
} as const
export type Metric = keyof typeof metrics
export const dayMs = 86400000
export const shift = (date: string, n: number) =>
  new Date(Date.parse(date) + n * dayMs).toISOString().slice(0, 10)
export const span = (from: string, through: string) =>
  (Date.parse(through) - Date.parse(from)) / dayMs + 1
export const firstWeekday = (date: string) => (new Date(date).getUTCDay() + 6) % 7
export const label = (value: number | null | undefined) =>
  value == null ? '—' : Number(value.toFixed(2)).toLocaleString('zh-CN')

// All dates in the input are UTC+8 calendar labels. Only the selected source
// determines whether a point is provisional, limited or absent.
export function point(day: Day, key: Metric) {
  const report = key === 'musicDurationRaw'
  const value = day[key] ?? null
  const limited = report && day.limited
  const provisional = report && day.provisional
  const incomplete = key === 'knownArtists' && !!day.incompleteCredits
  return { day, value, limited, provisional, incomplete, usable: value != null && !limited }
}
export type Point = ReturnType<typeof point>
export function describe(p: Point) {
  const flags = [
    p.value == null ? '缺失' : label(p.value),
    p.limited ? '受限' : '',
    p.provisional ? '待结算' : '',
    p.incomplete ? '歌手信息不全' : '',
    p.day.expired ? '明细已过期' : '',
  ].filter(Boolean)
  return p.day.date + ' · ' + flags.join(' · ')
}

export function summarize(points: Point[]) {
  let known = 0,
    positive = 0,
    sum = 0,
    limited = 0,
    provisional = 0,
    missing = 0
  let peak: Point | undefined
  for (const p of points) {
    if (p.provisional) provisional++
    if (p.limited) limited++
    if (p.value == null) {
      missing++
      continue
    }
    if (!p.usable) continue
    known++
    sum += p.value
    if (p.value > 0) positive++
    if (!peak || p.value > peak.value!) peak = p
  }
  return { known, missing, limited, positive, provisional, mean: known ? sum / known : null, peak }
}
export function paired(current: Point[], comparison: Point[]) {
  let n = 0,
    a = 0,
    b = 0
  current.forEach((p, i) => {
    const ref = comparison[i]
    if (!p.usable || !ref?.usable) return
    n++
    a += p.value!
    b += ref.value!
  })
  return {
    n,
    mean: n ? a / n : null,
    previous: n ? b / n : null,
    difference: n ? (a - b) / n : null,
    percent: b ? ((a - b) * 100) / b : null,
  }
}

// Four discrete bins, fixed for every cell within the displayed month or year.
// Use a square-root scale so a single unusually large value does not flatten the map.
export function level(p: Point, maximum: number): string {
  if (p.value == null) return 'gap'
  if (p.limited) return 'limited'
  if (!p.value) return 'zero'
  return 'heat' + Math.min(4, Math.ceil(4 * Math.sqrt(p.value / Math.max(maximum, 1))))
}

export function streak(points: Point[]) {
  let best = 0,
    running = 0
  for (const p of points) {
    running = p.usable && p.value! > 0 ? running + 1 : 0
    best = Math.max(best, running)
  }
  return best
}

export function lines(points: Point[], ceiling: number, width: number, height: number) {
  const paths: string[] = []
  const dots: { x: number; y: number; i: number }[] = []
  let segment: string[] = []
  const end = () => {
    if (segment.length > 1) paths.push(segment.join(' '))
    segment = []
  }
  points.forEach((p, i) => {
    if (!p.usable) {
      end()
      return
    }
    const x = points.length === 1 ? width / 2 : (i * width) / (points.length - 1)
    const y = height - (height * p.value!) / ceiling
    segment.push(x + ',' + y)
    dots.push({ x, y, i })
  })
  end()
  return { paths, dots }
}
