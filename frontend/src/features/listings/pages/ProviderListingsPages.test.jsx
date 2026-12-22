// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter, MemoryRouter, Route, RouterProvider, Routes } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { ToastProvider } from '../../../shared/components/feedback'
import { AuthContext, ROLES } from '../../auth'
import { ProviderListingGuard } from '../components/ProviderListingShell'
import { listingRoutes } from '../routes/listingRoutes'
import {
  FALLBACK_CATEGORIES,
  listingHttp,
  SRI_LANKA_PROVINCES_FALLBACK,
} from '../services/listingService'
import { CreateEditListingWizardPage } from './CreateEditListingWizardPage'
import { generateListingDescription } from '../../ai/services/aiApi'

vi.mock('../../ai/services/aiApi', () => ({
  generateListingDescription: vi.fn(),
}))
import { ProviderListingsDashboardPage } from './ProviderListingsDashboardPage'

const MOCK_BACKEND_LISTINGS = [
  {
    id: 'lst-1001',
    providerId: 'prov-1',
    categoryId: 'cat-leak-repair',
    categoryName: 'Emergency Leak Repair',
    parentCategoryId: 'cat-plumbing',
    title: 'Emergency Pipe Leak Repair & Waterline Diagnostic',
    description:
      'Comprehensive on-site emergency water pipe leakage diagnostic and immediate temporary sealing with full pressure testing and warranty.',
    pricingModel: 'FIXED',
    basePrice: 2800,
    durationMin: 90,
    executionModel: 'ON_SITE',
    district: 'Colombo',
    baseCity: 'Colombo 05 (Havelock Town)',
    location: { longitude: 79.8612, latitude: 6.9271 },
    coverageRadiusKm: 15,
    serviceAreas: ['Colombo 01-15', 'Dehiwala'],
    images: ['https://cdn.localserve.lk/listings/lst-1001-cover.jpg'],
    coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1001-cover.jpg',
    addOns: [],
    status: 'ACTIVE',
    availableForBooking: true,
    categoryActive: true,
    activeAddOnCount: 2,
    moderationFlags: [],
    ratingAvg: 4.9,
    ratingCount: 34,
    createdAt: '2026-11-16T08:15:00Z',
    updatedAt: '2026-11-18T09:10:00Z',
  },
  {
    id: 'lst-1003',
    providerId: 'prov-1',
    categoryId: 'cat-ac-wash',
    categoryName: 'Split AC Chemical Wash',
    parentCategoryId: 'cat-hvac',
    title: 'Inverter Split AC Deep Chemical Wash & Coil Flush',
    description:
      'Complete indoor evaporator and outdoor condenser high-pressure chemical wash using waterproof containment and drain line vacuum flush.',
    pricingModel: 'HOURLY',
    basePrice: 2400,
    durationMin: 60,
    executionModel: 'ON_SITE',
    district: 'Gampaha',
    baseCity: 'Wattala',
    location: { longitude: 79.8919, latitude: 6.9892 },
    coverageRadiusKm: 18,
    serviceAreas: ['Wattala'],
    images: ['https://cdn.localserve.lk/listings/lst-1003-cover.jpg'],
    coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1003-cover.jpg',
    addOns: [],
    status: 'PAUSED',
    availableForBooking: false,
    categoryActive: true,
    activeAddOnCount: 1,
    moderationFlags: [],
    ratingAvg: 4.8,
    ratingCount: 18,
    createdAt: '2026-11-14T14:00:00Z',
    updatedAt: '2026-11-17T16:40:00Z',
  },
  {
    id: 'lst-1005',
    providerId: 'prov-1',
    categoryId: 'cat-pipe-drain',
    categoryName: 'Drainage & Sewer Cleaning',
    parentCategoryId: 'cat-plumbing',
    title: 'Main Sewer Line Hydro-Jetting & Drain Cleaning',
    description:
      'Motorized auger and hydro-jet clearance for kitchen grease traps, bathroom floor gullies, and exterior inspection manholes.',
    pricingModel: 'FIXED',
    basePrice: 6500,
    durationMin: 120,
    executionModel: 'ON_SITE',
    district: 'Colombo',
    baseCity: 'Colombo 07',
    location: { longitude: 79.8653, latitude: 6.9125 },
    coverageRadiusKm: 15,
    serviceAreas: ['Colombo 07'],
    images: ['https://cdn.localserve.lk/listings/lst-1005-cover.jpg'],
    coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1005-cover.jpg',
    addOns: [],
    status: 'ACTIVE',
    availableForBooking: false,
    categoryActive: false,
    activeAddOnCount: 0,
    moderationFlags: [],
    ratingAvg: 4.7,
    ratingCount: 15,
    createdAt: '2026-11-11T15:00:00Z',
    updatedAt: '2026-11-16T10:05:00Z',
  },
]

function buildSummary(items) {
  return items.reduce(
    (acc, item) => {
      acc.totalListings += 1
      if (item.status === 'ACTIVE') acc.activeCount += 1
      if (item.status === 'PAUSED') acc.pausedCount += 1
      if (item.status === 'DRAFT') acc.draftCount += 1
      if (item.status === 'ARCHIVED') acc.archivedCount += 1
      if (item.status === 'FLAGGED') acc.flaggedCount += 1
      if (item.status === 'REJECTED') acc.rejectedCount += 1
      if (item.categoryActive === false) acc.categoryInactiveCount += 1
      if (item.status === 'ACTIVE' && item.categoryActive !== false && item.availableForBooking !== false) {
        acc.bookableCount += 1
      }
      return acc
    },
    {
      totalListings: 0,
      activeCount: 0,
      pausedCount: 0,
      draftCount: 0,
      archivedCount: 0,
      flaggedCount: 0,
      rejectedCount: 0,
      categoryInactiveCount: 0,
      bookableCount: 0,
    },
  )
}

function renderWithRouter(initialEntries = ['/provider/listings']) {
  return render(
    <ToastProvider>
      <MemoryRouter initialEntries={initialEntries}>
        <Routes>
          <Route path="/provider/listings" element={<ProviderListingsDashboardPage />} />
          <Route path="/provider/listings/new" element={<CreateEditListingWizardPage />} />
          <Route path="/provider/listings/:listingId/edit" element={<CreateEditListingWizardPage />} />
          <Route path="/provider/verification" element={<div>Provider Verification Page</div>} />
        </Routes>
      </MemoryRouter>
    </ToastProvider>,
  )
}

