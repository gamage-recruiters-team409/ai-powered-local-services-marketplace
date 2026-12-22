import apiClient from '../../../shared/services/apiClient'
import {
  iconCatAppliance,
  iconCatBarbering,
  iconCatBeauty,
  iconCatCctv,
  iconCatCivil,
  iconCatCleaning,
  iconCatElectrical,
  iconCatGardening,
  iconCatHvac,
  iconCatItTech,
  iconCatMoving,
  iconCatPainting,
  iconCatPlumbing,
  iconCatSafety,
  iconCatSolar,
  iconCatVideo,
  iconCatWellness,
  iconCatWoodwork,
} from '../assets'

const LOCAL_STORAGE_KEY = 'wp03.providerListings.v1'

/**
 * Shared WP01 Axios client with automatic Bearer token injection and single-flight /auth/refresh.
 * Exported as `listingHttp` for backwards-compatible test spying.
 */
export const listingHttp = apiClient

/**
 * Opt-in DEV fixture mode (disabled by default so live backend APIs and errors are used).
 * Enable only when explicitly testing offline with VITE_LISTING_FIXTURE_MODE=true.
 */
export function isListingFixtureMode() {
  return (
    import.meta.env.DEV === true &&
    String(import.meta.env.VITE_LISTING_FIXTURE_MODE ?? '').toLowerCase() === 'true'
  )
}

export function isListingRequestCanceled(error) {
  const raw = error?.originalError || error
  return (
    raw?.name === 'CanceledError' ||
    raw?.name === 'AbortError' ||
    raw?.code === 'ERR_CANCELED' ||
    error?.name === 'CanceledError' ||
    error?.code === 'ERR_CANCELED'
  )
}

export function extractListingErrorCode(error) {
  return (
    error?.code ||
    error?.response?.data?.error ||
    error?.originalError?.response?.data?.error ||
    ''
  )
}

export function extractListingErrorStatus(error) {
  return (
    error?.status ??
    error?.response?.status ??
    error?.originalError?.response?.status ??
    null
  )
}

export function extractListingApiError(error, fallbackMessage = 'Request failed') {
  const fieldErrors =
    error?.fieldErrors ||
    error?.response?.data?.fieldErrors ||
    error?.originalError?.response?.data?.fieldErrors
  if (Array.isArray(fieldErrors) && fieldErrors.length > 0) {
    const first = fieldErrors[0]
    if (first?.message) {
      return first.message
    }
  }
  const message =
    error?.response?.data?.message ||
    error?.originalError?.response?.data?.message ||
    error?.message
  return message || fallbackMessage
}

export const DURATION_OPTIONS = Object.freeze([
  { label: '30 Mins', value: 30 },
  { label: '1 Hour', value: 60 },
  { label: '1 - 2 Hours', value: 90 },
  { label: '2 Hours', value: 120 },
  { label: '2 - 3 Hours', value: 150 },
  { label: 'Half Day (4 Hours)', value: 240 },
  { label: 'Full Day (8 Hours)', value: 480 },
])

const RAW_FALLBACK_CATEGORIES = [
  {
    id: 'cat-plumbing',
    name: 'Plumbing & Water Systems',
    slug: 'plumbing-water-systems',
    icon: 'plumbing',
    commissionRate: 0.1,
    active: true,
    subcategories: [
      { id: 'cat-leak-repair', name: 'Emergency Leak Repair', slug: 'emergency-leak-repair', parentId: 'cat-plumbing', commissionRate: 0.1, active: true },
      { id: 'cat-pipe-drain', name: 'Drainage & Sewer Cleaning', slug: 'drainage-sewer-cleaning', parentId: 'cat-plumbing', commissionRate: 0.1, active: false },
      { id: 'cat-tank-motor', name: 'Water Tank & Motor Service', slug: 'water-tank-motor-service', parentId: 'cat-plumbing', commissionRate: 0.1, active: true },
    ],
  },
  {
    id: 'cat-electrical',
    name: 'Electrical & Wiring',
    slug: 'electrical-wiring',
    icon: 'electrical',
    commissionRate: 0.1,
    active: true,
    subcategories: [
      { id: 'cat-breaker', name: 'Circuit Breaker & Wiring', slug: 'circuit-breaker-wiring', parentId: 'cat-electrical', commissionRate: 0.1, active: true },
      { id: 'cat-solar', name: 'Solar & Inverter Maintenance', slug: 'solar-inverter-maintenance', parentId: 'cat-electrical', commissionRate: 0.08, active: true },
    ],
  },
  {
    id: 'cat-hvac',
    name: 'Air Conditioning & HVAC',
    slug: 'air-conditioning-hvac',
    icon: 'hvac',
    commissionRate: 0.12,
    active: true,
    subcategories: [
      { id: 'cat-ac-wash', name: 'Split AC Chemical Wash', slug: 'split-ac-chemical-wash', parentId: 'cat-hvac', commissionRate: 0.12, active: true },
      { id: 'cat-ac-gas', name: 'Inverter Gas Refill & Tune-up', slug: 'inverter-gas-refill', parentId: 'cat-hvac', commissionRate: 0.12, active: true },
    ],
  },
  {
    id: 'cat-cleaning',
    name: 'Cleaning & Janitorial',
    slug: 'cleaning-janitorial',
    icon: 'cleaning',
    commissionRate: 0.1,
    active: true,
    subcategories: [
      { id: 'cat-deep-clean', name: 'Deep Home Sanitation', slug: 'deep-home-sanitation', parentId: 'cat-cleaning', commissionRate: 0.1, active: true },
    ],
  },
  {
    id: 'cat-carpentry',
    name: 'Carpentry & Woodwork',
    slug: 'carpentry-woodwork',
    icon: 'woodwork',
    commissionRate: 0.1,
    active: true,
    subcategories: [
      { id: 'cat-cabinet', name: 'Door, Lock & Cabinet Repair', slug: 'door-lock-cabinet-repair', parentId: 'cat-carpentry', commissionRate: 0.1, active: true },
    ],
  },
  {
    id: 'cat-painting',
    name: 'Painting & Finishing',
    slug: 'painting-finishing',
    icon: 'painting',
    commissionRate: 0.1,
    active: true,
    subcategories: [
      { id: 'cat-interior-paint', name: 'Interior & Waterproof Painting', slug: 'interior-waterproof-painting', parentId: 'cat-painting', commissionRate: 0.1, active: true },
    ],
  },
]

