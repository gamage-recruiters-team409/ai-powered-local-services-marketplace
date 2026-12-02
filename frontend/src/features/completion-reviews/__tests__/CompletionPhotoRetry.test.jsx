// @vitest-environment jsdom
// PR #89 F4: a failed Mark Completed submit must not upload the same photos again on retry.
// Successful uploads are kept per selected file; failed ones are retried with the same upload key;
// removed or replaced files are never submitted; a new booking starts empty.
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'

import ServiceCompletionSection from '../components/ServiceCompletionSection'
import { photoFingerprint, uploadSelectedPhotos } from '../utils/completionUtils'

vi.setConfig({ testTimeout: 20000 })

beforeAll(() => {
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', '') }
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open') }
  }
  if (typeof URL.createObjectURL !== 'function') {
    URL.createObjectURL = () => 'blob:preview'
  }
  if (typeof URL.revokeObjectURL !== 'function') {
    URL.revokeObjectURL = () => {}
  }
})

afterEach(() => cleanup())

const photo = (name, content = name) => new File([content], name, { type: 'image/jpeg', lastModified: 1 })

function apiError(status, error, message) {
  const err = new Error(message)
  err.response = { status, data: { status, error, message } }
  return err
}

/** Upload API that returns ref-<file name>; selected calls can fail. */
function fakeUploads() {
  return {
    uploadCompletionPhoto: vi.fn(async (bookingId, file) => `ref-${file.name}`),
  }
}

describe('uploadSelectedPhotos (F4)', () => {
  it('partial failure: the retry uploads only the failed file, with the same key', async () => {
    const api = fakeUploads()
    api.uploadCompletionPhoto
      .mockImplementationOnce(async () => 'ref-a.jpg')
      .mockImplementationOnce(async () => { throw apiError(502, 'COMPLETION_PHOTO_UPLOAD_FAILED', 'try again') })
    const uploads = new Map()
    const a = photo('a.jpg')
    const b = photo('b.jpg')

    await expect(uploadSelectedPhotos(api, 'b-1', [a, b], uploads)).rejects.toThrow('try again')
    const failedKey = api.uploadCompletionPhoto.mock.calls[1][2]

    const refs = await uploadSelectedPhotos(api, 'b-1', [a, b], uploads)

    expect(refs).toEqual(['ref-a.jpg', 'ref-b.jpg'])
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(3)
    expect(api.uploadCompletionPhoto.mock.calls[2][1]).toBe(b)
    expect(api.uploadCompletionPhoto.mock.calls[2][2]).toBe(failedKey)
  })

  it('all uploaded: a second attempt uploads nothing and returns the same references', async () => {
    const api = fakeUploads()
    const uploads = new Map()
    const files = [photo('a.jpg'), photo('b.jpg')]

    const first = await uploadSelectedPhotos(api, 'b-1', files, uploads)
    const second = await uploadSelectedPhotos(api, 'b-1', files, uploads)

    expect(second).toEqual(first)
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
  })

  it('removed or replaced files are not submitted; only the new file is uploaded', async () => {
    const api = fakeUploads()
    const uploads = new Map()
    const a = photo('a.jpg')
    const b = photo('b.jpg')
    const c = photo('c.jpg')
    await uploadSelectedPhotos(api, 'b-1', [a, b], uploads)

    expect(await uploadSelectedPhotos(api, 'b-1', [a], uploads)).toEqual(['ref-a.jpg'])
    expect(await uploadSelectedPhotos(api, 'b-1', [a, c], uploads)).toEqual(['ref-a.jpg', 'ref-c.jpg'])
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(3)
  })

  it('every file gets its own key; the same file chosen again has the same fingerprint', () => {
    expect(photoFingerprint(photo('a.jpg'))).toBe(photoFingerprint(photo('a.jpg')))
    expect(photoFingerprint(photo('a.jpg'))).not.toBe(photoFingerprint(photo('a.jpg', 'longer content')))
  })
})

