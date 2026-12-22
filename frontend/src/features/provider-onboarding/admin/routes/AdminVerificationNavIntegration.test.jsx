import { describe, expect, it } from 'vitest'
import { ADMIN_NAV_ENTRIES } from '../../../disputes-admin/config/adminNavConfig'

describe('WP02 authorized Admin navigation integration', () => {
  it('connects the existing Provider verification sidebar entry as nested routes', () => {
    const entries = ADMIN_NAV_ENTRIES.filter((entry) =>
      entry.id === 'admin.provider-verification')

    expect(entries).toHaveLength(1)
    expect(entries[0].path).toBe('provider-verification')
    expect(entries[0].nested).toBe(true)
    expect(entries[0].page).toBeTruthy()
  })
})
