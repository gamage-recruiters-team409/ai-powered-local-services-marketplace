import { ConnectionBanner } from '../../../shared/components/feedback';
import { useRealtimeStatus } from '../hooks/useRealtimeStatus';
import { retryConnection } from '../services/realtimeClient';

/**
 * Renders the shared ConnectionBanner when the WebSocket connection is reconnecting or offline.
 */
export function RealtimeConnectionBanner() {
  const { bannerStatus } = useRealtimeStatus();
  const message = bannerStatus === 'reconnecting'
    ? 'Connection lost, reconnecting...'
    : bannerStatus === 'degraded'
      ? 'Real-time updates are paused. REST polling is still active.'
    : undefined;

  return <ConnectionBanner status={bannerStatus} message={message} onRetry={retryConnection} />;
}

export default RealtimeConnectionBanner;