describe('Mark Completed retries on the provider card (F4)', () => {
  const NOW = new Date('2026-11-11T05:00:00Z')
  const started = { id: 'c-1', bookingId: 'b-1', startedAt: '2026-11-11T04:35:00Z', photoUrls: [] }
  const bookingFor = (id) => ({
    id, ref: 'BK-2041', title: 'Home cleaning', customerName: 'Nimal Perera',
    slotStart: '2026-11-11T04:30:00Z', slotEnd: '2026-11-11T06:30:00Z', status: 'IN_PROGRESS',
  })

  function api() {
    return {
      supportsCompletionPhotos: true,
      getCompletion: vi.fn().mockResolvedValue(started),
      uploadCompletionPhoto: vi.fn(async (bookingId, file) => `ref-${bookingId}-${file.name}`),
      markCompleted: vi.fn()
        .mockRejectedValueOnce(apiError(503, 'SERVICE_UNAVAILABLE', 'Please try again'))
        .mockResolvedValue({ ...started, markedCompletedAt: '2026-11-11T05:00:00Z' }),
    }
  }

  async function addPhotosAndSubmit(user, files) {
    await user.click(await screen.findByRole('button', { name: 'Mark Completed' }))
    await user.upload(screen.getByTestId('sc-photo-input'), files)
    await user.click(screen.getAllByRole('button', { name: 'Mark Completed' }).at(-1))
  }

  it('mark-completed fails, then succeeds: photos are uploaded once and sent again unchanged', async () => {
    const user = userEvent.setup()
    const fake = api()
    render(<ServiceCompletionSection booking={bookingFor('b-1')} api={fake} now={NOW} />)

    await addPhotosAndSubmit(user, [photo('a.jpg'), photo('b.jpg')])
    expect((await screen.findByRole('alert')).textContent).toContain('Please try again')

    await user.click(screen.getAllByRole('button', { name: 'Mark Completed' }).at(-1))

    await waitFor(() => expect(fake.markCompleted).toHaveBeenCalledTimes(2))
    expect(fake.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
    expect(fake.markCompleted.mock.calls[1][1].photoUrls).toEqual(['ref-b-1-a.jpg', 'ref-b-1-b.jpg'])
  })

  it('a photo removed after the failed submit is not sent; no photo is uploaded again', async () => {
    const user = userEvent.setup()
    const fake = api()
    render(<ServiceCompletionSection booking={bookingFor('b-1')} api={fake} now={NOW} />)

    await addPhotosAndSubmit(user, [photo('a.jpg'), photo('b.jpg')])
    await screen.findByRole('alert')
    await user.click(screen.getByRole('button', { name: 'Remove b.jpg' }))
    await user.click(screen.getAllByRole('button', { name: 'Mark Completed' }).at(-1))

    await waitFor(() => expect(fake.markCompleted).toHaveBeenCalledTimes(2))
    expect(fake.markCompleted.mock.calls[1][1].photoUrls).toEqual(['ref-b-1-a.jpg'])
    expect(fake.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
  })

  it('another booking never reuses the earlier booking\'s photo references', async () => {
    const user = userEvent.setup()
    const fake = api()
    const { rerender } = render(<ServiceCompletionSection booking={bookingFor('b-1')} api={fake} now={NOW} />)
    await addPhotosAndSubmit(user, [photo('a.jpg')])
    await screen.findByRole('alert')

    fake.markCompleted.mockResolvedValue({ ...started, bookingId: 'b-2', markedCompletedAt: '2026-11-11T05:00:00Z' })
    rerender(<ServiceCompletionSection key="b-2" booking={bookingFor('b-2')} api={fake} now={NOW} />)
    await addPhotosAndSubmit(user, [photo('a.jpg')])

    await waitFor(() => expect(fake.markCompleted).toHaveBeenLastCalledWith('b-2', expect.anything()))
    expect(fake.markCompleted.mock.calls.at(-1)[1].photoUrls).toEqual(['ref-b-2-a.jpg'])
  })
})