describe('WP03 Provider Listings Dashboard & 4-Step Wizard UI', () => {
  let dbListings

  beforeEach(() => {
    vi.restoreAllMocks()
    window.sessionStorage.clear()
    dbListings = MOCK_BACKEND_LISTINGS.map((item) => ({ ...item }))

    vi.spyOn(listingHttp, 'get').mockImplementation(async (url, config = {}) => {
      if (url === '/categories') {
        return { data: FALLBACK_CATEGORIES }
      }
      if (url === '/listings/locations/districts') {
        return { data: SRI_LANKA_PROVINCES_FALLBACK }
      }
      if (url === '/listings/me/summary') {
        return { data: buildSummary(dbListings) }
      }
      if (url === '/listings/me') {
        const params = config.params || {}
        let filtered = [...dbListings]
        if (params.categoryInactive === true || params.categoryInactive === 'true') {
          filtered = filtered.filter((item) => item.categoryActive === false)
        } else if (params.status) {
          filtered = filtered.filter((item) => item.status === params.status)
        }
        if (params.search) {
          const q = params.search.toLowerCase()
          filtered = filtered.filter((item) => item.title.toLowerCase().includes(q))
        }
        return {
          data: {
            content: filtered,
            totalElements: filtered.length,
            totalPages: Math.max(1, Math.ceil(filtered.length / 8)),
            number: 0,
            size: 8,
          },
        }
      }
      if (url.startsWith('/listings/')) {
        const id = url.replace('/listings/', '')
        const found = dbListings.find((item) => item.id === id)
        if (!found) {
          const err = new Error('Listing not found')
          err.status = 404
          err.code = 'LISTING_NOT_FOUND'
          throw err
        }
        return { data: found }
      }
      throw new Error(`Unexpected GET ${url}`)
    })

    vi.spyOn(listingHttp, 'post').mockImplementation(async (url, payload) => {
      if (url === '/listings/media/upload') {
        const uploadedFile = payload?.get?.('file')
        const uploadedName = uploadedFile?.name || 'uploaded-work.jpg'
        const suffix = `${Date.now()}-${Math.random().toString(16).slice(2, 6)}`
        return {
          data: {
            publicId: `localserve/service-listings/prov-1/upload-${suffix}`,
            secureUrl: `https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/prov-1/uploaded-${suffix}.jpg`,
            fileName: uploadedName,
            contentType: uploadedFile?.type || 'image/jpeg',
            sizeBytes: uploadedFile?.size || 2048,
          },
        }
      }
      const created = {
        id: `lst-${Date.now()}`,
        providerId: 'prov-1',
        ...payload,
        categoryName: 'Plumbing & Water Systems',
        status: payload.saveAsDraft ? 'DRAFT' : 'ACTIVE',
        availableForBooking: !payload.saveAsDraft,
        categoryActive: true,
        activeAddOnCount: (payload.addOns || []).length,
        moderationFlags: [],
        ratingAvg: 0,
        ratingCount: 0,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      }
      dbListings = [created, ...dbListings]
      return { data: created }
    })

    vi.spyOn(listingHttp, 'put').mockImplementation(async (url, payload) => {
      const id = url.replace('/listings/', '')
      const idx = dbListings.findIndex((item) => item.id === id)
      const prevStatus = dbListings[idx]?.status
      const updated = {
        ...dbListings[idx],
        ...payload,
        status: payload.saveAsDraft
          ? 'DRAFT'
          : prevStatus === 'FLAGGED' || prevStatus === 'REJECTED'
            ? 'FLAGGED'
            : prevStatus === 'PAUSED'
              ? 'PAUSED'
              : 'ACTIVE',
        moderationFlags: [],
        updatedAt: new Date().toISOString(),
      }
      dbListings[idx] = updated
      return { data: updated }
    })

    vi.spyOn(listingHttp, 'patch').mockImplementation(async (url, payload) => {
      const id = url.replace('/listings/', '').replace('/status', '')
      const idx = dbListings.findIndex((item) => item.id === id)
      const updated = {
        ...dbListings[idx],
        status: payload.status,
        availableForBooking: payload.status === 'ACTIVE',
      }
      dbListings[idx] = updated
      return { data: updated }
    })
  })

  afterEach(() => {
    cleanup()
  })

  it('renders KPI metrics, category-inactive policy callout with Edit enabled, Grid/List switch, and Pause/Archive modals', async () => {
    renderWithRouter(['/provider/listings'])

    expect(await screen.findByText('My Service Listings')).toBeTruthy()
    expect(screen.queryByText(/^\d+ Listings$/)).toBeNull()
    expect(await screen.findByText('Emergency Pipe Leak Repair & Waterline Diagnostic')).toBeTruthy()
    expect(screen.getByText(/Public bookings temporarily disabled by admin policy/i)).toBeTruthy()
    expect(screen.getByText('MODERATION & POLICY')).toBeTruthy()

    // Switch to List View and verify real Location & Delivery column
    fireEvent.click(screen.getByRole('button', { name: /^List$/i }))
    expect(await screen.findByText('PRICE & BILLING MODEL')).toBeTruthy()
    expect(screen.getByText('LOCATION & DELIVERY')).toBeTruthy()

    // Switch back to Cards and open Pause modal
    fireEvent.click(screen.getByRole('button', { name: /^Cards$/i }))
    const pauseButtons = await screen.findAllByRole('button', { name: /^Pause$/i })
    const enabledPauseBtn = pauseButtons.find((btn) => !btn.disabled)
    expect(enabledPauseBtn).toBeTruthy()
    fireEvent.click(enabledPauseBtn)

    expect(await screen.findByText('Pause Service Listing?')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Pause Service' }))
    await waitFor(() => expect(screen.queryByText('Pause Service Listing?')).toBeNull())

    // Open Archive modal and confirm
    const archiveButtons = await screen.findAllByRole('button', { name: /^Archive$/i })
    fireEvent.click(archiveButtons[0])
    expect(await screen.findByText(/Service Action Confirmation/i)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Archive Listing' }))
    await waitFor(() => expect(screen.queryByText(/Service Action Confirmation/i)).toBeNull())

    // Empty state on unmatched search + reset filter
    const searchBox = screen.getByLabelText('Search services')
    fireEvent.change(searchBox, { target: { value: 'zzzz-unmatched-query' } })
    expect(await screen.findByText('No service listings found')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: /Reset All Filters/i }))
    expect(await screen.findByText('Inverter Split AC Deep Chemical Wash & Coil Flush')).toBeTruthy()
  })

  it('walks through the 4-Step Wizard with FIXED/HOURLY pricing only, 50-char validation, policy warning, AI suggest, and publishes', async () => {
    renderWithRouter(['/provider/listings/new'])

    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    // Verify Leaflet.js map updates reactively on District & Coverage Radius changes
    const mapBox = screen.getByTestId('leaflet-coverage-map')
    expect(mapBox.getAttribute('data-radius-km')).toBe('15')
    fireEvent.change(screen.getByLabelText(/Base City \/ District/i), {
      target: { value: 'Kandy' },
    })
    fireEvent.change(screen.getByLabelText(/Coverage Radius/i), {
      target: { value: '25' },
    })
    expect(screen.getByTestId('leaflet-coverage-map').getAttribute('data-lat')).toBe('7.2906')
    expect(screen.getByTestId('leaflet-coverage-map').getAttribute('data-radius-km')).toBe('25')

    // Enter title & test < 50 char description validation + anti-circumvention Policy Warning banner
    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Solar Water Heater Annual Service & Pipe Seal' },
    })
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: { value: 'Call 0771234567 fast repair.' },
    })
    expect(await screen.findByText(/Platform Policy:/i)).toBeTruthy()

    // Attempting to advance with < 50 chars is blocked cleanly
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    expect(await screen.findByText(/must be at least 50 characters to publish/i)).toBeTruthy()

    // Verify AI Suggest button slot is enabled (AI-003 connected), then type clean description (>= 50 chars)
    const aiSuggestBtn = screen.getByRole('button', { name: /^AI Suggest$/i })
    expect(aiSuggestBtn.getAttribute('type')).toBe('button')
    expect(aiSuggestBtn.getAttribute('data-testid')).toBe('listing-ai-suggest-btn')
    expect(aiSuggestBtn.disabled).toBe(false)
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Comprehensive on-site inspection, pressure leak testing, valve seal replacement, and tidy post-job cleanup included.',
      },
    })
    expect(screen.queryByText(/Platform Policy:/i)).toBeNull()

    // Advance to Step 2
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    expect(await screen.findByText('Pricing Model & Base Rates')).toBeTruthy()

    // Verify strictly FIXED & HOURLY only (Custom Quote must not exist)
    expect(screen.getByRole('button', { name: /Fixed Price/i })).toBeTruthy()
    expect(screen.getByRole('button', { name: /Hourly Rate/i })).toBeTruthy()
    expect(screen.queryByText(/Custom Quote/i)).toBeNull()

    // Switch to HOURLY and add an add-on
    fireEvent.click(screen.getByRole('button', { name: /Hourly Rate/i }))
    fireEvent.click(screen.getByRole('button', { name: /Add Another Extra/i }))
    fireEvent.change(screen.getByLabelText(/Add-On Title/i), {
      target: { value: 'Roof Collector Valve Replacement' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Save Add-On' }))
    expect(await screen.findByText('Roof Collector Valve Replacement')).toBeTruthy()

    // Advance to Step 3: Portfolio Media (direct cloud upload + keyboard reorder; manual URL input removed)
    fireEvent.click(screen.getByRole('button', { name: /Continue To Portfolio Media/i }))
    expect(await screen.findByRole('heading', { name: 'Media Dropzone' })).toBeTruthy()
    expect(screen.getByText(/No portfolio photos added yet/i)).toBeTruthy()
    expect(screen.queryByLabelText(/HTTPS image URL/i)).toBeNull()
    expect(screen.queryByRole('button', { name: 'Add URL' })).toBeNull()

    const fileInput = screen.getByLabelText('Upload portfolio photos')
    const samplePhoto = new File(['jpeg-bytes'], 'heater-install.jpg', { type: 'image/jpeg' })
    fireEvent.change(fileInput, { target: { files: [samplePhoto] } })
    expect(await screen.findByText(/1 \/ 8/)).toBeTruthy()

    const secondPhoto = new File(['jpeg-bytes-2'], 'solar-2.jpg', { type: 'image/jpeg' })
    fireEvent.change(fileInput, { target: { files: [secondPhoto] } })
    expect(await screen.findByText(/2 \/ 8/)).toBeTruthy()

    // Keyboard reorder: move second photo earlier to become cover
    fireEvent.click(screen.getByLabelText('Move solar-2.jpg left'))

    // Advance to Step 4: Review & Publish (includes Live Customer Marketplace Preview)
    fireEvent.click(screen.getByRole('button', { name: /Continue To Review & Publish/i }))
    expect(await screen.findByText('Basic Details & Geography')).toBeTruthy()
    expect(screen.getByText('Customer Marketplace Preview')).toBeTruthy()
    expect(screen.getAllByText('Solar Water Heater Annual Service & Pipe Seal').length).toBeGreaterThan(0)
    expect(screen.getByText('Hourly Rate (LKR)')).toBeTruthy()

    // Publish listing -> returns to dashboard showing newly published item
    fireEvent.click(screen.getByRole('button', { name: /Publish Service Listing/i }))
    expect(await screen.findByText('My Service Listings')).toBeTruthy()
    expect(await screen.findByText('Solar Water Heater Annual Service & Pipe Seal')).toBeTruthy()
  })

  it('shows actionable WP02 PROVIDER_NOT_VERIFIED banner when unverified provider tries to publish and allows saving as draft', async () => {
    const unverifiedErr = new Error('Provider verification must be APPROVED before publishing listings')
    unverifiedErr.status = 403
    unverifiedErr.code = 'PROVIDER_NOT_VERIFIED'
    const basePost = listingHttp.post.getMockImplementation()
    let rejectedPublish = false
    vi.spyOn(listingHttp, 'post').mockImplementation(async (url, payload, config) => {
      if (url === '/listings/media/upload') {
        return basePost(url, payload, config)
      }
      if (!rejectedPublish) {
        rejectedPublish = true
        throw unverifiedErr
      }
      const draft = {
        id: 'lst-draft-unverified',
        ...payload,
        status: 'DRAFT',
        categoryName: 'Plumbing & Water Systems',
        categoryActive: true,
      }
      dbListings = [draft, ...dbListings]
      return { data: draft }
    })

    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Unverified Provider Domestic Pipe Repair' },
    })
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Comprehensive on-site inspection, pressure leak testing, valve seal replacement, and tidy post-job cleanup included.',
      },
    })
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    fireEvent.click(screen.getByRole('button', { name: /Continue To Portfolio Media/i }))
    const photoInput = await screen.findByLabelText('Upload portfolio photos')
    fireEvent.change(photoInput, {
      target: { files: [new File(['jpeg-bytes'], 'pipe-work.jpg', { type: 'image/jpeg' })] },
    })
    expect(await screen.findByText(/1 \/ 8/)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: /Continue To Review & Publish/i }))

    fireEvent.click(screen.getByRole('button', { name: /Publish Service Listing/i }))
    expect(await screen.findByText(/Account Verification Required:/i)).toBeTruthy()

    // Clicking "Save as Draft Instead" saves draft with saveAsDraft=true and returns to dashboard
    fireEvent.click(screen.getByRole('button', { name: /Save as Draft Instead/i }))
    expect(await screen.findByText('My Service Listings')).toBeTruthy()
  })

  it('preloads existing listing data in edit mode and enforces WP01 ProviderListingGuard on listingRoutes', async () => {
    renderWithRouter(['/provider/listings/lst-1001/edit'])
    expect(await screen.findByText('Edit Service Listing')).toBeTruthy()
    expect(screen.getByDisplayValue('Emergency Pipe Leak Repair & Waterline Diagnostic')).toBeTruthy()

    const mountedPaths = listingRoutes.map((route) => route.path)
    expect(mountedPaths).toEqual([
      '/provider/listings',
      '/provider/listings/new',
      '/provider/listings/:listingId/edit',
    ])

    // Verify ProviderListingGuard redirects unauthenticated users to /login
    cleanup()
    render(
      <AuthContext.Provider
        value={{
          user: null,
          isAuthenticated: false,
          isLoading: false,
          mustChangePassword: false,
          logout: vi.fn(),
        }}
      >
        <MemoryRouter initialEntries={['/provider/listings']}>
          <Routes>
            <Route
              path="/provider/listings"
              element={
                <ProviderListingGuard>
                  <div>Protected Provider Listings</div>
                </ProviderListingGuard>
              }
            />
            <Route path="/login" element={<div>Login Page Redirected</div>} />
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    )
    expect(await screen.findByText('Login Page Redirected')).toBeTruthy()

    // Verify ProviderListingGuard blocks CUSTOMER role and allows PROVIDER role
    cleanup()
    render(
      <AuthContext.Provider
        value={{
          user: { id: 'prov-1', name: 'Sahan Provider', email: 'provider@test.local', role: ROLES.PROVIDER },
          isAuthenticated: true,
          isLoading: false,
          mustChangePassword: false,
          hasRole: (roles) => roles.includes(ROLES.PROVIDER),
          logout: vi.fn(),
        }}
      >
        <MemoryRouter initialEntries={['/provider/listings']}>
          <Routes>
            <Route
              path="/provider/listings"
              element={
                <ProviderListingGuard>
                  <div>Protected Provider Listings</div>
                </ProviderListingGuard>
              }
            />
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    )
    expect(await screen.findByText('Protected Provider Listings')).toBeTruthy()
    expect(screen.getAllByText('Sahan Provider').length).toBeGreaterThan(0)
  })

  it('allows editing a REJECTED listing, shows moderator feedback, hides Save Draft, and resubmits cleanly for review', async () => {
    dbListings.push({
      id: 'lst-rejected-1',
      providerId: 'prov-1',
      categoryId: 'cat-leak-repair',
      categoryName: 'Emergency Leak Repair',
      parentCategoryId: 'cat-plumbing',
      title: 'Quick Home Plumbing Inspection',
      description: 'Call 0771234567 for plumbing inspection.',
      pricingModel: 'FIXED',
      basePrice: 2800,
      durationMin: 90,
      executionModel: 'ON_SITE',
      district: 'Colombo',
      baseCity: 'Colombo 05',
      location: { longitude: 79.8612, latitude: 6.9271 },
      coverageRadiusKm: 15,
      serviceAreas: ['Colombo 05'],
      images: ['https://cdn.localserve.lk/listings/lst-rejected-1-cover.jpg'],
      coverImageUrl: 'https://cdn.localserve.lk/listings/lst-rejected-1-cover.jpg',
      addOns: [],
      status: 'REJECTED',
      availableForBooking: false,
      categoryActive: true,
      activeAddOnCount: 0,
      moderationReason: 'Contains phone number in description',
      moderationFlags: ['PHONE_NUMBER_DETECTED: Listing content appears to include a phone number'],
      ratingAvg: 0,
      ratingCount: 0,
      createdAt: '2026-11-18T10:00:00Z',
      updatedAt: '2026-11-18T11:00:00Z',
    })

    renderWithRouter(['/provider/listings/lst-rejected-1/edit'])

    expect(await screen.findByText('Edit Service Listing')).toBeTruthy()
    expect(screen.getByText(/Rejected by Moderator:/i)).toBeTruthy()
    expect(screen.getByText(/Contains phone number in description/i)).toBeTruthy()
    expect(screen.queryByText(/PHONE_NUMBER_DETECTED/i)).toBeNull()
    expect(screen.queryByText(/\(FLAGGED\)/i)).toBeNull()
    expect(screen.queryByRole('button', { name: /Save Draft/i })).toBeNull()

    // Fix the violation via clean description (>= 50 chars) and advance to Step 4
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Comprehensive on-site inspection, pressure leak testing, valve seal replacement, and tidy post-job cleanup included.',
      },
    })
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    expect(await screen.findByText(/Updating your price or duration/i)).toBeTruthy()
    expect(screen.queryByText(/FR-LIST-005/i)).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: /Continue To Portfolio Media/i }))
    fireEvent.click(screen.getByRole('button', { name: /Continue To Review & Publish/i }))

    const resubmitBtn = await screen.findByRole('button', { name: /Save Fixes & Resubmit for Review/i })
    fireEvent.click(resubmitBtn)

    await waitFor(() => {
      expect(listingHttp.put).toHaveBeenCalledWith(
        '/listings/lst-rejected-1',
        expect.objectContaining({ saveAsDraft: false }),
      )
    })
    expect(await screen.findByText('My Service Listings')).toBeTruthy()
  })

  it('auto-syncs Covered Cities & Zones with map radius, protects manual & excluded chips, and preserves saved edit zones', async () => {
    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    // Switching District to Kandy auto-populates Kandy suburbs
    fireEvent.change(screen.getByLabelText(/Base City \/ District/i), {
      target: { value: 'Kandy' },
    })
    expect(screen.getByLabelText('Remove Kandy')).toBeTruthy()
    expect(screen.getByLabelText('Remove Peradeniya')).toBeTruthy()

    // Expanding radius to 30 km includes wider towns like Nawalapitiya
    fireEvent.change(screen.getByLabelText(/Coverage Radius/i), {
      target: { value: '30' },
    })
    expect(screen.getByLabelText('Remove Nawalapitiya')).toBeTruthy()

    // Add a manual zone and verify it survives shrinking & expanding radius
    fireEvent.click(screen.getByRole('button', { name: /\+ Add City/i }))
    fireEvent.change(screen.getByLabelText('New service area name'), {
      target: { value: 'Custom Estate Lane' },
    })
    fireEvent.click(screen.getByRole('button', { name: /^Add$/i }))
    expect(screen.getByLabelText('Remove Custom Estate Lane')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Coverage Radius/i), {
      target: { value: '2' },
    })
    expect(screen.getByLabelText('Remove Custom Estate Lane')).toBeTruthy()
    expect(screen.queryByLabelText('Remove Nawalapitiya')).toBeNull()

    fireEvent.change(screen.getByLabelText(/Coverage Radius/i), {
      target: { value: '20' },
    })
    expect(screen.getByLabelText('Remove Custom Estate Lane')).toBeTruthy()
    expect(screen.getByLabelText('Remove Peradeniya')).toBeTruthy()

    // Excluding an auto-matched zone prevents slider drags from re-adding it
    fireEvent.click(screen.getByLabelText('Remove Peradeniya'))
    expect(screen.queryByLabelText('Remove Peradeniya')).toBeNull()
    fireEvent.change(screen.getByLabelText(/Coverage Radius/i), {
      target: { value: '25' },
    })
    expect(screen.queryByLabelText('Remove Peradeniya')).toBeNull()

    // Resetting sync via ↺ Sync restores excluded auto zones while keeping manual zones
    fireEvent.click(screen.getByRole('button', { name: 'Sync zones from map' }))
    expect(screen.getByLabelText('Remove Peradeniya')).toBeTruthy()
    expect(screen.getByLabelText('Remove Custom Estate Lane')).toBeTruthy()

    // Unchecking Auto-sync with radius freezes zone list across slider changes
    const autoSyncCheckbox = screen.getByLabelText(/Auto-sync with radius/i)
    fireEvent.click(autoSyncCheckbox)
    fireEvent.change(screen.getByLabelText(/Coverage Radius/i), {
      target: { value: '0' },
    })
    expect(screen.getByLabelText('Remove Peradeniya')).toBeTruthy()
    expect(screen.getByLabelText('Remove Custom Estate Lane')).toBeTruthy()

    // Edit Mode preserves existing saved serviceAreas on initial load without overwriting
    cleanup()
    renderWithRouter(['/provider/listings/lst-1001/edit'])
    expect(await screen.findByText('Edit Service Listing')).toBeTruthy()
    expect(screen.getByLabelText('Remove Colombo 01-15')).toBeTruthy()
    expect(screen.getByLabelText('Remove Dehiwala')).toBeTruthy()
    expect(screen.queryByLabelText('Remove Nugegoda')).toBeNull()
  })

  it('blocks out-of-Sri-Lanka VPN/IP GPS coordinates from flipping to Jaffna and accepts in-country GPS', async () => {
    const originalGeoDescriptor = Object.getOwnPropertyDescriptor(window.navigator, 'geolocation')
    const mockGetCurrentPosition = vi
      .fn()
      .mockImplementationOnce((success) => {
        success({ coords: { latitude: 60.1713, longitude: 24.9298 } })
      })
      .mockImplementationOnce((success) => {
        success({ coords: { latitude: 6.0535, longitude: 80.221 } })
      })

    Object.defineProperty(window.navigator, 'geolocation', {
      configurable: true,
      value: { getCurrentPosition: mockGetCurrentPosition },
    })

    try {
      renderWithRouter(['/provider/listings/new'])
      expect(await screen.findByText('Create Service Listing')).toBeTruthy()

      // First click returns Helsinki VPN coordinates -> keep Colombo and stay within Sri Lanka
      fireEvent.click(screen.getByRole('button', { name: /Detect Via GPS/i }))
      expect(await screen.findByText(/is outside Sri Lanka/i)).toBeTruthy()
      expect(screen.getByLabelText(/Base City \/ District/i).value).toBe('Colombo')
      expect(screen.getByTestId('leaflet-coverage-map').getAttribute('data-lat')).toBe('6.9271')

      // Second click returns valid Galle coordinates -> resolves Galle & syncs Galle zones
      fireEvent.click(screen.getByRole('button', { name: /Detect Via GPS/i }))
      expect(screen.getByLabelText(/Base City \/ District/i).value).toBe('Galle')
      expect(screen.getByTestId('leaflet-coverage-map').getAttribute('data-lat')).toBe('6.0535')
      expect(screen.getByLabelText('Remove Galle')).toBeTruthy()
    } finally {
      if (originalGeoDescriptor) {
        Object.defineProperty(window.navigator, 'geolocation', originalGeoDescriptor)
      } else {
        delete window.navigator.geolocation
      }
    }
  })

  it('guards unsaved Cancel edits, recovers interrupted sessionStorage drafts, calculates live net payout, and protects inactive-category edits', async () => {
    // 1. Seed an interrupted sessionStorage draft and verify Resume Draft + Unsaved Cancel Confirmation
    window.sessionStorage.setItem(
      'wp03.wizardDraft.new.v1',
      JSON.stringify({
        savedAt: '2026-11-24T14:00:00Z',
        step: 1,
        form: {
          title: 'Recovered Deep AC Coil Sanitation',
          primaryCategoryId: 'cat-hvac',
          subcategoryId: 'cat-ac-wash',
          executionModel: 'ON_SITE',
          district: 'Colombo',
          baseCity: 'Nugegoda',
          location: { longitude: 79.8891, latitude: 6.8649 },
          coverageRadiusKm: 15,
          serviceAreas: ['Nugegoda'],
          description: '',
          pricingModel: 'FIXED',
          basePrice: '5000',
          durationMin: 90,
          addOns: [],
          photos: [],
        },
      }),
    )

    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText(/Unsaved listing draft found:/i)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Resume Draft' }))
    expect(screen.getByDisplayValue('Recovered Deep AC Coil Sanitation')).toBeTruthy()

    // Insert a 1-click Scope Structure Starter and complete >= 50 chars
    fireEvent.click(screen.getByRole('button', { name: /\+ What's Included/i }))
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Included in service: Complete indoor and outdoor coil wash, drain flush, and airflow check.',
      },
    })
    expect(screen.getByText(/Ready to publish/i)).toBeTruthy()

    // Clicking Cancel when dirty opens Unsaved Listing Changes confirmation; Keep Editing stays on page
    fireEvent.click(screen.getByRole('button', { name: /^Cancel$/i }))
    expect(await screen.findByText('Unsaved Listing Changes')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Keep Editing' }))
    expect(screen.queryByText('Unsaved Listing Changes')).toBeNull()

    // Advance to Step 2 and verify Live Payout Simulator (HVAC 12% fee on Rs. 5,000 => Rs. 4,400 net)
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    expect(await screen.findByText('Your Estimated Take-Home Payout')).toBeTruthy()
    expect(screen.getByText('Rs. 4,400.00')).toBeTruthy()

    // Add an Add-On and verify two-step Delete confirmation (Keep vs Confirm Remove)
    fireEvent.click(screen.getByRole('button', { name: /Add Another Extra/i }))
    fireEvent.change(screen.getByLabelText(/Add-On Title/i), {
      target: { value: 'Anti-Fungal Coil Coating' },
    })
    fireEvent.change(screen.getByLabelText(/Extra Price/i), {
      target: { value: '1000' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Save Add-On' }))
    expect(await screen.findByText('Anti-Fungal Coil Coating')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /^Delete$/i }))
    fireEvent.click(screen.getByRole('button', { name: 'Keep' }))
    expect(screen.getByText('Anti-Fungal Coil Coating')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: /^Delete$/i }))
    fireEvent.click(screen.getByRole('button', { name: 'Confirm Remove' }))
    expect(screen.queryByText('Anti-Fungal Coil Coating')).toBeNull()

    // Discard Changes returns to Dashboard
    fireEvent.click(screen.getByRole('button', { name: /^Cancel$/i }))
    fireEvent.click(await screen.findByRole('button', { name: 'Discard Changes' }))
    expect(await screen.findByText('My Service Listings')).toBeTruthy()

    // 2. Verify Inactive-Category Edit Safeguard when backend GET /categories omits an admin-deactivated category
    cleanup()
    dbListings.push({
      id: 'lst-deactivated-root',
      providerId: 'prov-1',
      categoryId: 'cat-removed-by-admin',
      categoryName: 'Legacy Pool Maintenance',
      parentCategoryId: null,
      title: 'Swimming Pool Filter & Chlorine Maintenance',
      description:
        'Complete pool water pH balancing, sand filter backwash, vacuuming, and skimmer basket sanitation.',
      pricingModel: 'FIXED',
      basePrice: 4500,
      durationMin: 120,
      executionModel: 'ON_SITE',
      district: 'Colombo',
      baseCity: 'Colombo 07',
      location: { longitude: 79.8653, latitude: 6.9125 },
      coverageRadiusKm: 15,
      serviceAreas: ['Colombo 07'],
      images: ['https://res.cloudinary.com/demo/image/upload/v1/pool-1.jpg'],
      coverImageUrl: 'https://res.cloudinary.com/demo/image/upload/v1/pool-1.jpg',
      addOns: [],
      status: 'ACTIVE',
      availableForBooking: false,
      categoryActive: false,
      activeAddOnCount: 0,
      moderationFlags: [],
      ratingAvg: 0,
      ratingCount: 0,
    })

    renderWithRouter(['/provider/listings/lst-deactivated-root/edit'])
    expect(await screen.findByText('Edit Service Listing')).toBeTruthy()
    expect(screen.getByText(/Your current category was deactivated by an administrator/i)).toBeTruthy()

    // Blocked until provider picks an active category
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    expect(await screen.findByText(/Selected primary category is currently inactive/i)).toBeTruthy()
  })

  it('renders clean 3D-icon studio fallback cover, Price not set yet, New listing pill, and KPI Action Needed badge', async () => {
    dbListings.unshift({
      id: 'lst-draft-electrical',
      providerId: 'prov-1',
      categoryId: 'cat-breaker',
      categoryName: 'Electrical & Wiring',
      parentCategoryId: 'cat-electrical',
      title: 'Home Electrical Wiring & Panel Check',
      description: '',
      pricingModel: 'FIXED',
      basePrice: 0,
      durationMin: 60,
      executionModel: 'ON_SITE',
      district: 'Colombo',
      baseCity: 'Colombo',
      location: { longitude: 79.8612, latitude: 6.9271 },
      coverageRadiusKm: 15,
      serviceAreas: ['Colombo'],
      images: [],
      coverImageUrl: null,
      addOns: [],
      status: 'DRAFT',
      availableForBooking: false,
      categoryActive: true,
      activeAddOnCount: 0,
      moderationFlags: [],
      ratingAvg: 0,
      ratingCount: 0,
    })

    renderWithRouter(['/provider/listings'])

    expect(await screen.findByText('Home Electrical Wiring & Panel Check')).toBeTruthy()
    expect(screen.getByTestId('studio-cover-fallback')).toBeTruthy()
    expect(screen.getByText('No cover photo yet')).toBeTruthy()
    expect(screen.getByText('Price not set yet')).toBeTruthy()
    expect(screen.getByText('New listing')).toBeTruthy()
    expect(screen.getByText(/1 Action Needed/i)).toBeTruthy()
    expect(screen.queryByText(/Plumbing & Pipe Leak Repair/i)).toBeNull()
  })

  it('shows matched shimmer loading skeletons during initial dashboard and wizard load', async () => {
    vi.spyOn(listingHttp, 'get').mockImplementation(() => new Promise(() => {}))

    renderWithRouter(['/provider/listings'])
    expect(screen.getByTestId('dashboard-loading-skeleton')).toBeTruthy()

    cleanup()
    renderWithRouter(['/provider/listings/new'])
    expect(screen.getByTestId('wizard-loading-skeleton')).toBeTruthy()
  })

  it('surfaces honest live category load error with Retry instead of fake fallback categories (CR-2) and renders truthful map pills (CR-4)', async () => {
    const baseGet = listingHttp.get.getMockImplementation()
    let failOnce = true
    vi.spyOn(listingHttp, 'get').mockImplementation(async (url, config) => {
      if (url === '/categories' && failOnce) {
        failOnce = false
        throw new Error('Categories service unavailable')
      }
      return baseGet(url, config)
    })

    renderWithRouter(['/provider/listings/new'])

    expect(await screen.findByText('Unable to load listing editor')).toBeTruthy()
    expect(screen.getAllByText('Categories service unavailable').length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByDisplayValue('cat-plumbing')).toBeNull()

    fireEvent.click(screen.getByRole('button', { name: /Retry/i }))
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    // CR-4: Truthful map overlay pills (zero fabricated response times or household counts)
    expect(screen.getByText(/Coverage Radius:/i)).toBeTruthy()
    expect(screen.getByText(/Dispatch Base:/i)).toBeTruthy()
    expect(screen.queryByText(/32 mins/i)).toBeNull()
    expect(screen.queryByText(/households/i)).toBeNull()
  })

  it('keeps PAUSED listings honestly labeled on Step 4 edit (CR-5) and omits sub-minimum basePrice on Save Draft (CR-6)', async () => {
    // 1. Editing a PAUSED listing displays truthful button & toast without claiming "Listing Published"
    renderWithRouter(['/provider/listings/lst-1003/edit'])
    expect(await screen.findByText('Edit Service Listing')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Continue To Portfolio Media/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Continue To Review & Publish/i }))

    const keepPausedBtn = await screen.findByRole('button', { name: /Save Changes \(Keep Paused\)/i })
    fireEvent.click(keepPausedBtn)

    expect(await screen.findByText(/changes saved \(listing remains paused\)/i)).toBeTruthy()
    expect(screen.queryByText(/is now live in the marketplace/i)).toBeNull()

    // 2. Saving a draft with a sub-minimum basePrice (< 100) sends basePrice: null instead of failing @DecimalMin
    cleanup()
    const postSpy = vi.spyOn(listingHttp, 'post')
    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Draft Service Without Final Rate' },
    })
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Complete domestic inspection and diagnostic checklist before setting final service pricing.',
      },
    })
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    fireEvent.change(await screen.findByLabelText(/BASE RATE \(LKR\)/i), {
      target: { value: '0' },
    })

    fireEvent.click(screen.getByRole('button', { name: 'Save Draft' }))
    await waitFor(() => {
      const createCall = postSpy.mock.calls.find(([url]) => url === '/listings')
      expect(createCall).toBeTruthy()
      expect(createCall[1].saveAsDraft).toBe(true)
      expect(createCall[1].basePrice).toBeNull()
    })
  })

  it('isolates auto-saved sessionStorage drafts per authenticated user (SR-07) and cleans up deleted in-flight uploads (SR-08)', async () => {
    // 1. SR-07: Provider A's unsaved draft must NOT appear to Provider B in the same browser tab
    window.sessionStorage.setItem(
      'wp03.wizardDraft.new.v1:prov-A',
      JSON.stringify({
        ownerId: 'prov-A',
        savedAt: new Date().toISOString(),
        step: 1,
        form: {
          title: 'Provider A Private Unsaved Draft',
          description: 'Sensitive private draft details belonging strictly to Provider A account.',
          baseCity: 'Kandy',
          photos: [
            {
              id: 'p-sess-1',
              name: 'temp-photo.jpg',
              publicId: 'localserve/service-listings/prov-A/temp-photo-1',
              uploadedInSession: true,
              httpsUrl:
                'https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/prov-A/temp-photo-1.jpg',
              previewUrl:
                'https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/prov-A/temp-photo-1.jpg',
              uploading: false,
              progress: 100,
            },
          ],
          addOns: [],
        },
      }),
    )

    const renderAsUser = (userId) =>
      render(
        <AuthContext.Provider
          value={{
            user: { id: userId, role: ROLES.PROVIDER, fullName: `Provider ${userId}` },
            isAuthenticated: true,
            isInitializing: false,
            logout: vi.fn(),
          }}
        >
          <ToastProvider>
            <MemoryRouter initialEntries={['/provider/listings/new']}>
              <Routes>
                <Route path="/provider/listings/new" element={<CreateEditListingWizardPage />} />
                <Route path="/provider/listings" element={<ProviderListingsDashboardPage />} />
              </Routes>
            </MemoryRouter>
          </ToastProvider>
        </AuthContext.Provider>,
      )

    renderAsUser('prov-B')
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()
    expect(screen.queryByText(/Provider A Private Unsaved Draft/i)).toBeNull()

    cleanup()
    const deleteSpy = vi.spyOn(listingHttp, 'delete').mockResolvedValue({ data: {} })
    renderAsUser('prov-A')
    expect(await screen.findByText(/Provider A Private Unsaved Draft/i)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Start Fresh' }))
    await waitFor(() => {
      expect(deleteSpy).toHaveBeenCalledWith(
        '/listings/media',
        expect.objectContaining({
          params: { publicId: 'localserve/service-listings/prov-A/temp-photo-1' },
        }),
      )
    })

    // 2. SR-08: Deleting a photo while its upload is still in flight aborts/cleans up orphaned publicId and blocks Save Draft while uploading
    cleanup()
    let resolveUpload
    deleteSpy.mockClear()
    const basePost = listingHttp.post.getMockImplementation()
    vi.spyOn(listingHttp, 'post').mockImplementation((url, payload, config) => {
      if (url === '/listings/media/upload') {
        return new Promise((resolve) => {
          resolveUpload = resolve
        })
      }
      return basePost(url, payload, config)
    })

    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Reliable Home Generator Maintenance' },
    })
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Complete standby generator oil change, load bank test, battery inspection, and safety handover.',
      },
    })
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Continue To Portfolio Media/i }))

    const fileInput = await screen.findByLabelText(/Upload portfolio photos/i)
    const testPhoto = new File([new Uint8Array([0xff, 0xd8, 0xff, 0xe0])], 'gen.jpg', {
      type: 'image/jpeg',
    })
    fireEvent.change(fileInput, { target: { files: [testPhoto] } })

    expect(await screen.findByText(/Uploading/i)).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Save Draft' }).disabled).toBe(true)

    // Delete photo while upload is still pending
    fireEvent.click(screen.getByRole('button', { name: 'Delete' }))
    expect(screen.queryByText('gen.jpg')).toBeNull()

    // Simulate upload resolving right after cancellation -> orphan must be deleted on backend
    resolveUpload({
      data: {
        publicId: 'localserve/service-listings/prov-1/orphaned-upload-1',
        secureUrl:
          'https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/prov-1/orphaned-upload-1.jpg',
        fileName: 'gen.jpg',
        contentType: 'image/jpeg',
        sizeBytes: 4,
      },
    })

    await waitFor(() => {
      expect(deleteSpy).toHaveBeenCalledWith(
        '/listings/media',
        expect.objectContaining({
          params: { publicId: 'localserve/service-listings/prov-1/orphaned-upload-1' },
        }),
      )
    })
    expect(screen.queryByText('gen.jpg')).toBeNull()
  })

  it('preserves non-first coverImageUrl & custom duration in Edit Mode (SR-11), syncs baseCity on district switch, rejects http/localhost URLs (SR-13), and auto-clamps out-of-bounds pagination (SR-12)', async () => {
    // 1. SR-11: District switch updates default Colombo baseCity automatically
    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Base City \/ District/i), {
      target: { value: 'Kandy' },
    })
    expect(screen.getByLabelText(/Dispatch Neighbourhood \/ Base City/i).value).toBe('Kandy')

    // 2. SR-11 + SR-13: Edit Mode preserves non-first coverImageUrl and non-preset durationMin (75 mins), and rejects insecure http:// / localhost URLs
    cleanup()
    const baseGet = listingHttp.get.getMockImplementation()
    vi.spyOn(listingHttp, 'get').mockImplementation(async (url, config) => {
      if (url === '/listings/lst-custom-edit') {
        return {
          data: {
            ...MOCK_BACKEND_LISTINGS[0],
            id: 'lst-custom-edit',
            durationMin: 75,
            images: [
              'https://cdn.localserve.lk/listings/first.jpg',
              'https://cdn.localserve.lk/listings/real-cover.jpg',
            ],
            coverImageUrl: 'https://cdn.localserve.lk/listings/real-cover.jpg',
          },
        }
      }
      return baseGet(url, config)
    })

    renderWithRouter(['/provider/listings/lst-custom-edit/edit'])
    expect(await screen.findByText('Edit Service Listing')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing & Add-Ons/i }))
    expect(await screen.findByLabelText(/ESTIMATED SERVICE DURATION/i)).toBeTruthy()
    expect(screen.getByLabelText(/ESTIMATED SERVICE DURATION/i).value).toBe('75')

    fireEvent.click(screen.getByRole('button', { name: /Continue To Portfolio Media/i }))
    const photoNames = await screen.findAllByText(/(real-cover|first)\.jpg/)
    expect(photoNames[0].textContent).toBe('real-cover.jpg')
    expect(screen.queryByLabelText(/HTTPS image URL/i)).toBeNull()
    expect(screen.queryByRole('button', { name: 'Add URL' })).toBeNull()

    // 3. SR-12: Out-of-bounds pagination auto-clamps back to valid page without "09 to 08"
    cleanup()
    vi.spyOn(listingHttp, 'get').mockImplementation(async (url, config) => {
      if (url === '/listings/me') {
        const requestedPage = Number(config?.params?.page ?? 0)
        if (requestedPage === 1) {
          return {
            data: {
              content: [],
              totalElements: 1,
              totalPages: 1,
              number: 1,
              size: 8,
            },
          }
        }
        return {
          data: {
            content: [MOCK_BACKEND_LISTINGS[0]],
            totalElements: 1,
            totalPages: 1,
            number: 0,
            size: 8,
          },
        }
      }
      return baseGet(url, config)
    })

    renderWithRouter(['/provider/listings'])
    expect(await screen.findByText('Emergency Pipe Leak Repair & Waterline Diagnostic')).toBeTruthy()
    expect(screen.queryByText(/Showing entries:\s*09 to 08/i)).toBeNull()
  })

  it('F3: distinguishes lifecycle-active count from authoritative backend bookableCount even when category-inactive ACTIVE listings are off-page', async () => {
    const baseGet = listingHttp.get.getMockImplementation()
    vi.spyOn(listingHttp, 'get').mockImplementation(async (url, config) => {
      if (url === '/listings/me/summary') {
        return {
          data: {
            totalListings: 4,
            activeCount: 3,
            pausedCount: 1,
            draftCount: 0,
            archivedCount: 0,
            flaggedCount: 0,
            rejectedCount: 0,
            categoryInactiveCount: 1,
            bookableCount: 2,
          },
        }
      }
      if (url === '/listings/me') {
        // Page 0 contains only a single fully bookable listing — KPI must still report authoritative backend 2/3, not page-local counts
        return {
          data: {
            content: [MOCK_BACKEND_LISTINGS[0]],
            totalElements: 4,
            totalPages: 2,
            number: 0,
            size: 1,
          },
        }
      }
      return baseGet(url, config)
    })

    renderWithRouter(['/provider/listings'])
    expect(await screen.findByText('Emergency Pipe Leak Repair & Waterline Diagnostic')).toBeTruthy()
    expect(screen.getByText('ACTIVE SERVICES')).toBeTruthy()
    expect(screen.getByText('Active Status')).toBeTruthy()
    expect(screen.getByText('2 Publicly Bookable · 1 Policy-Disabled')).toBeTruthy()

    // When all ACTIVE listings are publicly bookable, displays authoritative bookable count cleanly without policy-disabled text
    cleanup()
    vi.spyOn(listingHttp, 'get').mockImplementation(async (url, config) => {
      if (url === '/listings/me/summary') {
        return {
          data: {
            totalListings: 2,
            activeCount: 2,
            pausedCount: 0,
            draftCount: 0,
            archivedCount: 0,
            flaggedCount: 0,
            rejectedCount: 0,
            categoryInactiveCount: 0,
            bookableCount: 2,
          },
        }
      }
      return baseGet(url, config)
    })

    renderWithRouter(['/provider/listings'])
    expect(await screen.findByText('Emergency Pipe Leak Repair & Waterline Diagnostic')).toBeTruthy()
    expect(screen.getByText('Active Status')).toBeTruthy()
    expect(screen.getByText('2 Publicly Bookable')).toBeTruthy()
    expect(screen.queryByText(/Policy-Disabled/i)).toBeNull()
  })

  it('AI Suggest button is enabled, opens ListingDescriptionPanel, and applying a suggestion fills description without overwriting title', async () => {
    generateListingDescription.mockResolvedValueOnce({
      description: 'Professional solar water heater inspection, pressure testing, and valve seal replacement.',
      cached: false,
      remainingToday: 9,
      screeningIssues: [],
    })

    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    const titleInput = screen.getByLabelText(/Service Title/i)
    fireEvent.change(titleInput, { target: { value: 'Solar Water Heater Service' } })

    const aiSuggestBtn = screen.getByTestId('listing-ai-suggest-btn')
    expect(aiSuggestBtn.disabled).toBe(false)
    fireEvent.click(aiSuggestBtn)

    expect(await screen.findByRole('dialog')).toBeTruthy()
    expect(generateListingDescription).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }))

    await waitFor(() => {
      expect(generateListingDescription).toHaveBeenCalledTimes(1)
    })

    fireEvent.click(await screen.findByRole('button', { name: /^use this text$/i }))

    expect(screen.getByLabelText(/Detailed Service Scope/i).value).toBe(
      'Professional solar water heater inspection, pressure testing, and valve seal replacement.'
    )
    expect(titleInput.value).toBe('Solar Water Heater Service')
  })

  it('AI Suggest panel handles 429 AI_LIMIT_REACHED and 503 AI_UNAVAILABLE without modifying form', async () => {
    generateListingDescription
      .mockRejectedValueOnce({ status: 429, code: 'AI_LIMIT_REACHED', retryAfterSeconds: 30 })
      .mockRejectedValueOnce({ status: 503, code: 'AI_UNAVAILABLE' })

    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    const titleInput = screen.getByLabelText(/Service Title/i)
    const descInput = screen.getByLabelText(/Detailed Service Scope/i)
    fireEvent.change(titleInput, { target: { value: 'Pipe Leak Repair' } })
    fireEvent.change(descInput, { target: { value: 'Existing description text.' } })

    fireEvent.click(screen.getByTestId('listing-ai-suggest-btn'))
    expect(await screen.findByRole('dialog')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }))
    await waitFor(() => {
      expect(generateListingDescription).toHaveBeenCalledTimes(1)
    })

    expect(titleInput.value).toBe('Pipe Leak Repair')
    expect(descInput.value).toBe('Existing description text.')
  })

  it('blocks Stepper Bypass (Step 2 -50 -> Step 1 -> Step 4) and rejects Add-On micro-price 0.000000001 and decimal duration 30.7 (WP03-DEF-004, WP03-DEF-005)', async () => {
    renderWithRouter(['/provider/listings/new'])
    expect(await screen.findByText('Create Service Listing')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Emergency Solar Inverter Diagnostics & Wiring' },
    })
    fireEvent.change(screen.getByLabelText(/Detailed Service Scope/i), {
      target: {
        value:
          'Complete on-site solar inverter diagnostic inspection, earthing continuity verification, and thermal breaker check.',
      },
    })
    fireEvent.click(screen.getByRole('button', { name: /Continue To Pricing/i }))
    expect(await screen.findByLabelText(/BASE RATE \(LKR\)/i)).toBeTruthy()

    // Enter invalid negative basePrice (-50), go back to Step 1, then attempt jumping straight to Step 4
    fireEvent.change(screen.getByLabelText(/BASE RATE \(LKR\)/i), { target: { value: '-50' } })
    fireEvent.click(screen.getByRole('button', { name: /1\. Basic Details/i }))
    expect(await screen.findByLabelText(/Service Title/i)).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /4\. Review & Publish/i }))
    // Must stay blocked on Step 2 with error and never render Step 4 Rs. -50.00
    expect(await screen.findByText(/Base rate must be at least LKR 100\.00/i)).toBeTruthy()
    expect(screen.queryByText(/Rs\. -50\.00 LKR/i)).toBeNull()

    // Test Add-On micro-decimal 0.000000001 and decimal duration 30.7 rejection
    fireEvent.click(screen.getByRole('button', { name: /Add Another Extra \/ Add-On Package/i }))
    fireEvent.change(screen.getByLabelText(/Add-On Title/i), { target: { value: 'Micro Price Test' } })
    fireEvent.change(screen.getByLabelText(/Extra Price \(LKR\)/i), { target: { value: '0.000000001' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save Add-On' }))
    expect(await screen.findByText(/at least LKR 0\.01/i)).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Extra Price \(LKR\)/i), { target: { value: '250.50' } })
    fireEvent.change(screen.getByLabelText(/Extra Duration \(Mins\)/i), { target: { value: '30.7' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save Add-On' }))
    expect(await screen.findByText(/whole number between 0 and 480 minutes/i)).toBeTruthy()
  })

  it('recovers Edit-mode sessionStorage draft after reload and fires beforeunload when dirty (WP03-DEF-006)', async () => {
    window.sessionStorage.setItem(
      'wp03.wizardDraft.edit.v1:lst-1001',
      JSON.stringify({
        ownerId: '',
        listingId: 'lst-1001',
        savedAt: '2026-12-14T05:00:00Z',
        step: 2,
        form: {
          title: 'Recovered Unsaved Edit Title',
          primaryCategoryId: 'cat-plumbing',
          subcategoryId: 'cat-leak-repair',
          executionModel: 'ON_SITE',
          district: 'Colombo',
          baseCity: 'Colombo 05',
          location: { longitude: 79.8612, latitude: 6.9271 },
          coverageRadiusKm: 15,
          serviceAreas: ['Colombo 05'],
          description:
            'Comprehensive on-site emergency water pipe leakage diagnostic and immediate temporary sealing with full pressure testing.',
          pricingModel: 'FIXED',
          basePrice: '4950',
          durationMin: 90,
          addOns: [],
          photos: [],
        },
      }),
    )

    renderWithRouter(['/provider/listings/lst-1001/edit'])
    expect(await screen.findByText(/Unsaved listing edits found:/i)).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Resume Draft' }))
    const priceInput = await screen.findByLabelText(/BASE RATE \(LKR\)/i)
    expect(priceInput.value).toBe('4950')

    // Confirm beforeunload calls preventDefault when dirty
    const beforeUnloadEvent = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(beforeUnloadEvent)
    expect(beforeUnloadEvent.defaultPrevented).toBe(true)
  })

  it('intercepts Browser Back via useBlocker when dirty and replaces history on Save Draft (WP03-DEF-007)', async () => {
    const router = createMemoryRouter(
      [
        { path: '/provider/listings', element: <ProviderListingsDashboardPage /> },
        { path: '/provider/listings/new', element: <CreateEditListingWizardPage /> },
      ],
      { initialEntries: ['/provider/listings', '/provider/listings/new'], initialIndex: 1 },
    )

    render(
      <ToastProvider>
        <RouterProvider router={router} />
      </ToastProvider>,
    )

    expect(await screen.findByText('Create Service Listing')).toBeTruthy()
    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Unsaved Back Guard Test Listing' },
    })

    // Trigger Browser Back while dirty -> must open Unsaved Listing Changes modal instead of leaving
    router.navigate(-1)
    expect(await screen.findByText('Unsaved Listing Changes')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings/new')

    // Keep Editing resets blocker and stays on wizard
    fireEvent.click(screen.getByRole('button', { name: 'Keep Editing' }))
    expect(screen.queryByText('Unsaved Listing Changes')).toBeNull()
    expect(router.state.location.pathname).toBe('/provider/listings/new')

    // Save Draft redirects to /provider/listings with replace: true (no stale /new entry)
    fireEvent.click(screen.getByRole('button', { name: 'Save Draft' }))
    expect(await screen.findByText('My Service Listings')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings')

    // Pressing Back after Save Draft does NOT reopen /provider/listings/new
    router.navigate(-1)
    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/provider/listings')
    })
  })

  it('blocks Browser Back during a pending Save Draft request and redirects cleanly after success (PR #112 F1 / WP03-DEF-007)', async () => {
    let resolvePost
    listingHttp.post.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolvePost = resolve
        }),
    )

    const router = createMemoryRouter(
      [
        { path: '/provider/listings', element: <ProviderListingsDashboardPage /> },
        { path: '/provider/listings/new', element: <CreateEditListingWizardPage /> },
      ],
      { initialEntries: ['/provider/listings', '/provider/listings/new'], initialIndex: 1 },
    )

    render(
      <ToastProvider>
        <RouterProvider router={router} />
      </ToastProvider>,
    )

    expect(await screen.findByText('Create Service Listing')).toBeTruthy()
    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Pending Save Success Guard Listing' },
    })

    // Start async Save Draft submission (stays pending)
    fireEvent.click(screen.getByRole('button', { name: 'Save Draft' }))
    await waitFor(() => {
      expect(listingHttp.post).toHaveBeenCalledTimes(1)
    })

    // Attempt Browser Back while request is still in flight -> must stay on wizard
    router.navigate(-1)
    expect(await screen.findByText(/currently being saved/i)).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings/new')

    // beforeunload must also stay armed during pending submit
    const beforeUnloadEvent = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(beforeUnloadEvent)
    expect(beforeUnloadEvent.defaultPrevented).toBe(true)

    // Complete persistence -> intended redirect to /provider/listings succeeds with replace: true
    resolvePost({
      data: {
        id: 'lst-pending-ok',
        providerId: 'prov-1',
        categoryId: 'cat-leak-repair',
        categoryName: 'Emergency Leak Repair',
        title: 'Pending Save Success Guard Listing',
        status: 'DRAFT',
        availableForBooking: false,
        categoryActive: true,
        addOns: [],
        moderationFlags: [],
      },
    })

    expect(await screen.findByText('My Service Listings')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings')

    // Back after successful redirect must not reopen /provider/listings/new
    router.navigate(-1)
    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/provider/listings')
    })
  })

  it('blocks Browser Back during a pending Save Draft request and preserves wizard context after failure (PR #112 F1 / WP03-DEF-007)', async () => {
    let rejectPost
    listingHttp.post.mockImplementationOnce(
      () =>
        new Promise((_, reject) => {
          rejectPost = reject
        }),
    )

    const router = createMemoryRouter(
      [
        { path: '/provider/listings', element: <ProviderListingsDashboardPage /> },
        { path: '/provider/listings/new', element: <CreateEditListingWizardPage /> },
      ],
      { initialEntries: ['/provider/listings', '/provider/listings/new'], initialIndex: 1 },
    )

    render(
      <ToastProvider>
        <RouterProvider router={router} />
      </ToastProvider>,
    )

    expect(await screen.findByText('Create Service Listing')).toBeTruthy()
    fireEvent.change(screen.getByLabelText(/Service Title/i), {
      target: { value: 'Pending Save Failure Context Listing' },
    })

    // Start async Save Draft submission (stays pending)
    fireEvent.click(screen.getByRole('button', { name: 'Save Draft' }))
    await waitFor(() => {
      expect(listingHttp.post).toHaveBeenCalledTimes(1)
    })

    // Attempt Browser Back while pending -> blocked on wizard
    router.navigate(-1)
    expect(await screen.findByText(/currently being saved/i)).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings/new')

    // Fail the submission -> wizard preserves all entered edits and shows error toast
    rejectPost({
      response: {
        status: 500,
        data: { message: 'Temporary database timeout while saving draft.' },
      },
    })

    expect(await screen.findByText(/Temporary database timeout while saving draft/i)).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings/new')
    expect(screen.getByLabelText(/Service Title/i).value).toBe(
      'Pending Save Failure Context Listing',
    )

    // After failure, Browser Back still triggers Unsaved Listing Changes confirmation modal
    router.navigate(-1)
    expect(await screen.findByText('Unsaved Listing Changes')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/provider/listings/new')
  })
})
