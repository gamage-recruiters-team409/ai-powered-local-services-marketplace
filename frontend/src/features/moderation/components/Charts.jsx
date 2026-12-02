import { useId } from 'react'

import { formatNumber, formatPercent } from '../utils/format'
import styles from '../moderation.module.css'

const DONUT_COLORS = ['#ef4444', '#f59e0b', '#3b82f6', '#14b8a6', '#8b5cf6', '#64748b']

/**
 * Accessible SVG donut for a categorical distribution (reports/hidden/rejected by reason). Renders coloured arcs, a
 * centre total, a legend with percentages, and a visually hidden table for screen readers. Empty data shows a neutral
 * ring and an empty-state label — never fabricated segments.
 *
 * @param {{ segments: {label:string,value:number}[], total:number, centreLabel?:string, summary:string }} props
 */
export function DonutChart({ segments = [], total, centreLabel = 'Total', summary }) {
  const tableId = useId()
  const sum = total ?? segments.reduce((acc, s) => acc + (s.value || 0), 0)
  const radius = 54
  const circumference = 2 * Math.PI * radius
  let offset = 0

  const withColor = segments.map((s, i) => ({ ...s, color: s.color ?? DONUT_COLORS[i % DONUT_COLORS.length] }))
  const hasData = sum > 0 && withColor.some((s) => (s.value || 0) > 0)

  return (
    <div className={styles.donutWrap}>
      <figure className={styles.donut} aria-label={summary} role="group">
        <svg viewBox="0 0 140 140" width="150" height="150" aria-hidden="true">
          <circle cx="70" cy="70" r={radius} fill="none" stroke="var(--adm-color-border)" strokeWidth="16" />
          {hasData &&
            withColor.map((s) => {
              const fraction = (s.value || 0) / sum
              const dash = fraction * circumference
              const seg = (
                <circle
                  key={s.label}
                  cx="70"
                  cy="70"
                  r={radius}
                  fill="none"
                  stroke={s.color}
                  strokeWidth="16"
                  strokeDasharray={`${dash} ${circumference - dash}`}
                  strokeDashoffset={-offset}
                  transform="rotate(-90 70 70)"
                  strokeLinecap="butt"
                />
              )
              offset += dash
              return seg
            })}
          <text x="70" y="66" textAnchor="middle" className={styles.donutTotal}>
            {formatNumber(sum)}
          </text>
          <text x="70" y="86" textAnchor="middle" className={styles.donutCaption}>
            {centreLabel}
          </text>
        </svg>
      </figure>
      <ul className={styles.donutLegend}>
        {withColor.map((s) => (
          <li key={s.label}>
            <span className={styles.legendDot} style={{ background: s.color }} aria-hidden="true" />
            <span className={styles.legendLabel}>{s.label}</span>
            <span className={styles.legendValue}>
              {sum > 0 ? formatPercent((s.value || 0) / sum) : '0%'}
              <span className={styles.legendCount}>({formatNumber(s.value || 0)})</span>
            </span>
          </li>
        ))}
        {!hasData && <li className={styles.legendEmpty}>No reports in this view yet.</li>}
      </ul>
      <table id={tableId} className="fb-sr-only">
        <caption>{summary}</caption>
        <thead>
          <tr>
            <th scope="col">Reason</th>
            <th scope="col">Count</th>
          </tr>
        </thead>
        <tbody>
          {withColor.map((s) => (
            <tr key={s.label}>
              <th scope="row">{s.label}</th>
              <td>{s.value || 0}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/**
 * Accessible SVG area/line trend (reports per day). Smooth-ish polyline with an area fill, dots, an x-axis, a highlighted
 * peak, and a visually hidden table. Empty data shows a flat baseline with an empty label.
 *
 * @param {{ points: {label:string,value:number,title?:string}[], summary:string }} props
 */
export function TrendChart({ points = [], summary }) {
  const tableId = useId()
  const width = 560
  const height = 170
  const padX = 8
  const padY = 16
  const max = Math.max(1, ...points.map((p) => p.value || 0))
  const n = points.length
  const peakIndex = points.reduce((best, p, i) => ((p.value || 0) > (points[best]?.value || 0) ? i : best), 0)

  const coords = points.map((p, i) => {
    const x = n <= 1 ? width / 2 : padX + (i * (width - padX * 2)) / (n - 1)
    const y = height - padY - ((p.value || 0) / max) * (height - padY * 2)
    return { x, y }
  })
  const line = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ')
  const area = coords.length
    ? `${line} L${coords[coords.length - 1].x.toFixed(1)},${height - padY} L${coords[0].x.toFixed(1)},${height - padY} Z`
    : ''

  return (
    <figure className={styles.trend} aria-label={summary} role="group">
      <svg viewBox={`0 0 ${width} ${height}`} width="100%" height={height} preserveAspectRatio="none" aria-hidden="true">
        {[0.25, 0.5, 0.75].map((g) => (
          <line
            key={g}
            x1="0"
            x2={width}
            y1={padY + g * (height - padY * 2)}
            y2={padY + g * (height - padY * 2)}
            stroke="var(--adm-color-border)"
            strokeDasharray="4 5"
          />
        ))}
        {area && <path d={area} fill="var(--adm-color-primary-soft)" opacity="0.6" />}
        {line && <path d={line} fill="none" stroke="var(--adm-color-primary)" strokeWidth="2.5" strokeLinejoin="round" />}
        {coords.map((c, i) => (
          <circle
            key={points[i].label + i}
            cx={c.x}
            cy={c.y}
            r={i === peakIndex ? 5 : 3}
            fill={i === peakIndex ? 'var(--adm-color-primary)' : 'var(--adm-color-surface)'}
            stroke="var(--adm-color-primary)"
            strokeWidth="2"
          />
        ))}
      </svg>
      <div className={styles.trendAxis} aria-hidden="true">
        {points.map((p, i) => (
          <span key={p.label + i} className={i === peakIndex ? styles.axisStrong : ''}>
            {p.label}
          </span>
        ))}
      </div>
      <table id={tableId} className="fb-sr-only">
        <caption>{summary}</caption>
        <thead>
          <tr>
            <th scope="col">Day</th>
            <th scope="col">Reports</th>
          </tr>
        </thead>
        <tbody>
          {points.map((p, i) => (
            <tr key={p.label + i}>
              <th scope="row">{p.title ?? p.label}</th>
              <td>{p.value || 0}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </figure>
  )
}

/**
 * AI score ring (0..1) with the score in the centre and a tone-based colour. Advisory — paired with the High Risk flag
 * and the advisory note in the panel.
 */
export function AiScoreRing({ score, highRisk }) {
  const radius = 52
  const circumference = 2 * Math.PI * radius
  const fraction = Math.max(0, Math.min(1, Number(score) || 0))
  const dash = fraction * circumference
  const color = highRisk ? 'var(--adm-color-danger)' : fraction >= 0.6 ? '#f59e0b' : 'var(--adm-color-primary)'
  return (
    <div className={styles.ring} role="img" aria-label={`AI risk score ${fraction.toFixed(2)} out of 1`}>
      <svg viewBox="0 0 130 130" width="150" height="150" aria-hidden="true">
        <circle cx="65" cy="65" r={radius} fill="none" stroke="var(--adm-color-border)" strokeWidth="12" />
        <circle
          cx="65"
          cy="65"
          r={radius}
          fill="none"
          stroke={color}
          strokeWidth="12"
          strokeDasharray={`${dash} ${circumference - dash}`}
          strokeDashoffset={circumference / 4}
          transform="rotate(-90 65 65)"
          strokeLinecap="round"
        />
        <text x="65" y="62" textAnchor="middle" className={styles.ringScore} style={{ fill: color }}>
          {fraction.toFixed(2)}
        </text>
        <text x="65" y="82" textAnchor="middle" className={styles.ringLabel}>
          SCORE
        </text>
      </svg>
    </div>
  )
}
