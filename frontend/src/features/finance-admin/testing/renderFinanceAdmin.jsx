import { render } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { ToastProvider } from '../../../shared/components/feedback'
import { AreaAccessContext } from '../../disputes-admin/access/accessContexts'

export function renderFinancePage(Page, { path = '/', canEdit = true, area = 'FINANCE_ADMIN' } = {}) {
  const access = {
    area,
    mode: canEdit ? 'edit' : 'view',
    canEdit,
    isViewOnly: !canEdit,
  }

  const router = createMemoryRouter(
    [
      {
        path: '*',
        element: (
          <AreaAccessContext.Provider value={access}>
            <ToastProvider>
              <Page />
            </ToastProvider>
          </AreaAccessContext.Provider>
        ),
      },
    ],
    { initialEntries: [path] },
  )

  render(<RouterProvider router={router} />)
  return router
}
