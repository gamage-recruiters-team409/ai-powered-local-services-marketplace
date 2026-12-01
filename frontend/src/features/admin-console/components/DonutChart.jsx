import { useState } from 'react'

const DEFAULT_COLORS = ['#0f766e', '#14b8a6', '#5eead4', '#94a3b8', '#cbd5e1']

/**
 * DonutChart with smooth SVG stroke-dasharray segments, central count label,
 * interactive hover tooltips, and side legend with percentages.
 */
export function DonutChart({
  distribution = [], // [{ reason, label, count, percentage }]
  totalCases = 0,
  centerLabel = 'TOTAL CASES',
}) {
  const [hovered, setHovered] = useState(null)

  const items = distribution.filter((d) => (Number(d.count) || 0) > 0)
  const total = totalCases || items.reduce((acc, d) => acc + (Number(d.count) || 0), 0)

  if (items.length === 0 || total === 0) {
    return (
      <div style={{ padding: '32px 0', textAlign: 'center', color: '#94a3b8', fontSize: '0.875rem' }}>
        No distribution cases recorded
      </div>
    )
  }

  const radius = 55
  const strokeWidth = 16
  const circumference = 2 * Math.PI * radius

  // Precompute segment offsets immutably using reduce
  const { segments } = items.reduce(
    (acc, item, idx) => {
      const count = Number(item.count) || 0
      const pct = count / total
      const strokeDasharray = `${pct * circumference} ${circumference}`
      const strokeDashoffset = -acc.offset
      const nextOffset = acc.offset + pct * circumference
      const color = DEFAULT_COLORS[idx % DEFAULT_COLORS.length]
      return {
        offset: nextOffset,
        segments: [
          ...acc.segments,
          { item, idx, strokeDasharray, strokeDashoffset, color },
        ],
      }
    },
    { offset: 0, segments: [] },
  )

  return (
    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-around', gap: 20, flexWrap: 'wrap' }}>
      {/* SVG Donut */}
      <div style={{ position: 'relative', width: 150, height: 150 }}>
        <svg viewBox="0 0 150 150" style={{ width: '100%', height: '100%', transform: 'rotate(-90deg)' }}>
          <circle
            cx="75"
            cy="75"
            r={radius}
            fill="none"
            stroke="#f1f5f9"
            strokeWidth={strokeWidth}
          />
          {segments.map(({ item, idx, strokeDasharray, strokeDashoffset, color }) => {
            const isHovered = hovered === idx

            return (
              <circle
                key={item.reason || idx}
                cx="75"
                cy="75"
                r={radius}
                fill="none"
                stroke={color}
                strokeWidth={isHovered ? strokeWidth + 4 : strokeWidth}
                strokeDasharray={strokeDasharray}
                strokeDashoffset={strokeDashoffset}
                style={{ transition: 'stroke-width 0.2s', cursor: 'pointer' }}
                onMouseEnter={() => setHovered(idx)}
                onMouseLeave={() => setHovered(null)}
              />
            )
          })}
        </svg>

        {/* Center label */}
        <div
          style={{
            position: 'absolute',
            top: '50%',
            left: '50%',
            transform: 'translate(-50%, -50%)',
            textAlign: 'center',
            pointerEvents: 'none',
          }}
        >
          <div style={{ fontSize: '1.5rem', fontWeight: 700, color: '#0f172a', lineHeight: 1 }}>
            {total}
          </div>
          <div style={{ fontSize: '0.625rem', fontWeight: 600, color: '#64748b', textTransform: 'uppercase', letterSpacing: '0.05em', marginTop: 4 }}>
            {centerLabel}
          </div>
        </div>
      </div>

      {/* Legend */}
      <div style={{ display: 'flex', flexDirection: 'column', gap: 8, minWidth: 160 }}>
        {items.map((item, idx) => {
          const color = DEFAULT_COLORS[idx % DEFAULT_COLORS.length]
          const pct = Math.round(((Number(item.count) || 0) / total) * 100)
          return (
            <div
              key={item.reason || idx}
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                fontSize: '0.8125rem',
                cursor: 'pointer',
                opacity: hovered === null || hovered === idx ? 1 : 0.4,
                transition: 'opacity 0.2s',
              }}
              onMouseEnter={() => setHovered(idx)}
              onMouseLeave={() => setHovered(null)}
            >
              <span style={{ display: 'flex', alignItems: 'center', gap: 8, color: '#334155' }}>
                <span style={{ width: 8, height: 8, borderRadius: '50%', background: color }} />
                {item.label || item.reason}
              </span>
              <span style={{ fontWeight: 600, color: '#0f172a' }}>
                {pct}% <span style={{ color: '#94a3b8', fontWeight: 400 }}>({item.count})</span>
              </span>
            </div>
          )
        })}
      </div>
    </div>
  )
}
