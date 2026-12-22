import { useState } from 'react'

/**
 * LineChart with smooth bezier curves, filled gradient area, dual series (raised/resolved),
 * clean spaced axis labels (preventing overlap on 30-day series), interactive hover cards,
 * and responsive layout matching Figma.
 */
export function LineChart({
  series = [],
  height = 220,
  line1Color = '#ef4444', // Raised
  line2Color = '#0f766e', // Resolved
  line1Label = 'Raised',
  line2Label = 'Resolved',
}) {
  const [hoveredIndex, setHoveredIndex] = useState(null)

  if (!series || series.length === 0) {
    return (
      <div style={{ padding: '32px 0', textAlign: 'center', color: '#94a3b8' }}>
        No velocity data available
      </div>
    )
  }

  const width = 640
  const padLeft = 36
  const padRight = 24
  const padTop = 20
  const padBottom = 34

  const plotW = width - padLeft - padRight
  const plotH = height - padTop - padBottom

  const maxVal = Math.max(
    ...series.map((p) => Math.max(Number(p.raised) || 0, Number(p.resolved) || 0)),
    4,
  )

  const n = series.length
  const getX = (idx) => padLeft + (idx / Math.max(n - 1, 1)) * plotW
  const getY = (val) => padTop + plotH - ((Number(val) || 0) / maxVal) * plotH

  // Build bezier curves
  const makePath = (key) => {
    return series.reduce((acc, point, i) => {
      const x = getX(i)
      const y = getY(point[key])
      if (i === 0) return `M ${x} ${y}`
      const prevX = getX(i - 1)
      const prevY = getY(series[i - 1][key])
      const cpX1 = prevX + (x - prevX) / 2
      const cpX2 = prevX + (x - prevX) / 2
      return `${acc} C ${cpX1} ${prevY}, ${cpX2} ${y}, ${x} ${y}`
    }, '')
  }

  const path1 = makePath('raised')
  const path2 = makePath('resolved')

  // Smooth area under resolved line
  const area2 = `${path2} L ${getX(n - 1)} ${padTop + plotH} L ${getX(0)} ${padTop + plotH} Z`

  // Format or sample X-axis labels nicely: at most 5-6 ticks across 30 days
  const step = n > 14 ? Math.ceil(n / 5) : n > 7 ? 2 : 1
  const shouldShowLabel = (idx) => {
    if (idx === 0 || idx === n - 1) return true
    if (n - 1 - idx < Math.floor(step / 2)) return false
    return idx % step === 0
  }

  return (
    <div style={{ width: '100%', position: 'relative' }}>
      {/* Legend Header */}
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 20, marginBottom: 10, fontSize: '0.8125rem' }}>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569', fontWeight: 500 }}>
          <span style={{ width: 9, height: 9, borderRadius: '50%', background: line1Color }} />
          {line1Label}
        </span>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569', fontWeight: 500 }}>
          <span style={{ width: 9, height: 9, borderRadius: '50%', background: line2Color }} />
          {line2Label}
        </span>
      </div>

      <svg
        viewBox={`0 0 ${width} ${height}`}
        style={{ width: '100%', height: 'auto', overflow: 'visible' }}
      >
        <defs>
          <linearGradient id="resolvedGradient" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor={line2Color} stopOpacity="0.22" />
            <stop offset="100%" stopColor={line2Color} stopOpacity="0.01" />
          </linearGradient>
        </defs>

        {/* Horizontal grid lines */}
        {[0, 0.25, 0.5, 0.75, 1].map((pct, idx) => {
          const y = padTop + plotH * pct
          const val = Math.round(maxVal * (1 - pct))
          return (
            <g key={idx}>
              <line
                x1={padLeft}
                y1={y}
                x2={width - padRight}
                y2={y}
                stroke="#f1f5f9"
                strokeWidth="1.2"
                strokeDasharray="4 4"
              />
              <text
                x={padLeft - 8}
                y={y + 3.5}
                textAnchor="end"
                fontSize="10"
                fill="#94a3b8"
                fontWeight="500"
              >
                {val}
              </text>
            </g>
          )
        })}

        {/* Filled Area */}
        <path d={area2} fill="url(#resolvedGradient)" />

        {/* Curves */}
        <path d={path1} fill="none" stroke={line1Color} strokeWidth="2.7" strokeLinecap="round" />
        <path d={path2} fill="none" stroke={line2Color} strokeWidth="2.7" strokeLinecap="round" />

        {/* Points & Interactive Ticks */}
        {series.map((point, i) => {
          const x = getX(i)
          const y1 = getY(point.raised)
          const y2 = getY(point.resolved)
          const isHovered = hoveredIndex === i
          const showText = shouldShowLabel(i)

          // Format date cleanly e.g. "Nov 20" or "Day 1"
          let displayDate = point.date || ''
          if (displayDate.length > 10) {
            displayDate = displayDate.slice(5)
          }
          displayDate = displayDate.replace(/^([A-Za-z]{3})\s0(\d)$/, '$1 $2')

          return (
            <g key={i}>
              {/* Only show circle dots on hovered or sampled days to reduce visual clutter */}
              {(isHovered || n <= 10 || point.raised > 0) && (
                <circle
                  cx={x}
                  cy={y1}
                  r={isHovered ? 5.5 : 3.5}
                  fill="#ffffff"
                  stroke={line1Color}
                  strokeWidth="2"
                />
              )}
              {(isHovered || n <= 10 || point.resolved > 0) && (
                <circle
                  cx={x}
                  cy={y2}
                  r={isHovered ? 5.5 : 3.5}
                  fill="#ffffff"
                  stroke={line2Color}
                  strokeWidth="2"
                />
              )}

              {/* X Axis Label */}
              {showText && (
                <text
                  x={x}
                  y={height - 10}
                  textAnchor="middle"
                  fontSize="10.5"
                  fill={isHovered ? '#0f766e' : '#64748b'}
                  fontWeight={isHovered ? '700' : '500'}
                >
                  {displayDate}
                </text>
              )}

              {/* Hover guide line */}
              {isHovered && (
                <line
                  x1={x}
                  y1={padTop}
                  x2={x}
                  y2={padTop + plotH}
                  stroke="#cbd5e1"
                  strokeWidth="1.5"
                  strokeDasharray="2 2"
                />
              )}

              {/* Invisible touch/mouse target */}
              <rect
                x={x - (plotW / n) / 2}
                y={padTop}
                width={Math.max(plotW / n, 14)}
                height={plotH}
                fill="transparent"
                style={{ cursor: 'pointer' }}
                onMouseEnter={() => setHoveredIndex(i)}
                onMouseLeave={() => setHoveredIndex(null)}
              />
            </g>
          )
        })}
      </svg>

      {/* Floating Tooltip Card */}
      {hoveredIndex !== null && series[hoveredIndex] && (
        <div
          style={{
            position: 'absolute',
            top: 28,
            left: `${Math.min(Math.max((getX(hoveredIndex) / width) * 100, 15), 85).toFixed(1)}%`,
            transform: 'translateX(-50%)',
            background: '#0f172a',
            color: '#ffffff',
            padding: '8px 12px',
            borderRadius: '8px',
            fontSize: '0.8125rem',
            boxShadow: '0 10px 15px -3px rgba(0,0,0,0.2)',
            pointerEvents: 'none',
            zIndex: 10,
            whiteSpace: 'nowrap',
          }}
        >
          <div style={{ fontWeight: 700, marginBottom: 4, color: '#e2e8f0', fontSize: '0.75rem' }}>
            {series[hoveredIndex].date}
          </div>
          <div style={{ display: 'flex', gap: 14 }}>
            <span style={{ color: '#f87171', fontWeight: 600 }}>
              Raised: {series[hoveredIndex].raised}
            </span>
            <span style={{ color: '#2dd4bf', fontWeight: 600 }}>
              Resolved: {series[hoveredIndex].resolved}
            </span>
          </div>
        </div>
      )}
    </div>
  )
}