/**
 * Normalizes backend CategoryTreeResponse (`subcategories`) and fixture trees (`children`)
 * into a unified shape exposing both `subcategories` and `children`, plus numeric `commissionRate`.
 */
export function normalizeCategoryTree(rawCategories = []) {
  if (!Array.isArray(rawCategories)) return []
  return rawCategories.map((root) => {
    const rootRate = Number.isFinite(Number(root?.commissionRate))
      ? Number(root.commissionRate)
      : 0.1
    const rawSubs = Array.isArray(root?.subcategories)
      ? root.subcategories
      : Array.isArray(root?.children)
        ? root.children
        : []
    const normalizedSubs = rawSubs.map((sub) => ({
      ...sub,
      icon: sub?.icon || root?.icon || '',
      parentId: sub?.parentId ?? root.id,
      commissionRate: Number.isFinite(Number(sub?.commissionRate))
        ? Number(sub.commissionRate)
        : rootRate,
      active: sub?.active !== false,
    }))
    return {
      ...root,
      icon: root?.icon || '',
      commissionRate: rootRate,
      active: root?.active !== false,
      subcategories: normalizedSubs,
      children: normalizedSubs,
    }
  })
}

export const FALLBACK_CATEGORIES = Object.freeze(normalizeCategoryTree(RAW_FALLBACK_CATEGORIES))

const CATEGORY_ICON_BY_KEY = {
  electrician: iconCatElectrical,
  electrical: iconCatElectrical,
  electricity: iconCatElectrical,
  power: iconCatElectrical,
  plug: iconCatElectrical,
  sun: iconCatSolar,
  solar: iconCatSolar,
  renewable: iconCatSolar,
  water: iconCatPlumbing,
  plumbing: iconCatPlumbing,
  temp: iconCatHvac,
  hvac: iconCatHvac,
  ac: iconCatHvac,
  climate: iconCatHvac,
  pencil: iconCatWoodwork,
  saw: iconCatWoodwork,
  carpentry: iconCatWoodwork,
  woodwork: iconCatWoodwork,
  grid: iconCatCivil,
  masonry: iconCatCivil,
  civil: iconCatCivil,
  bricks: iconCatCivil,
  wrench: iconCatAppliance,
  appliance: iconCatAppliance,
  roller: iconCatPainting,
  paint: iconCatPainting,
  painting: iconCatPainting,
  sparkles: iconCatCleaning,
  clean: iconCatCleaning,
  cleaning: iconCatCleaning,
  sanitization: iconCatCleaning,
  camera: iconCatCctv,
  cctv: iconCatCctv,
  security: iconCatCctv,
  plant: iconCatGardening,
  garden: iconCatGardening,
  gardening: iconCatGardening,
  landscaping: iconCatGardening,
  lawn: iconCatGardening,
  shield: iconCatSafety,
  safety: iconCatSafety,
  protection: iconCatSafety,
  pest: iconCatSafety,
  salon: iconCatBeauty,
  beauty: iconCatBeauty,
  hairdryer: iconCatBeauty,
  dryer: iconCatBeauty,
  scissors: iconCatBarbering,
  barber: iconCatBarbering,
  barbering: iconCatBarbering,
  grooming: iconCatBarbering,
  haircut: iconCatBarbering,
  comb: iconCatBarbering,
  lotus: iconCatWellness,
  wellness: iconCatWellness,
  spa: iconCatWellness,
  massage: iconCatWellness,
  yoga: iconCatWellness,
  laptop: iconCatItTech,
  it: iconCatItTech,
  tech: iconCatItTech,
  computer: iconCatItTech,
  software: iconCatItTech,
  package: iconCatMoving,
  moving: iconCatMoving,
  delivery: iconCatMoving,
  assembly: iconCatMoving,
  courier: iconCatMoving,
  box: iconCatMoving,
  video: iconCatVideo,
  photography: iconCatVideo,
  videography: iconCatVideo,
  media: iconCatVideo,
  filming: iconCatVideo,
}

