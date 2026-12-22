import {
  Alert,
  PageError,
  SkeletonCard,
  SkeletonList,
  useToast,
} from '../../../shared/components/feedback'
import { useNotificationPreferences } from '../hooks/useNotificationPreferences'
import styles from './NotificationPreferencesTab.module.css'

/**
 * Settings tab panel for NotificationsPage:
 * - "Always on" card with locked toggles for mandatory emails
 * - "Optional emails" card with toggles, Cancel and Save changes
 */
export function NotificationPreferencesTab() {
  const toast = useToast()
  const {
    loading,
    saving,
    error,
    saveError,
    lockedMessage,
    items,
    preferences,
    hasUnsavedChanges,
    togglePreference,
    cancelChanges,
    saveChanges,
    retry,
    clearLockedMessage,
    clearSaveError,
  } = useNotificationPreferences()

  if (loading) {
    return (
      <div className={styles.container} aria-busy="true">
        <SkeletonCard />
        <SkeletonList rows={4} />
      </div>
    )
  }

  if (error) {
    return (
      <PageError
        statusCode={error.status}
        title="Could not load notification settings"
        message={error.message}
        onRetry={retry}
      />
    )
  }

  const mandatoryItems = items.filter((item) => item.mandatory)
  const optionalItems = items.filter((item) => !item.mandatory)

  const handleSave = async () => {
    const result = await saveChanges()
    if (result?.ok) {
      toast.success('Notification preferences saved.')
    }
  }

  return (
    <div className={styles.container}>
      {lockedMessage && (
        <Alert
          variant="warning"
          title="Required notification"
          onClose={clearLockedMessage}
        >
          {lockedMessage}
        </Alert>
      )}

      {saveError && (
        <Alert
          variant="error"
          title="Could not save preferences"
          onClose={clearSaveError}
        >
          {saveError}
        </Alert>
      )}

      {hasUnsavedChanges && (
        <Alert variant="info" inline>
          You have unsaved changes.
        </Alert>
      )}

      <section className={styles.card} aria-labelledby="always-on-heading">
        <div className={styles.cardHeader}>
          <div>
            <h2 id="always-on-heading" className={styles.cardTitle}>
              Always on
            </h2>
            <p className={styles.cardSubtitle}>
              Essential payment, dispute, booking, and security emails are locked on and cannot be turned off.
            </p>
          </div>
          <span className={`${styles.badge} ${styles.badgeLocked}`}>Locked</span>
        </div>

        <ul className={styles.list}>
          {mandatoryItems.map((item) => (
            <li key={item.type} className={styles.row}>
              <div className={styles.rowInfo}>
                <div className={styles.rowTitleLine}>
                  <span className={styles.rowLabel}>{item.label}</span>
                  <span className={styles.defaultHint}>Required</span>
                </div>
                <p className={styles.rowDescription}>{item.description}</p>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked="true"
                aria-disabled="true"
                aria-label={`${item.label} (locked on)`}
                className={styles.switch}
                onClick={() => togglePreference(item.type)}
              >
                <span className={styles.switchThumb} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      </section>

      <section className={styles.card} aria-labelledby="optional-emails-heading">
        <div className={styles.cardHeader}>
          <div>
            <h2 id="optional-emails-heading" className={styles.cardTitle}>
              Optional emails
            </h2>
            <p className={styles.cardSubtitle}>
              Choose which reminders, review invitations, and activity emails you want delivered to your inbox.
            </p>
          </div>
          <span className={`${styles.badge} ${styles.badgeOptional}`}>Customizable</span>
        </div>

        <ul className={styles.list}>
          {optionalItems.map((item) => {
            const enabled = Boolean(preferences[item.type])
            return (
              <li key={item.type} className={styles.row}>
                <div className={styles.rowInfo}>
                  <div className={styles.rowTitleLine}>
                    <span className={styles.rowLabel}>{item.label}</span>
                    <span className={styles.defaultHint}>
                      Default: {item.defaultEnabled ? 'On' : 'Off'}
                    </span>
                  </div>
                  <p className={styles.rowDescription}>{item.description}</p>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={enabled}
                  aria-label={item.label}
                  className={styles.switch}
                  disabled={saving}
                  onClick={() => togglePreference(item.type)}
                >
                  <span className={styles.switchThumb} aria-hidden="true" />
                </button>
              </li>
            )
          })}
        </ul>

        <div className={styles.actions}>
          <button
            type="button"
            className={styles.btnSecondary}
            disabled={!hasUnsavedChanges || saving}
            onClick={cancelChanges}
          >
            Cancel
          </button>
          <button
            type="button"
            className={styles.btnPrimary}
            disabled={!hasUnsavedChanges || saving}
            onClick={handleSave}
          >
            {saving ? 'Saving...' : 'Save changes'}
          </button>
        </div>
      </section>
    </div>
  )
}

export default NotificationPreferencesTab
