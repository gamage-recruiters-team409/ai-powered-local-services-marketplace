import { useSearchParams } from 'react-router-dom'

import { ProviderPage } from '../../../shared/layouts/provider'
import { ProviderBookingsListView } from '../components/ProviderBookingsListView'
import { ProviderCalendarView } from '../components/ProviderCalendarView'
import { ProviderRequestsView } from '../components/ProviderRequestsView'
import { PROVIDER_VIEWS } from '../config/providerBooking'
import styles from '../booking.module.css'

function pageOf(value) {
  const page = Number.parseInt(value ?? '1', 10)
  return Number.isFinite(page) && page >= 1 ? page : 1
}

/**
 * Provider "Bookings" (sidebar item /provider/bookings): Requests (S11), My bookings (S15) and Calendar (S20)
 * as tabs, so the shared provider sidebar needs no new items. View, filter and page live in the URL.
 */
export function ProviderBookingsPage() {
  const [params, setParams] = useSearchParams()
  const view = PROVIDER_VIEWS.find((v) => v.id === params.get('view'))?.id ?? 'requests'

  const go = (next) => {
    const merged = { view, filter: params.get('filter'), page: params.get('page'), ...next }
    const search = new URLSearchParams()
    if (merged.view && merged.view !== 'requests') search.set('view', merged.view)
    if (merged.view === 'list' && merged.filter && merged.filter !== 'all') search.set('filter', merged.filter)
    if (merged.view === 'list' && merged.page && Number(merged.page) > 1) search.set('page', String(merged.page))
    setParams(search)
  }

  return (
    <ProviderPage title="Bookings" plain>
      <div className={styles.page}>
        <div className={styles.tabs} role="tablist" aria-label="Bookings views">
          {PROVIDER_VIEWS.map((v) => (
            <button
              key={v.id}
              type="button"
              role="tab"
              aria-selected={v.id === view}
              className={`${styles.tab} ${v.id === view ? styles.tabActive : ''}`}
              onClick={() => go({ view: v.id, filter: null, page: null })}
            >
              {v.label}
            </button>
          ))}
        </div>

        {view === 'requests' && <ProviderRequestsView />}
        {view === 'list' && (
          <ProviderBookingsListView
            filterId={params.get('filter') ?? 'all'}
            page={pageOf(params.get('page'))}
            onChange={(filter, page) => go({ filter, page })}
          />
        )}
        {view === 'calendar' && <ProviderCalendarView />}
      </div>
    </ProviderPage>
  )
}
