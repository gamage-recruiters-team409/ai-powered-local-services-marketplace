import { describe, expect, it } from 'vitest'
import { formFromProfile, validateProfile } from './providerProfileForm'

const districts = ['Colombo', 'Gampaha']

function validForm() {
  return {
    providerType: 'INDIVIDUAL',
    displayName: 'Hiba Services',
    bio: 'Local services',
    experienceYears: '2',
    categoryIds: ['category-1'],
    serviceAreaDistricts: ['Colombo'],
  }
}

describe('WP02 onboarding required identity fields', () => {
  it('requires an explicit provider-type selection for a new profile', () => {
    expect(formFromProfile(null).providerType).toBe('')
    const errors = validateProfile({ ...validForm(), providerType: '' }, districts, true)
    expect(errors.providerType).toBe('Select a provider type.')
  })

  it('rejects blank or whitespace-only display names', () => {
    expect(validateProfile({ ...validForm(), displayName: '   ' }, districts, true).displayName)
      .toBe('Enter your display name.')
  })

  it('does not require primary district or city on new profiles', () => {
    const errors = validateProfile(validForm(), districts, true)
    expect(errors.district).toBeUndefined()
    expect(errors.city).toBeUndefined()
    expect(errors.providerType).toBeUndefined()
    expect(errors.displayName).toBeUndefined()
  })

  it('still requires a valid service-area selection', () => {
    const errors = validateProfile({ ...validForm(), serviceAreaDistricts: [] }, districts, true)
    expect(errors.serviceAreaDistricts).toBe('Select at least one service-area district.')
  })
})