const CATEGORY_ICON_MATCHERS = [
  { pattern: /solar|renewable|inverter|\bsun\b/i, asset: iconCatSolar },
  { pattern: /electr|wiring|switchboard|breaker|\bpower\b/i, asset: iconCatElectrical },
  { pattern: /civil|mason|tile|tiling|plaster|waterproof|brick|concret/i, asset: iconCatCivil },
  { pattern: /plumb|pipe|drain|tank|bath|water(?!proof)|leak/i, asset: iconCatPlumbing },
  { pattern: /hvac|air[\s_-]*cond|\bac\b|climate|cooling/i, asset: iconCatHvac },
  { pattern: /wood|carpent|cabinet|furniture|\bsaw\b/i, asset: iconCatWoodwork },
  { pattern: /appliance|fridge|refrigerator|washing|microwave|oven/i, asset: iconCatAppliance },
  { pattern: /paint|finish|roller/i, asset: iconCatPainting },
  { pattern: /clean|sanit|janitor|sparkle/i, asset: iconCatCleaning },
  { pattern: /cctv|camera|alarm|surveillance|doorbell/i, asset: iconCatCctv },
  { pattern: /garden|landscap|lawn|tree|plant/i, asset: iconCatGardening },
  { pattern: /shield|safety|security|pest|protect/i, asset: iconCatSafety },
  { pattern: /beauty|salon|bridal|makeup|dryer/i, asset: iconCatBeauty },
  { pattern: /barber|scissor|comb|groom|haircut/i, asset: iconCatBarbering },
  { pattern: /wellness|spa|massage|fitness|yoga|lotus/i, asset: iconCatWellness },
  { pattern: /\bit\b|computer|laptop|network|tech|software/i, asset: iconCatItTech },
  { pattern: /mov|relocat|pack|assembl|transport|delivery|courier/i, asset: iconCatMoving },
  { pattern: /photo|video|event|media|film/i, asset: iconCatVideo },
]

export function resolveCategoryIconAsset(category) {
  if (!category) return iconCatSafety
  const explicitKey = String(category.icon || '').trim().toLowerCase()
  if (explicitKey && CATEGORY_ICON_BY_KEY[explicitKey]) {
    return CATEGORY_ICON_BY_KEY[explicitKey]
  }
  const haystack = `${category.slug || ''} ${category.name || ''}`
  const hit = CATEGORY_ICON_MATCHERS.find((entry) => entry.pattern.test(haystack))
  return hit ? hit.asset : iconCatSafety
}

export function computeListingPayoutBreakdown({
  basePrice = 0,
  addOns = [],
  selectedAddOnIds = null,
  commissionRate = 0.1,
} = {}) {
  const safeBase = Math.max(0, Number.isFinite(Number(basePrice)) ? Number(basePrice) : 0)
  const selectedSet = Array.isArray(selectedAddOnIds) ? new Set(selectedAddOnIds) : null

  let addOnsTotal = 0
  let addOnsDurationMin = 0
  if (Array.isArray(addOns) && selectedSet && selectedSet.size > 0) {
    for (const item of addOns) {
      if (item && item.active !== false && selectedSet.has(item.addOnId)) {
        addOnsTotal += Math.max(0, Number(item.extraPrice || 0))
        addOnsDurationMin += Math.max(0, Number(item.extraDurationMin || 0))
      }
    }
  }

  const normalizedRate = Math.min(
    1,
    Math.max(0, Number.isFinite(Number(commissionRate)) ? Number(commissionRate) : 0.1),
  )
  const customerTotal = Number((safeBase + addOnsTotal).toFixed(2))
  const platformFee = Number((customerTotal * normalizedRate).toFixed(2))
  const providerNetPayout = Number(Math.max(0, customerTotal - platformFee).toFixed(2))
  const rawPct = Number((normalizedRate * 100).toFixed(2))
  const commissionPctLabel = `${rawPct % 1 === 0 ? rawPct.toFixed(0) : rawPct}%`
  const providerSharePct = Math.max(0, Math.min(100, Math.round((1 - normalizedRate) * 100)))

  return {
    baseAmount: Number(safeBase.toFixed(2)),
    addOnsAmount: Number(addOnsTotal.toFixed(2)),
    addOnsDurationMin,
    customerTotal,
    commissionRate: normalizedRate,
    commissionPctLabel,
    platformFee,
    providerNetPayout,
    providerSharePct,
  }
}

export const SRI_LANKA_PROVINCES_FALLBACK = Object.freeze([
  {
    name: 'Western Province',
    districts: [
      { name: 'Colombo', province: 'Western Province', latitude: 6.9271, longitude: 79.8612, defaultZoom: 12 },
      { name: 'Gampaha', province: 'Western Province', latitude: 7.0873, longitude: 80.0144, defaultZoom: 12 },
      { name: 'Kalutara', province: 'Western Province', latitude: 6.5854, longitude: 79.9607, defaultZoom: 12 },
    ],
  },
  {
    name: 'Central Province',
    districts: [
      { name: 'Kandy', province: 'Central Province', latitude: 7.2906, longitude: 80.6337, defaultZoom: 12 },
      { name: 'Matale', province: 'Central Province', latitude: 7.4675, longitude: 80.6234, defaultZoom: 12 },
      { name: 'Nuwara Eliya', province: 'Central Province', latitude: 6.9497, longitude: 80.7891, defaultZoom: 12 },
    ],
  },
  {
    name: 'Southern Province',
    districts: [
      { name: 'Galle', province: 'Southern Province', latitude: 6.0535, longitude: 80.221, defaultZoom: 12 },
      { name: 'Matara', province: 'Southern Province', latitude: 5.9549, longitude: 80.555, defaultZoom: 12 },
      { name: 'Hambantota', province: 'Southern Province', latitude: 6.1241, longitude: 81.1185, defaultZoom: 12 },
    ],
  },
  {
    name: 'Northern Province',
    districts: [
      { name: 'Jaffna', province: 'Northern Province', latitude: 9.6615, longitude: 80.0255, defaultZoom: 12 },
      { name: 'Kilinochchi', province: 'Northern Province', latitude: 9.3803, longitude: 80.377, defaultZoom: 12 },
      { name: 'Mannar', province: 'Northern Province', latitude: 8.981, longitude: 79.9044, defaultZoom: 12 },
      { name: 'Vavuniya', province: 'Northern Province', latitude: 8.7514, longitude: 80.4971, defaultZoom: 12 },
      { name: 'Mullaitivu', province: 'Northern Province', latitude: 9.2671, longitude: 80.8142, defaultZoom: 12 },
    ],
  },
  {
    name: 'Eastern Province',
    districts: [
      { name: 'Batticaloa', province: 'Eastern Province', latitude: 7.731, longitude: 81.6747, defaultZoom: 12 },
      { name: 'Ampara', province: 'Eastern Province', latitude: 7.2975, longitude: 81.682, defaultZoom: 12 },
      { name: 'Trincomalee', province: 'Eastern Province', latitude: 8.5874, longitude: 81.2152, defaultZoom: 12 },
    ],
  },
  {
    name: 'North Western Province',
    districts: [
      { name: 'Kurunegala', province: 'North Western Province', latitude: 7.4863, longitude: 80.3623, defaultZoom: 12 },
      { name: 'Puttalam', province: 'North Western Province', latitude: 8.0362, longitude: 79.8283, defaultZoom: 12 },
    ],
  },
  {
    name: 'North Central Province',
    districts: [
      { name: 'Anuradhapura', province: 'North Central Province', latitude: 8.3114, longitude: 80.4037, defaultZoom: 12 },
      { name: 'Polonnaruwa', province: 'North Central Province', latitude: 7.9403, longitude: 81.0188, defaultZoom: 12 },
    ],
  },
  {
    name: 'Uva Province',
    districts: [
      { name: 'Badulla', province: 'Uva Province', latitude: 6.9934, longitude: 81.055, defaultZoom: 12 },
      { name: 'Monaragala', province: 'Uva Province', latitude: 6.8728, longitude: 81.3507, defaultZoom: 12 },
    ],
  },
  {
    name: 'Sabaragamuwa Province',
    districts: [
      { name: 'Ratnapura', province: 'Sabaragamuwa Province', latitude: 6.6828, longitude: 80.3992, defaultZoom: 12 },
      { name: 'Kegalle', province: 'Sabaragamuwa Province', latitude: 7.2513, longitude: 80.3464, defaultZoom: 12 },
    ],
  },
])

