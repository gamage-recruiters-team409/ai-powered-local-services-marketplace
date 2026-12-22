// @vitest-environment jsdom
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen } from '@testing-library/react'

import CompletionDetailsModal from '../components/CompletionDetailsModal'
import MarkCompletedModal from '../components/MarkCompletedModal'
import RaiseIssueModal from '../components/RaiseIssueModal'
import ReportNoShowModal from '../components/ReportNoShowModal'
import StartServiceModal from '../components/StartServiceModal'
import { bookingLabel } from '../utils/completionUtils'

// These screen tests open dialogs; slower PCs need more than the 5 s default.
vi.setConfig({ testTimeout: 20000 })

// jsdom does not implement <dialog>.showModal()/close(); the shared Modal needs them.
beforeAll(() => {
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', '') }
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open') }
  }
})

afterEach(() => cleanup())

// What ServiceCompletionCard passes when the booking page gives only the required props (QA WP05-OBS-005)
const now = new Date('2026-12-16T10:00:00Z')
const minimal = { id: 'bk-1', status: 'CONFIRMED', slotStart: '2026-12-16T05:00:00Z', slotEnd: '2026-12-16T07:00:00Z' }
const full = { ...minimal, ref: 'BK-1024', title: 'Deep house cleaning', customerName: 'Nimal Perera' }
const noop = () => {}

const noUndefined = () => expect(document.body.textContent).not.toMatch(/undefined/)

describe('WP05-OBS-005: completion dialogs without the optional booking details', () => {
  it('bookingLabel leaves out the parts that are missing', () => {
    expect(bookingLabel(full, full.title)).toBe('Booking #BK-1024 · Deep house cleaning')
    expect(bookingLabel(minimal, minimal.title)).toBeUndefined()
    expect(bookingLabel(minimal, 'today, 10:30 – 12:30')).toBe('today, 10:30 – 12:30')
    expect(bookingLabel(undefined)).toBeUndefined()
  })

  it('S01 Start service shows no "#undefined" without a booking reference', () => {
    render(<StartServiceModal isOpen onClose={noop} onConfirm={noop} booking={minimal} />)
    expect(screen.getByText('Start this service?')).toBeTruthy()
    noUndefined()
  })

  it('S01 Start service shows the reference, title and customer when the page passes them', () => {
    render(<StartServiceModal isOpen onClose={noop} onConfirm={noop} booking={full} />)
    expect(screen.getByText('Deep house cleaning')).toBeTruthy()
    expect(screen.getByText(/#BK-1024 · .* · Nimal Perera/)).toBeTruthy()
  })

  it('S02 Mark completed, S05 Raise issue, S06 No-show and S03 Details show no "undefined"', () => {
    render(
      <>
        <MarkCompletedModal isOpen onClose={noop} onSubmit={noop} booking={minimal} />
        <RaiseIssueModal isOpen onClose={noop} onSubmit={noop} booking={minimal} />
        <ReportNoShowModal isOpen onClose={noop} onSubmit={noop} booking={minimal} now={now} />
        <CompletionDetailsModal isOpen onClose={noop} booking={minimal} completion={{ startedAt: '2026-12-16T05:05:00Z' }} />
      </>,
    )
    noUndefined()
  })

  it('S02 Mark completed shows "Booking #ref · title" when the page passes them', () => {
    render(<MarkCompletedModal isOpen onClose={noop} onSubmit={noop} booking={full} />)
    expect(screen.getByText('Booking #BK-1024 · Deep house cleaning')).toBeTruthy()
  })
})
