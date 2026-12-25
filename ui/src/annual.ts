export type Month = {
  month: string
  days: number
  reported: number[]
  recorded: number[]
  limited: number[]
  provisional: number
  positive: number
  active: number
  musicRaw?: string | null
  plays?: number | null
  reportIssue: boolean
}
export type Annual = {
  year: string
  from: string
  through: string
  today: string
  availableYears: string[]
  coverage: {
    days: number
    reported: number
    positive: number
    provisional: number
    limited: number
    recorded: number
    expired: number
    both: number
    missing: number
    active?: number | null
  }
  musicRaw?: string | null
  months: Month[]
  plays?: number | null
  distinctSongs?: number | null
  knownArtists?: number | null
  incompleteCredits: number
  hours: number[]
  songs: { rank: number; title: string; artists: string[]; plays: number }[]
  artists: { rank: number; id: string; name?: string; plays: number; observedDays: number }[]
  recentIssue: boolean
  footprint?: { year: string; playNum?: number | null; playDuration?: number | null } | null
  footprintsAt: number
}

// Render large raw totals without a lossy number conversion.
export const amount = (n?: string | number | null) =>
  n == null ? '—' : String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ',')

export function ranges(days: number[]) {
  const groups: string[] = []
  for (let i = 0; i < days.length; i++) {
    const start = days[i]!
    while (days[i + 1] === days[i]! + 1) i++
    groups.push(start === days[i] ? String(start) : start + '–' + days[i])
  }
  return groups.length ? groups.join('、') + ' 日' : '无'
}

export const hour = (i: number) => String(i).padStart(2, '0') + ':00'
export const hourRange = (i: number) => hour(i) + '–' + hour(i + 1)
export const height = (n: number, max: number) =>
  n > 0 && max > 0 ? Math.max(3, (100 * n) / max) + '%' : '0%'
