import { WifiOffIcon } from './icons.jsx'
import Spinner from './Spinner.jsx'
import Alert from './Alert.jsx'
import './feedback.css'

/**
 * Connection banner for chat and notifications.
 * status: 'online' (renders nothing) | 'reconnecting' | 'offline' | 'degraded'
 */
export default function ConnectionBanner({ status = 'online', message, onRetry }) {
  if (status === 'online') return null

  if (status === 'reconnecting') {
    return (
      <div className="fb-banner" role="status">
        <Spinner size={16} label="" />
        <span>{message ?? 'Connection lost. Trying to reconnect...'}</span>
      </div>
    )
  }

  if (status === 'degraded') {
    return (
      <div className="fb-banner fb-banner-offline" role="status">
        <WifiOffIcon />
        <span>{message ?? 'Real-time updates are paused. REST polling is still active.'}</span>
        {typeof onRetry === 'function' && (
          <button type="button" className="fb-banner-retry" onClick={onRetry}>
            Retry connection
          </button>
        )}
      </div>
    )
  }

  return (
    <div className="fb-banner fb-banner-offline" role="alert">
      <WifiOffIcon />
      <span>{message ?? 'You are offline. Check your internet connection.'}</span>
    </div>
  )
}

/** "Session expired" message with a log-in action (C8). */
export function SessionExpiredNotice({ onLogin }) {
  return (
    <Alert
      variant="warning"
      title="Your session has expired"
      action={{ label: 'Log in again', onClick: onLogin }}
    >
      For your security you were signed out. Please log in again to continue.
    </Alert>
  )
}
