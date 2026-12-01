export function BarChart({
  data = [], // [{ label, value1, value2, display1, display2 }]
  height = 220,
  bar1Color = '#0f766e',
  bar2Color = '#a7f3d0',
  label1 = 'GMV ($)',
  label2 = 'Bookings Volume',
}) {
  if (!data || data.length === 0) {
    return (
      <div style={{ padding: '32px 0', textAlign: 'center', color: '#94a3b8', fontSize: '0.875rem' }}>
        No bar chart data available
      </div>
    )
  }

  const maxVal = Math.max(
    ...data.map((d) => Math.max(Number(d.value1) || 0, Number(d.value2) || 0)),
    10,
  )

  return (
    <div style={{ width: '100%' }}>
      {/* Legend */}
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 16, marginBottom: 12, fontSize: '0.75rem' }}>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569' }}>
          <span style={{ width: 10, height: 10, borderRadius: 2, background: bar1Color }} />
          {label1}
        </span>
        {label2 && (
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569' }}>
            <span style={{ width: 10, height: 10, borderRadius: 2, background: bar2Color }} />
            {label2}
          </span>
        )}
      </div>

      {/* Chart container */}
      <div
        style={{
          display: 'flex',
          alignItems: 'flex-end',
          justifyContent: 'space-around',
          height,
          borderBottom: '1px solid #e2e8f0',
          paddingBottom: 8,
          gap: 12,
        }}
      >
        {data.map((item, idx) => {
          const h1 = Math.max(Math.round(((Number(item.value1) || 0) / maxVal) * (height - 40)), 4)
          const h2 = item.value2 !== undefined
            ? Math.max(Math.round(((Number(item.value2) || 0) / maxVal) * (height - 40)), 4)
            : 0

          return (
            <div
              key={item.label || idx}
              style={{
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                flex: 1,
                maxWidth: 80,
                height: '100%',
                justifyContent: 'flex-end',
              }}
              title={`${item.label}: ${item.display1 ?? item.value1}${item.value2 ? ` / ${item.display2 ?? item.value2}` : ''}`}
            >
              <div style={{ display: 'flex', alignItems: 'flex-end', gap: 4, height: '100%' }}>
                <div
                  style={{
                    width: 20,
                    height: h1,
                    background: bar1Color,
                    borderRadius: '4px 4px 0 0',
                    transition: 'height 0.4s ease',
                  }}
                />
                {item.value2 !== undefined && (
                  <div
                    style={{
                      width: 20,
                      height: h2,
                      background: bar2Color,
                      borderRadius: '4px 4px 0 0',
                      transition: 'height 0.4s ease',
                    }}
                  />
                )}
              </div>
              <span
                style={{
                  fontSize: '0.6875rem',
                  color: '#64748b',
                  marginTop: 8,
                  textAlign: 'center',
                  whiteSpace: 'nowrap',
                  overflow: 'hidden',
                  textOverflow: 'ellipsis',
                  maxWidth: '100%',
                }}
              >
                {item.label}
              </span>
            </div>
          )
        })}
      </div>
    </div>
  )
}
