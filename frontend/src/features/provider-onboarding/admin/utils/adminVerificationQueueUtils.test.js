
import { describe, expect, it } from 'vitest'

import {
  PAGE_SIZE,
  buildCategoryNameMap,
  countReviewStatuses,
  filterAndSortReviewQueue,
  formatCategoryNames,
  formatSubmittedDate,
} from './adminVerificationQueueUtils'

const records = [
  {
    providerId: 'p-1',
    displayName: 'Himaya Services',
    email: 'himaya@example.com',
    providerType: 'INDIVIDUAL',
    status: 'SUBMITTED',
    submittedAt: '2026-10-21T10:00:00Z',
  },
  {
    providerId: 'p-2',
    displayName: 'ABC Electrical',
    email: 'abc@example.com',
    providerType: 'BUSINESS',
    status: 'UNDER_REVIEW',
    submittedAt: '2026-10-20T10:00:00Z',
  },
  {
    providerId: 'p-3',
    displayName: 'Apex Cleaning',
    email: 'apex@example.com',
    providerType: 'BUSINESS',
    status: 'RESUBMISSION_REQUESTED',
    submittedAt: '2026-10-18T10:00:00Z',
  },
]

describe('WP02 Admin verification queue utilities', () => {
  it('counts all supported review queue statuses', () => {
    expect(countReviewStatuses(records)).toEqual({
      SUBMITTED: 1,
      UNDER_REVIEW: 1,
      RESUBMISSION_REQUESTED: 1,
      APPROVED: 0,
      REJECTED: 0,
    })
  })

  it('searches provider names without case sensitivity', () => {
    const result = filterAndSortReviewQueue(records, {
      search: 'HIMAYA',
    })

    expect(result.map((item) => item.providerId)).toEqual(['p-1'])
  })

  it('searches provider email addresses', () => {
    const result = filterAndSortReviewQueue(records, {
      search: 'abc@example.com',
    })

    expect(result.map((item) => item.providerId)).toEqual(['p-2'])
  })

  it('filters resubmission-requested cases', () => {
    const result = filterAndSortReviewQueue(records, {
      status: 'RESUBMISSION_REQUESTED',
    })

    expect(result.map((item) => item.providerId)).toEqual(['p-3'])
  })

  it('filters by provider type', () => {
    const result = filterAndSortReviewQueue(records, {
      providerType: 'INDIVIDUAL',
    })

    expect(result.map((item) => item.providerId)).toEqual(['p-1'])
  })

  it('combines multiple filters correctly', () => {
    const result = filterAndSortReviewQueue(records, {
      status: 'UNDER_REVIEW',
      providerType: 'BUSINESS',
      search: 'electrical',
    })

    expect(result.map((item) => item.providerId)).toEqual(['p-2'])
  })

  it('sorts newest submissions first', () => {
    const result = filterAndSortReviewQueue(records)

    expect(result.map((item) => item.providerId)).toEqual([
      'p-1', 'p-2', 'p-3',
    ])
  })

  it('sorts oldest submissions first', () => {
    const result = filterAndSortReviewQueue(records, {
      sort: 'OLDEST',
    })

    expect(result.map((item) => item.providerId)).toEqual([
      'p-3', 'p-2', 'p-1',
    ])
  })

  it('sorts provider names alphabetically', () => {
    const result = filterAndSortReviewQueue(records, {
      sort: 'NAME_ASC',
    })

    expect(result.map((item) => item.displayName)).toEqual([
      'ABC Electrical',
      'Apex Cleaning',
      'Himaya Services',
    ])
  })

  it('does not mutate the original queue', () => {
    const originalOrder = records.map((item) => item.providerId)

    filterAndSortReviewQueue(records, { sort: 'NAME_ASC' })

    expect(records.map((item) => item.providerId)).toEqual(
      originalOrder,
    )
  })

  it('maps existing Catalog category IDs to actual names', () => {
    const names = buildCategoryNameMap([
      { id: 'cat-1', name: 'Home Cleaning' },
      { id: 'cat-2', name: 'Electrical Services' },
    ])

    expect(
      formatCategoryNames(['cat-1', 'cat-2'], names),
    ).toBe('Home Cleaning, Electrical Services')
  })

  it('maps nested subcategory IDs to their actual names', () => {
    const names = buildCategoryNameMap([
      {
        id: 'cat-electric',
        name: 'Electric',
        subcategories: [
          {
            id: 'cat-wiring',
            name: 'Wiring',
          },
          {
            id: 'cat-repairs',
            name: 'Electrical Repairs',
          },
        ],
      },
    ])

    expect(
      formatCategoryNames(
        ['cat-electric', 'cat-wiring', 'cat-repairs'],
        names,
      ),
    ).toBe('Electric, Wiring, Electrical Repairs')
  })

  it('maps nested categories from a wrapped Catalog response', () => {
    const names = buildCategoryNameMap({
      data: [
        {
          id: 'cat-cleaning',
          name: 'Cleaning Services',
          subcategories: [
            {
              id: 'cat-home-cleaning',
              name: 'Home Cleaning',
              subcategories: [
                {
                  id: 'cat-deep-cleaning',
                  name: 'Deep Cleaning',
                },
              ],
            },
          ],
        },
      ],
    })

    expect(
      formatCategoryNames(
        ['cat-cleaning', 'cat-home-cleaning', 'cat-deep-cleaning'],
        names,
      ),
    ).toBe('Cleaning Services, Home Cleaning, Deep Cleaning')

    expect(
      formatCategoryNames(['unknown-id'], names),
    ).toBe('1 category unavailable')
  })

  it('does not invent missing category names', () => {
    expect(
      formatCategoryNames(['unknown-id'], new Map()),
    ).toBe('1 category unavailable')
  })

  it('formats submission dates consistently', () => {
    expect(formatSubmittedDate('2026-10-21T10:00:00Z'))
      .toBe('21 Oct 2026')

    expect(formatSubmittedDate(null)).toBe('—')
  })

  it('uses eight records per page as designed', () => {
    expect(PAGE_SIZE).toBe(8)
  })
})
