import { useContext, useSyncExternalStore } from 'react';

import { RealtimeContext } from '../context/realtimeContextValue';
import { getRealtimeSnapshot, subscribeStatus } from '../services/realtimeClient';

export function useRealtimeStatus() {
  const snapshot = useSyncExternalStore(subscribeStatus, getRealtimeSnapshot, getRealtimeSnapshot);
  const { globalBannerMounted } = useContext(RealtimeContext);

  return {
    ...snapshot,
    globalBannerMounted,
  };
}

export default useRealtimeStatus;
