import { useState } from 'react'

/**
 * LineChart with smooth bezier curves, filled area, dual series (raised/resolved),
 * legend, grid lines, hover tooltips, and responsive layout.
 */
export function LineChart({
  series = [],
  height = 200,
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

  const width = 500
  const padLeft = 40
  const padRight = 20
  const padTop = 20
  const padBottom = 30

  const plotW = width - padLeft - padRight
  const plotH = height - padTop - padBottom

  const maxVal = Math.max(
    ...series.map((p) => Math.max(Number(p.raised) || 0, Number(p.resolved) || 0)),
    5,
  )

  const getX = (idx) => padLeft + (idx / Math.max(series.length - 1, 1)) * plotW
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

  // Area under resolved
  const area2 = `${path2} L ${getX(series.length - 1)} ${padTop + plotH} L ${getX(0)} ${padTop + plotH} Z`

  return (
    <div style={{ width: '100%', position: 'relative' }}>
      {/* Legend */}
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 16, marginBottom: 8, fontSize: '0.75rem' }}>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569' }}>
          <span style={{ width: 8, height: 8, borderRadius: '50%', background: line1Color }} />
          {line1Label}
        </span>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569' }}>
          <span style={{ width: 8, height: 8, borderRadius: '50%', background: line2Color }} />
          {line2Label}
        </span>
      </div>

      <svg
        viewBox={`0 0 ${width} ${height}`}
        style={{ width: '100%', height: 'auto', overflow: 'visible' }}
      >
        <defs>
          <linearGradient id="resolvedGradient" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor={line2Color} stopOpacity="0.25" />
            <stop offset="100%" stopColor={line2Color} stopOpacity="0.0" />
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
                strokeDasharray="4 4"
              />
              <text
                x={padLeft - 8}
                y={y + 3}
                textAnchor="end"
                fontSize="10"
                fill="#94a3b8"
              >
                {val}
              </text>
            </g>
          )
        })}

        {/* Filled area */}
        <path d={area2} fill="url(#resolvedGradient)" />

        {/* Lines */}
        <path d={path1} fill="none" stroke={line1Color} strokeWidth="2.5" />
        <path d={path2} fill="none" stroke={line2Color} strokeWidth="2.5" />

        {/* Data points + hover targets */}
        {series.map((point, i) => {
          const x = getX(i)
          const y1 = getY(point.raised)
          const y2 = getY(point.resolved)
          const isHovered = hoveredIndex === i

          return (
            <g key={i}>
              <circle cx={x} cy={y1} r={isHovered ? 5 : 3.5} fill="#ffffff" stroke={line1Color} strokeWidth="2" />
              <circle cx={x} cy={y2} r={isHovered ? 5 : 3.5} fill="#ffffff" stroke={line2Color} strokeWidth="2" />

              {/* X Axis Label */}
              <text
                x={x}
                y={height - 8}
                textAnchor="middle"
                fontSize="10"
                fill="#64748b"
              >
                {point.date}
              </text>

              {/* Interactive target */}
              <rect
                x={x - 15}
                y={padTop}
                width="30"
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

      {/* Tooltip */}
      {hoveredIndex !== null && series[hoveredIndex] && (
        <div
          style={{
            position: 'absolute',
            top: 24,
            left: `${((getX(hoveredIndex) / width) * 100).toFixed(1)}%`,
            transform: 'translateX(-50%)',
            background: '#1e293b',
            color: '#ffffff',
            padding: '6px 10px',
            borderRadius: '6px',
            fontSize: '0.75rem',
            boxShadow: '0 4px 6px -1px rgba(0,0,0,0.1)',
            pointerEvents: 'none',
            zIndex: 10,
            whiteSpace: 'nowrap',
          }}
        >
          <div style={{ fontWeight: 600, marginBottom: 2 }}>{series[hoveredIndex].date}</div>
          <div style={{ color: '#fca5a5' }}>Raised: {series[hoveredIndex].raised}</div>
          <div style={{ color: '#5eead4' }}>Resolved: {series[hoveredIndex].resolved}</div>
        </div>
      )}
    </div>
  )
}
