/*
 * Dates and times for the booking screens. Bookings happen in Sri Lanka, so every date and time is shown in
 * Asia/Colombo, whatever the device's own time zone is.
 */

export const BUSINESS_TIME_ZONE = 'Asia/Colombo'

const DATE_KEY = /^(\d{4})-(\d{2})-(\d{2})$/

/** "2026-10-23" → Date at UTC noon (safe to format as a calendar day in any zone). */
function dayFromKey(dateKey) {
  const m = DATE_KEY.exec(dateKey ?? '')
  return m ? new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 12)) : null
}

function format(date, options) {
  return new Intl.DateTimeFormat('en-GB', options).format(date)
}

/**
 * Date pieces in one time zone, joined by hand so the text is the same in every browser
 * (Intl puts commas differently depending on which fields are asked for).
 */
function pieces(date, timeZone) {
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone,
    weekday: 'short',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
    hour12: false,
  }).formatToParts(date)
  const get = (type) => parts.find((p) => p.type === type)?.value ?? ''
  const hour = Number(get('hour')) % 24
  return {
    weekday: get('weekday'),
    day: String(Number(get('day'))),
    month: get('month'),
    year: get('year'),
    time: formatClock(`${String(hour).padStart(2, '0')}:${get('minute')}`),
  }
}

/** Today in Sri Lanka as yyyy-MM-dd. */
export function todayKey(now = new Date()) {
  return dateKeyOf(now)
}

/** Instant → its Sri Lanka calendar day as yyyy-MM-dd. */
export function dateKeyOf(instant) {
  const date = instant instanceof Date ? instant : new Date(instant)
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: BUSINESS_TIME_ZONE,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(date)
  const get = (type) => parts.find((p) => p.type === type)?.value
  return `${get('year')}-${get('month')}-${get('day')}`
}

export function addDays(dateKey, days) {
  const day = dayFromKey(dateKey)
  if (!day) {
    return dateKey
  }
  day.setUTCDate(day.getUTCDate() + days)
  return day.toISOString().slice(0, 10)
}

/** "2026-10-23" → "Fri, 23 Oct 2026" (withYear) or "Fri, 23 Oct". */
export function formatDay(dateKey, { withYear = true } = {}) {
  const day = dayFromKey(dateKey)
  if (!day) {
    return ''
  }
  const p = pieces(day, 'UTC')
  return `${p.weekday}, ${p.day} ${p.month}${withYear ? ` ${p.year}` : ''}`
}

/** "14:30" → "2:30 PM". */
export function formatClock(hhmm) {
  const m = /^(\d{1,2}):(\d{2})/.exec(hhmm ?? '')
  if (!m) {
    return ''
  }
  const hour = Number(m[1])
  const suffix = hour >= 12 ? 'PM' : 'AM'
  const hour12 = hour % 12 === 0 ? 12 : hour % 12
  return `${hour12}:${m[2]} ${suffix}`
}

/** "10:00", "13:00" → "10:00 AM – 1:00 PM". */
export function formatTimeRange(start, end) {
  const from = formatClock(start)
  const to = formatClock(end)
  return to ? `${from} – ${to}` : from
}

function toDate(instant) {
  if (!instant) {
    return null
  }
  const date = new Date(instant)
  return Number.isNaN(date.getTime()) ? null : date
}

/** Instant → "Wed, 22 Oct, 9:00 PM" in Sri Lanka time. */
export function formatDateTime(instant) {
  const date = toDate(instant)
  if (!date) {
    return ''
  }
  const p = pieces(date, BUSINESS_TIME_ZONE)
  return `${p.weekday}, ${p.day} ${p.month}, ${p.time}`
}

/** Instant → "21 Oct, 9:00 AM" in Sri Lanka time (timeline). */
export function formatShortDateTime(instant) {
  const date = toDate(instant)
  if (!date) {
    return ''
  }
  const p = pieces(date, BUSINESS_TIME_ZONE)
  return `${p.day} ${p.month}, ${p.time}`
}

/** Instant → "21 Oct" in Sri Lanka time. */
export function formatShortDate(instant) {
  const date = toDate(instant)
  if (!date) {
    return ''
  }
  const p = pieces(date, BUSINESS_TIME_ZONE)
  return `${p.day} ${p.month}`
}

