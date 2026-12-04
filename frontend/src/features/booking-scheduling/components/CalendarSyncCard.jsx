import { useEffect, useState } from 'react'

import { Alert, Skeleton, useToast } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { googleCalendarLink } from '../config/scheduling'
import { isRequestCancelled } from '../services/bookingApi'
import {
  createCalendarSubscription,
  downloadCalendarFile,
  getCalendarSubscription,
  revokeCalendarSubscription,
} from '../services/schedulingApi'
import { formatShortDateTime } from '../utils/format'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'

function saveFile(blob, name) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  URL.revokeObjectURL(url)
}

/**
 * Calendar sync (Google Calendar): a private feed link of the viewer's bookings. Google adds it by URL and keeps it
 * up to date on its own. The link is shown only right after it is created or reset (the server stores a hash);
 * resetting makes the old link stop working. "Download .ics" is a one-off copy for any calendar app.
 */
export function CalendarSyncCard() {
  const toast = useToast()
  const [state, setState] = useState({ status: 'loading', subscription: null })
  const [link, setLink] = useState(null)
  const [busy, setBusy] = useState(null)
  const [error, setError] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    getCalendarSubscription(controller.signal)
      .then((subscription) => {
        if (!controller.signal.aborted) setState({ status: 'ready', subscription })
      })
      .catch((err) => {
        if (!controller.signal.aborted && !isRequestCancelled(err)) setState({ status: 'error', subscription: null })
      })
    return () => controller.abort()
  }, [])

  const run = async (action, fn) => {
    setBusy(action)
    setError(null)
    try {
      await fn()
    } catch {
      setError('Something went wrong. Please try again.')
    } finally {
      setBusy(null)
    }
  }

  const connect = () =>
    run('connect', async () => {
      const subscription = await createCalendarSubscription()
      setState({ status: 'ready', subscription })
      setLink(subscription)
    })

  const disconnect = () =>
    run('disconnect', async () => {
      await revokeCalendarSubscription()
      setState({ status: 'ready', subscription: { active: false } })
      setLink(null)
      toast.success('Calendar link turned off. Calendars using it stop updating.')
    })

  const download = () =>
    run('download', async () => {
      const blob = await downloadCalendarFile()
      saveFile(blob, 'my-bookings.ics')
    })

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(link.url)
      toast.success('Link copied.')
    } catch {
      setError('The link could not be copied. Select it and copy it by hand.')
    }
  }

  if (state.status === 'loading') {
    return (
      <section className={styles.card} aria-label="Calendar sync" aria-busy="true">
        <Skeleton height={72} />
      </section>
    )
  }

  const active = Boolean(state.subscription?.active)
  return (
    <section className={styles.card} aria-labelledby="bk-sync-title">
      <h2 id="bk-sync-title" className={styles.cardTitle}>
        <BookingIcon name="calendar" size={20} /> Sync with Google Calendar
      </h2>

      {state.status === 'error' && <Alert variant="error">Calendar sync could not be loaded. Refresh the page to try again.</Alert>}

      {state.status === 'ready' && (
        <div className={styles.stack}>
          {link?.webcalUrl ? (
            <>
              <p className={styles.muted} style={{ margin: 0 }}>
                Your private link is ready. Add it to Google Calendar – new bookings and changes appear there
                automatically. Keep this link private; anyone with it can see your booking times.
              </p>
              <p className={styles.syncLink} aria-label="Private calendar link">
                {link.url}
              </p>
              <div className={styles.actions} style={{ justifyContent: 'flex-start' }}>
                <a
                  className={`shared-btn shared-btn--primary shared-btn--medium`}
                  href={googleCalendarLink(link.webcalUrl)}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  Add to Google Calendar
                </a>
                <Button variant="outline" onClick={copy}>
                  Copy link
                </Button>
              </div>
            </>
          ) : active ? (
            <p className={styles.muted} style={{ margin: 0 }}>
              Calendar feed enabled. Add your private link to Google Calendar to receive booking updates.
              {state.subscription.lastUsedAt
                ? ` The feed was last read by a calendar app on ${formatShortDateTime(state.subscription.lastUsedAt)}.`
                : ' No calendar app has read the feed yet.'}{' '}
              Lost the link? Get a new one – the old one stops working.
            </p>
          ) : (
            <p className={styles.muted} style={{ margin: 0 }}>
              See your bookings in Google Calendar. We create a private link that Google Calendar keeps up to date.
            </p>
          )}

          {error && <Alert variant="error">{error}</Alert>}

          <div className={styles.syncRow}>
            <div className={styles.actions} style={{ justifyContent: 'flex-start' }}>
              {!active && (
                <Button onClick={connect} loading={busy === 'connect'} disabled={Boolean(busy)}>
                  Connect Google Calendar
                </Button>
              )}
              {active && !link && (
                <Button variant="outline" onClick={connect} loading={busy === 'connect'} disabled={Boolean(busy)}>
                  Get a new link
                </Button>
              )}
              {active && (
                <Button
                  variant="outline"
                  className={styles.dangerOutline}
                  onClick={disconnect}
                  loading={busy === 'disconnect'}
                  disabled={Boolean(busy)}
                >
                  Turn off sync
                </Button>
              )}
            </div>
            <button type="button" className={styles.linkButton} onClick={download} disabled={Boolean(busy)}>
              Download .ics file
            </button>
          </div>
        </div>
      )}
    </section>
  )
}
