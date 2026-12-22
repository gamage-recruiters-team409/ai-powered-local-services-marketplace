import { useSearchParams } from 'react-router-dom'

import { ProviderPage } from '../../../shared/layouts/provider'
import { BlockedDatesPanel } from '../components/BlockedDatesPanel'
import { WeeklyHoursEditor } from '../components/WeeklyHoursEditor'
import styles from '../booking.module.css'

const TABS = [
  { id: 'weekly', label: 'Weekly hours' },
  { id: 'blocked', label: 'Blocked dates' },
]

/** Availability (sidebar item /provider/availability): Weekly hours (S13) and Blocked dates (S14). */
export function ProviderAvailabilityPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') === 'blocked' ? 'blocked' : 'weekly'

  return (
    <ProviderPage title="Availability" plain>
      <div className={styles.page}>
        <div className={styles.tabs} role="tablist" aria-label="Availability">
          {TABS.map((t) => (
            <button
              key={t.id}
              type="button"
              role="tab"
              aria-selected={t.id === tab}
              className={`${styles.tab} ${t.id === tab ? styles.tabActive : ''}`}
              onClick={() => setParams(t.id === 'weekly' ? {} : { tab: t.id })}
            >
              {t.label}
            </button>
          ))}
        </div>
        {tab === 'weekly' ? <WeeklyHoursEditor /> : <BlockedDatesPanel />}
      </div>
    </ProviderPage>
  )
}