/** 90 → "1 hour 30 min", 180 → "3 hours". */
export function formatDuration(minutes) {
  const total = Number(minutes)
  if (!Number.isFinite(total) || total <= 0) {
    return ''
  }
  const hours = Math.floor(total / 60)
  const rest = total % 60
  const h = hours > 0 ? `${hours} ${hours === 1 ? 'hour' : 'hours'}` : ''
  const m = rest > 0 ? `${rest} min` : ''
  return [h, m].filter(Boolean).join(' ')
}

/** 6500, "LKR" → "LKR 6,500" (decimals only when needed). */
export function formatMoney(amount, currency = 'LKR') {
  const value = Number(amount)
  if (amount === null || amount === undefined || amount === '' || !Number.isFinite(value)) {
    return ''
  }
  const text = value.toLocaleString('en-US', {
    minimumFractionDigits: Number.isInteger(value) ? 0 : 2,
    maximumFractionDigits: 2,
  })
  return `${currency || 'LKR'} ${text}`
}

/** Calendar month as weeks (Monday first). Cells outside the month are null. */
export function monthGrid(year, monthIndex) {
  const first = new Date(Date.UTC(year, monthIndex, 1, 12))
  const daysInMonth = new Date(Date.UTC(year, monthIndex + 1, 0, 12)).getUTCDate()
  const leading = (first.getUTCDay() + 6) % 7
  const cells = Array.from({ length: leading }, () => null)
  for (let d = 1; d <= daysInMonth; d += 1) {
    const mm = String(monthIndex + 1).padStart(2, '0')
    const dd = String(d).padStart(2, '0')
    cells.push(`${year}-${mm}-${dd}`)
  }
  while (cells.length % 7 !== 0) {
    cells.push(null)
  }
  const weeks = []
  for (let i = 0; i < cells.length; i += 7) {
    weeks.push(cells.slice(i, i + 7))
  }
  return weeks
}

export function monthTitle(year, monthIndex) {
  return format(new Date(Date.UTC(year, monthIndex, 1, 12)), { timeZone: 'UTC', month: 'long', year: 'numeric' })
}

/** "09:30" → "morning" | "afternoon" | "evening". */
export function partOfDay(hhmm) {
  const hour = Number(/^(\d{1,2})/.exec(hhmm ?? '')?.[1] ?? 0)
  if (hour < 12) {
    return 'morning'
  }
  return hour < 17 ? 'afternoon' : 'evening'
}

/** Address as one line: "12, Flower Rd, Colombo 07". */
export function formatAddress(address) {
  if (!address) {
    return ''
  }
  return [address.line1, address.line2, address.city, address.district]
    .map((part) => (typeof part === 'string' ? part.trim() : ''))
    .filter((part, index, all) => part && all.indexOf(part) === index)
    .join(', ')
}

/** Whole hours from now until the instant (never negative). */
export function hoursUntil(instant, now = Date.now()) {
  const target = new Date(instant).getTime()
  if (Number.isNaN(target)) {
    return null
  }
  return Math.max(0, Math.floor((target - now) / 3_600_000))
}

/** "Kamal Services" → "KS". */
export function initialsOf(name) {
  const words = (name ?? '').trim().split(/\s+/).filter(Boolean)
  if (words.length === 0) {
    return '?'
  }
  return words
    .slice(0, 2)
    .map((w) => w[0].toUpperCase())
    .join('')
}

/** Time left until an instant as "1h 20m" / "45m"; null when it has passed. */
export function timeLeft(instant, now = Date.now()) {
  const target = new Date(instant).getTime()
  if (Number.isNaN(target) || target <= now) {
    return null
  }
  const minutes = Math.floor((target - now) / 60000)
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return h > 0 ? `${h}h ${String(m).padStart(2, '0')}m` : `${m}m`
}

/** Monday of the week that contains the date (yyyy-MM-dd). */
export function weekStart(dateKey) {
  const [y, m, d] = dateKey.split('-').map(Number)
  const day = new Date(Date.UTC(y, m - 1, d, 12))
  const shift = (day.getUTCDay() + 6) % 7
  return addDays(dateKey, -shift)
}

/** "06:00" → minutes since midnight. */
export function minutesOf(hhmm) {
  const match = /^(\d{1,2}):(\d{2})/.exec(hhmm ?? '')
  return match ? Number(match[1]) * 60 + Number(match[2]) : null
}

/** Minutes from now until an instant (negative when it has passed); null when missing. */
export function minutesUntil(instant, now = Date.now()) {
  const target = new Date(instant).getTime()
  return instant && !Number.isNaN(target) ? (target - now) / 60000 : null
}
