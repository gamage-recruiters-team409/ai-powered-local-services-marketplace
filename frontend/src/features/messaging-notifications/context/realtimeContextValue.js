import { createContext } from 'react';

export const RealtimeContext = createContext({
  globalBannerMounted: false,
});

export default RealtimeContext;
