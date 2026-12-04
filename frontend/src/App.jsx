import { RouterProvider } from 'react-router-dom'

import { AuthProvider } from './features/auth'
import { RealtimeProvider } from './features/messaging-notifications/context/RealtimeContext'
import { ToastProvider } from './shared/components/feedback'
import { router } from './routes/router'

function App() {
  return (
    <AuthProvider>
      <ToastProvider>
        <RealtimeProvider>
          <RouterProvider router={router} />
        </RealtimeProvider>
      </ToastProvider>
    </AuthProvider>
  )
}

export default App