function createServicePreviewArt(label, accentHex, bgHex) {
  const safeLabel = String(label || 'Service')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 380"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="${bgHex}"/><stop offset="100%" stop-color="#0f172a"/></linearGradient></defs><rect width="640" height="380" fill="url(#g)"/><circle cx="540" cy="70" r="95" fill="${accentHex}" opacity="0.22"/><circle cx="110" cy="310" r="115" fill="${accentHex}" opacity="0.16"/><rect x="44" y="248" width="128" height="34" rx="17" fill="${accentHex}" opacity="0.92"/><text x="108" y="270" text-anchor="middle" fill="#ffffff" font-family="system-ui,sans-serif" font-size="14" font-weight="700">LOCALSERVE PRO</text><text x="44" y="180" fill="#ffffff" font-family="system-ui,sans-serif" font-size="30" font-weight="700">${safeLabel}</text><text x="44" y="216" fill="#cbd5e1" font-family="system-ui,sans-serif" font-size="16">Verified Local Trade Portfolio</text></svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

export const DEFAULT_PORTFOLIO_THUMBNAILS = Object.freeze({
  plumbing: createServicePreviewArt('Plumbing & Pipe Leak Repair', '#0f766e', '#134e4a'),
  electrical: createServicePreviewArt('Electrical & Breaker Wiring', '#0284c7', '#1e293b'),
  hvac: createServicePreviewArt('Split AC Chemical Wash', '#0d9488', '#0f2744'),
  cleaning: createServicePreviewArt('Water Tank & Home Cleaning', '#16a34a', '#14532d'),
})

function createSeedListings() {
  return [
    {
      id: 'lst-1001',
      providerId: 'prov-nimal',
      categoryId: 'cat-leak-repair',
      categoryName: 'Plumbing & Water Systems',
      subcategoryName: 'Emergency Leak Repair',
      parentCategoryId: 'cat-plumbing',
      title: 'Emergency Pipe Leak Repair & Waterline Diagnostic',
      description:
        'Comprehensive on-site emergency water pipe leakage diagnostic and immediate temporary sealing. Includes pressure isolation checks, acoustic listening detection for concealed masonry pipes, and full transparent quotation before permanent replacement.',
      pricingModel: 'FIXED',
      basePrice: 2800,
      durationMin: 90,
      executionModel: 'ON_SITE',
      district: 'Colombo',
      baseCity: 'Colombo 05 (Havelock Town)',
      location: { longitude: 79.8612, latitude: 6.9271 },
      coverageRadiusKm: 15,
      serviceAreas: ['Colombo 01-15', 'Dehiwala', 'Mount Lavinia', 'Battaramulla'],
      images: ['https://cdn.localserve.lk/listings/lst-1001-cover.jpg'],
      coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1001-cover.jpg',
      addOns: [
        {
          addOnId: 'ao-1',
          title: 'Emergency Night Callout',
          description: 'Expedited response outside typical daylight business hours (8 PM - 6 AM).',
          extraPrice: 1500,
          extraDurationMin: 0,
          active: true,
        },
        {
          addOnId: 'ao-2',
          title: 'Heavy Duty CPVC Pipe Supply',
          description: 'Includes high-pressure CPVC fittings and solvent weld compound.',
          extraPrice: 1200,
          extraDurationMin: 30,
          active: true,
        },
      ],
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
      id: 'lst-1002',
      providerId: 'prov-nimal',
      categoryId: 'cat-breaker',
      categoryName: 'Electrical & Wiring',
      subcategoryName: 'Circuit Breaker & Wiring',
      parentCategoryId: 'cat-electrical',
      title: 'Home Circuit Breaker & Distribution Board Wiring',
      description:
        'Safe diagnosis and replacement of tripping MCBs, RCCBs, and overloaded domestic sub-circuits. Tested for earth leakage compliance with full load balancing report.',
      pricingModel: 'FIXED',
      basePrice: 3500,
      durationMin: 90,
      executionModel: 'ON_SITE',
      district: 'Colombo',
      baseCity: 'Nugegoda',
      location: { longitude: 79.8891, latitude: 6.8649 },
      coverageRadiusKm: 20,
      serviceAreas: ['Nugegoda', 'Maharagama', 'Kotte'],
      images: ['https://cdn.localserve.lk/listings/lst-1002-cover.jpg'],
      coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1002-cover.jpg',
      addOns: [
        {
          addOnId: 'ao-3',
          title: 'Surge Protector Installation',
          description: 'Supply & fit Type-2 single-phase surge arrestor.',
          extraPrice: 2200,
          extraDurationMin: 45,
          active: true,
        },
      ],
      status: 'ACTIVE',
      availableForBooking: true,
      categoryActive: true,
      activeAddOnCount: 1,
      moderationFlags: [],
      ratingAvg: 4.9,
      ratingCount: 29,
      createdAt: '2026-11-15T11:20:00Z',
      updatedAt: '2026-11-18T08:30:00Z',
    },
    {
      id: 'lst-1003',
      providerId: 'prov-nimal',
      categoryId: 'cat-ac-wash',
      categoryName: 'Air Conditioning & HVAC',
      subcategoryName: 'Split AC Chemical Wash',
      parentCategoryId: 'cat-hvac',
      title: 'Inverter Split AC Deep Chemical Wash & Coil Flush',
      description:
        'Complete indoor evaporator and outdoor condenser high-pressure chemical wash using waterproof jacket containment, drain line vacuum flush, and airflow temperature check.',
      pricingModel: 'HOURLY',
      basePrice: 2400,
      durationMin: 60,
      executionModel: 'ON_SITE',
      district: 'Gampaha',
      baseCity: 'Wattala',
      location: { longitude: 79.8919, latitude: 6.9892 },
      coverageRadiusKm: 18,
      serviceAreas: ['Wattala', 'Kelaniya', 'Negombo Road'],
      images: ['https://cdn.localserve.lk/listings/lst-1003-cover.jpg'],
      coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1003-cover.jpg',
      addOns: [],
      status: 'ACTIVE',
      availableForBooking: true,
      categoryActive: true,
      activeAddOnCount: 0,
      moderationFlags: [],
      ratingAvg: 4.8,
      ratingCount: 18,
      createdAt: '2026-11-14T14:00:00Z',
      updatedAt: '2026-11-17T16:40:00Z',
    },
    {
      id: 'lst-1004',
      providerId: 'prov-nimal',
      categoryId: 'cat-tank-motor',
      categoryName: 'Plumbing & Water Systems',
      subcategoryName: 'Water Tank & Motor Service',
      parentCategoryId: 'cat-plumbing',
      title: 'Overhead Water Tank Sterilization & Pressure Pump Tune-up',
      description:
        'High-pressure scrubbing, sludge drainage, food-grade chlorination flush, float valve calibration, and domestic booster pump air-lock bleeding.',
      pricingModel: 'FIXED',
      basePrice: 4200,
      durationMin: 150,
      executionModel: 'ON_SITE',
      district: 'Colombo',
      baseCity: 'Dehiwala',
      location: { longitude: 79.8654, latitude: 6.8511 },
      coverageRadiusKm: 12,
      serviceAreas: ['Dehiwala', 'Wellawatte', 'Ratmalana'],
      images: ['https://cdn.localserve.lk/listings/lst-1004-cover.jpg'],
      coverImageUrl: 'https://cdn.localserve.lk/listings/lst-1004-cover.jpg',
      addOns: [],
      status: 'PAUSED',
      availableForBooking: false,
      categoryActive: true,
      activeAddOnCount: 0,
      moderationFlags: [],
      ratingAvg: 4.7,
      ratingCount: 11,
      createdAt: '2026-11-12T09:10:00Z',
      updatedAt: '2026-11-17T12:15:00Z',
    },
    {
      id: 'lst-1005',
      providerId: 'prov-nimal',
      categoryId: 'cat-pipe-drain',
      categoryName: 'Plumbing & Water Systems',
      subcategoryName: 'Drainage & Sewer Cleaning',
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
      serviceAreas: ['Colombo 03', 'Colombo 07', 'Borella'],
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
}

function readLocalListings() {
  try {
    const raw = window.sessionStorage?.getItem(LOCAL_STORAGE_KEY)
    if (raw) {
      const parsed = JSON.parse(raw)
      if (Array.isArray(parsed)) {
        return parsed
      }
    }
  } catch {
    // Fallback to seed data
  }
  const seeded = createSeedListings()
  writeLocalListings(seeded)
  return seeded
}

function writeLocalListings(listings) {
  try {
    window.sessionStorage?.setItem(LOCAL_STORAGE_KEY, JSON.stringify(listings))
  } catch {
    // Storage write unavailable
  }
}

export function resetLocalListingsDemoStore() {
  const seeded = createSeedListings()
  writeLocalListings(seeded)
  return seeded
}

function sortListingsItems(items, sortBy = 'newest') {
  const copy = [...items]
  copy.sort((a, b) => {
    if (sortBy === 'price_asc') return Number(a.basePrice || 0) - Number(b.basePrice || 0)
    if (sortBy === 'price_desc') return Number(b.basePrice || 0) - Number(a.basePrice || 0)
    if (sortBy === 'rating_desc') return Number(b.ratingAvg || 0) - Number(a.ratingAvg || 0)
    return new Date(b.updatedAt || b.createdAt || 0).getTime() - new Date(a.updatedAt || a.createdAt || 0).getTime()
  })
  return copy
}

/**
 * Mirrors backend ListingContentScreeningService rules (FR-LIST-006 / BR-011)
 * to warn providers before submission if prohibited phone numbers, emails, or external links appear.
 */
export function screenListingContent({ title = '', description = '', addOns = [] } = {}) {
  const parts = [title, description]
  if (Array.isArray(addOns)) {
    addOns.forEach((item) => {
      if (item?.title) parts.push(item.title)
      if (item?.description) parts.push(item.description)
    })
  }
  const combined = parts.join(' ').trim()
  if (!combined) {
    return { flagged: false, reasons: [] }
  }

  const normalized = combined
    .normalize('NFKC')
    .replace(/[\u200B-\u200D\uFEFF\u00AD]/g, '')

  const reasons = []
  const phoneCandidate = normalized
    .replace(/(?<=\d)[\s.\-_()/]+(?=\d)/g, '')
    .replace(/(?<=\+94)[\s.\-_()/]+(?=\d)/g, '')

  if (
    /(?<!\d)(?:(?:\+|00)?94|0)(?:7[01245678]|11|2[134567]|3[1-8]|4[157]|5[12457]|6[3567]|81|91)\d{7}(?!\d)/.test(
      phoneCandidate,
    )
  ) {
    reasons.push('Direct phone numbers are prohibited in listing descriptions.')
  }

  const emailCandidate = normalized
    .replace(/(?:\s*\[\s*at\s*\]\s*|\s*\(\s*at\s*\)\s*|\s*\{\s*at\s*\}\s*|\s+at\s+)/gi, '@')
    .replace(/(?:\s*\[\s*dot\s*\]\s*|\s*\(\s*dot\s*\)\s*|\s*\{\s*dot\s*\}\s*|\s+dot\s+)/gi, '.')

  if (/[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}/i.test(emailCandidate)) {
    reasons.push('Direct email addresses are prohibited in listing descriptions.')
  }

  if (
    /(?:https?:\/\/|www\.|wa\.me\/|chat\.whatsapp\.com|whatsapp\.com\/|t\.me\/|telegram\.me\/|facebook\.com\/|fb\.com\/|instagram\.com\/|linkedin\.com\/|whatsapp\s*(?:me|us|at|on|:|-)\s*[+\d])/i.test(
      normalized,
    )
  ) {
    reasons.push('External URLs or WhatsApp links are prohibited in listing descriptions.')
  }

  return {
    flagged: reasons.length > 0,
    reasons,
  }
}

function ensureSentencePunctuation(text) {
  const trimmed = String(text || '').trim()
  if (!trimmed) return ''
  return /[.!?]$/.test(trimmed) ? trimmed : `${trimmed}.`
}

function isFlagCoveredByReason(reasonLower, flagLower) {
  if (!reasonLower) return false
  if (reasonLower.includes(flagLower) || flagLower.includes(reasonLower)) {
    return true
  }
  const overlapTopics = [
    /\bphone\b/,
    /\be-?mail\b/,
    /\b(link|url|whatsapp|website)\b/,
  ]
  return overlapTopics.some((pattern) => pattern.test(reasonLower) && pattern.test(flagLower))
}

/**
 * Strips raw backend enum prefixes (e.g. PHONE_NUMBER_DETECTED:) and deduplicates
 * moderator reason + flags into clear, user-friendly guidance.
 */
export function formatModerationFeedback(moderationReason, moderationFlags) {
  const cleanReason = String(moderationReason || '')
    .replace(/^[A-Z0-9_]+:\s*/, '')
    .trim()
  const reasonLower = cleanReason.toLowerCase()

  const seen = new Set(reasonLower ? [reasonLower] : [])
  const cleanedFlags = []

  for (const rawFlag of moderationFlags || []) {
    const cleaned = String(rawFlag || '')
      .replace(/^[A-Z0-9_]+:\s*/, '')
      .trim()
    if (!cleaned) continue
    const flagLower = cleaned.toLowerCase()
    if (seen.has(flagLower) || isFlagCoveredByReason(reasonLower, flagLower)) {
      continue
    }
    seen.add(flagLower)
    cleanedFlags.push(cleaned)
  }

  const parts = [cleanReason, ...cleanedFlags]
    .filter(Boolean)
    .map(ensureSentencePunctuation)

  if (parts.length === 0) {
    return 'Please remove any phone numbers, emails, or external links from your listing.'
  }
  return parts.join(' ')
}

export function findNearestSriLankaDistrict(latitude, longitude, provinces = SRI_LANKA_PROVINCES_FALLBACK) {
  let best = provinces[0].districts[0]
  let bestDistSq = Number.POSITIVE_INFINITY
  provinces.forEach((prov) => {
    prov.districts.forEach((dist) => {
      const dLat = dist.latitude - latitude
      const dLng = dist.longitude - longitude
      const distSq = dLat * dLat + dLng * dLng
      if (distSq < bestDistSq) {
        bestDistSq = distSq
        best = dist
      }
    })
  })
  return best
}

function buildLocalSummary(listings) {
  return listings.reduce(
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

function resolveCategoryMetadata(categoryId, categories = FALLBACK_CATEGORIES) {
  for (const root of categories) {
    if (root.id === categoryId) {
      return {
        categoryName: root.name,
        parentCategoryId: null,
        categoryActive: Boolean(root.active),
      }
    }
    const child = (root.children || []).find((sub) => sub.id === categoryId)
    if (child) {
      return {
        categoryName: root.name,
        subcategoryName: child.name,
        parentCategoryId: root.id,
        categoryActive: Boolean(root.active) && Boolean(child.active),
      }
    }
  }
  return {
    categoryName: 'Service Category',
    parentCategoryId: null,
    categoryActive: true,
  }
}

export async function getPublicCategories(signal) {
  if (isListingFixtureMode()) {
    return { categories: FALLBACK_CATEGORIES, isFallback: true }
  }
  const response = await listingHttp.get('/categories', { signal, _skipAuth: true })
  const list = Array.isArray(response?.data) ? normalizeCategoryTree(response.data) : []
  return { categories: list, isFallback: false }
}

export async function uploadListingPhoto(file, { onProgress, signal } = {}) {
  if (isListingFixtureMode()) {
    if (typeof onProgress === 'function') {
      onProgress(100)
    }
    const ext = file?.type === 'image/png' ? 'png' : file?.type === 'image/webp' ? 'webp' : 'jpg'
    return {
      uploaded: {
        publicId: `fixture-${Date.now()}`,
        secureUrl: `https://res.cloudinary.com/localserve/image/upload/v1/listings/fixture-${Date.now()}.${ext}`,
        fileName: file?.name || `portfolio.${ext}`,
        contentType: file?.type || 'image/jpeg',
        sizeBytes: file?.size || 0,
      },
      isFallback: true,
    }
  }

  const formData = new FormData()
  formData.append('file', file)

  const response = await listingHttp.post('/listings/media/upload', formData, {
    signal,
    onUploadProgress: (progressEvent) => {
      if (typeof onProgress === 'function' && progressEvent?.total) {
        const pct = Math.min(99, Math.round((progressEvent.loaded / progressEvent.total) * 100))
        onProgress(pct)
      }
    },
  })
  if (typeof onProgress === 'function') {
    onProgress(100)
  }
  return { uploaded: response.data, isFallback: false }
}

export async function deleteListingMedia(publicId, signal) {
  const trimmed = String(publicId || '').trim()
  if (!trimmed) {
    return { deleted: false, isFallback: isListingFixtureMode() }
  }
  if (isListingFixtureMode()) {
    return { deleted: true, isFallback: true }
  }
  await listingHttp.delete('/listings/media', {
    params: { publicId: trimmed },
    signal,
  })
  return { deleted: true, isFallback: false }
}

export async function getDistrictLocations(signal) {
  if (isListingFixtureMode()) {
    return { provinces: SRI_LANKA_PROVINCES_FALLBACK, isFallback: true }
  }
  try {
    const response = await listingHttp.get('/listings/locations/districts', { signal })
    if (Array.isArray(response?.data) && response.data.length > 0) {
      return { provinces: response.data, isFallback: false }
    }
  } catch (error) {
    if (isListingRequestCanceled(error)) {
      throw error
    }
  }
  return { provinces: SRI_LANKA_PROVINCES_FALLBACK, isFallback: true }
}

export async function getMyListingsSummary(signal) {
  if (isListingFixtureMode()) {
    const items = readLocalListings()
    return { summary: buildLocalSummary(items), isFallback: true }
  }
  const response = await listingHttp.get('/listings/me/summary', { signal })
  return { summary: response.data, isFallback: false }
}

export async function getMyListings(
  { status = 'ALL', search = '', page = 0, size = 8, sortBy = 'newest', categoryInactiveOnly = false } = {},
  signal,
) {
  if (isListingFixtureMode()) {
    let filtered = [...readLocalListings()]
    if (categoryInactiveOnly) {
      filtered = filtered.filter((item) => item.categoryActive === false)
    } else if (status && status !== 'ALL') {
      filtered = filtered.filter((item) => item.status === status)
    }

    const q = search.trim().toLowerCase()
    if (q) {
      filtered = filtered.filter(
        (item) =>
          item.title.toLowerCase().includes(q) ||
          (item.categoryName || '').toLowerCase().includes(q) ||
          (item.district || '').toLowerCase().includes(q) ||
          (item.baseCity || '').toLowerCase().includes(q),
      )
    }

    filtered = sortListingsItems(filtered, sortBy)
    const totalElements = filtered.length
    const totalPages = Math.max(1, Math.ceil(totalElements / size))
    const safePage = Math.min(page, totalPages - 1)
    const content = filtered.slice(safePage * size, safePage * size + size)

    return {
      pageData: {
        content,
        totalElements,
        totalPages,
        number: safePage,
        size,
      },
      isFallback: true,
    }
  }

  const params = { page, size }
  if (categoryInactiveOnly) {
    params.categoryInactive = true
  } else if (status && status !== 'ALL') {
    params.status = status
  }
  if (search.trim()) {
    params.search = search.trim()
  }
  if (sortBy === 'price_asc') params.sort = 'basePrice,asc'
  else if (sortBy === 'price_desc') params.sort = 'basePrice,desc'
  else if (sortBy === 'rating_desc') params.sort = 'ratingAvg,desc'
  else params.sort = 'updatedAt,desc'

  const response = await listingHttp.get('/listings/me', { params, signal })
  const content = Array.isArray(response?.data?.content) ? response.data.content : []

  return {
    pageData: {
      content,
      totalElements: response?.data?.totalElements ?? content.length,
      totalPages: Math.max(1, response?.data?.totalPages ?? 1),
      number: response?.data?.number ?? page,
      size: response?.data?.size ?? size,
    },
    isFallback: false,
  }
}

export async function getListingById(id, signal) {
  if (isListingFixtureMode()) {
    const found = readLocalListings().find((item) => item.id === id)
    if (!found) {
      const notFoundError = new Error('Listing not found')
      notFoundError.status = 404
      notFoundError.code = 'LISTING_NOT_FOUND'
      throw notFoundError
    }
    return { listing: found, isFallback: true }
  }
  const response = await listingHttp.get(`/listings/${id}`, { signal })
  return { listing: response.data, isFallback: false }
}

export async function createListing(payload, categories = FALLBACK_CATEGORIES) {
  if (isListingFixtureMode()) {
    const screening = screenListingContent({
      title: payload.title,
      description: payload.description,
      addOns: payload.addOns,
    })
    const catMeta = resolveCategoryMetadata(payload.categoryId, categories)
    const now = new Date().toISOString()
    const nextStatus = payload.saveAsDraft ? 'DRAFT' : screening.flagged ? 'FLAGGED' : 'ACTIVE'
    const newListing = {
      id: `lst-${Date.now()}`,
      providerId: 'prov-nimal',
      categoryId: payload.categoryId,
      categoryName: catMeta.categoryName,
      subcategoryName: catMeta.subcategoryName,
      parentCategoryId: catMeta.parentCategoryId,
      title: payload.title,
      description: payload.description || '',
      pricingModel: payload.pricingModel || 'FIXED',
      basePrice: Number(payload.basePrice || 0),
      durationMin: Number(payload.durationMin || 60),
      executionModel: payload.executionModel || 'ON_SITE',
      district: payload.district,
      baseCity: payload.baseCity || payload.district,
      location: payload.location || { longitude: 79.8612, latitude: 6.9271 },
      coverageRadiusKm: Number(payload.coverageRadiusKm ?? 15),
      serviceAreas: Array.isArray(payload.serviceAreas) ? payload.serviceAreas : [],
      images:
        Array.isArray(payload.images) && payload.images.length > 0
          ? payload.images
          : ['https://cdn.localserve.lk/listings/default-cover-plumbing.jpg'],
      coverImageUrl:
        payload.coverImageUrl ||
        payload.images?.[0] ||
        'https://cdn.localserve.lk/listings/default-cover-plumbing.jpg',
      addOns: Array.isArray(payload.addOns) ? payload.addOns : [],
      status: nextStatus,
      availableForBooking: nextStatus === 'ACTIVE' && catMeta.categoryActive,
      categoryActive: catMeta.categoryActive,
      activeAddOnCount: (payload.addOns || []).filter((a) => a.active !== false).length,
      moderationFlags: screening.reasons,
      ratingAvg: 0,
      ratingCount: 0,
      createdAt: now,
      updatedAt: now,
    }
    const existing = readLocalListings()
    writeLocalListings([newListing, ...existing])
    return { listing: newListing, isFallback: true }
  }

  const response = await listingHttp.post('/listings', payload)
  return { listing: response.data, isFallback: false }
}

export async function updateListing(id, payload, categories = FALLBACK_CATEGORIES) {
  if (isListingFixtureMode()) {
    const screening = screenListingContent({
      title: payload.title,
      description: payload.description,
      addOns: payload.addOns,
    })
    const catMeta = resolveCategoryMetadata(payload.categoryId, categories)
    const now = new Date().toISOString()
    const existing = readLocalListings()
    const index = existing.findIndex((item) => item.id === id)
    if (index === -1) {
      const notFoundError = new Error('Listing not found')
      notFoundError.status = 404
      notFoundError.code = 'LISTING_NOT_FOUND'
      throw notFoundError
    }

    const current = existing[index]
    const nextStatus = payload.saveAsDraft
      ? 'DRAFT'
      : screening.flagged
        ? 'FLAGGED'
        : current.status === 'DRAFT'
          ? 'ACTIVE'
          : current.status

    const updated = {
      ...current,
      ...payload,
      categoryName: catMeta.categoryName,
      subcategoryName: catMeta.subcategoryName,
      parentCategoryId: catMeta.parentCategoryId,
      basePrice: Number(payload.basePrice ?? current.basePrice ?? 0),
      durationMin: Number(payload.durationMin ?? current.durationMin ?? 60),
      status: nextStatus,
      categoryActive: catMeta.categoryActive,
      availableForBooking: nextStatus === 'ACTIVE' && catMeta.categoryActive,
      activeAddOnCount: (payload.addOns || []).filter((a) => a.active !== false).length,
      moderationFlags: screening.reasons,
      updatedAt: now,
    }
    const nextList = [...existing]
    nextList[index] = updated
    writeLocalListings(nextList)
    return { listing: updated, isFallback: true }
  }

  const response = await listingHttp.put(`/listings/${id}`, payload)
  return { listing: response.data, isFallback: false }
}

export async function updateListingStatus(id, { status, reason } = {}) {
  if (isListingFixtureMode()) {
    const existing = readLocalListings()
    const index = existing.findIndex((item) => item.id === id)
    if (index === -1) {
      const notFoundError = new Error('Listing not found')
      notFoundError.status = 404
      notFoundError.code = 'LISTING_NOT_FOUND'
      throw notFoundError
    }
    const current = existing[index]
    const updated = {
      ...current,
      status,
      availableForBooking: status === 'ACTIVE' && current.categoryActive !== false,
      updatedAt: new Date().toISOString(),
    }
    const nextList = [...existing]
    nextList[index] = updated
    writeLocalListings(nextList)
    return { listing: updated, isFallback: true }
  }

  const response = await listingHttp.patch(`/listings/${id}/status`, { status, reason })
  return { listing: response.data, isFallback: false }
}
