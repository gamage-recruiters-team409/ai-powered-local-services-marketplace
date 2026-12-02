import { ConnectionBanner } from '../../../shared/components/feedback';
import { useRealtimeStatus } from '../hooks/useRealtimeStatus';

/**
 * Renders the shared ConnectionBanner when the WebSocket connection is reconnecting or offline.
 */
export function RealtimeConnectionBanner() {
  const { bannerStatus } = useRealtimeStatus();
  const message = bannerStatus === 'reconnecting'
    ? 'Connection lost, reconnecting...'
    : undefined;

  return <ConnectionBanner status={bannerStatus} message={message} />;
}

export default RealtimeConnectionBanner;
