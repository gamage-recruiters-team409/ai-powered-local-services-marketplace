// @vitest-environment jsdom
// PR #89 F4 / F4-R1: a failed Mark Completed submit must not upload the same photos again on retry.
// Successful uploads are kept per selected File object (not per name/size/date/type); failed ones are retried
// with the same upload key; removed or replaced files are never submitted; a new booking starts empty.
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'

import ServiceCompletionSection from '../components/ServiceCompletionSection'
import { uploadSelectedPhotos } from '../utils/completionUtils'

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

})

// F4-R1: files are identified by the selected File object, never by name/size/date/type.
describe('uploadSelectedPhotos – file identity (F4-R1)', () => {
  /** Same name, size, lastModified and type – different image data. */
  const twin = (content) => new File([content], 'IMG_0001.jpg', { type: 'image/jpeg', lastModified: 1700000000000 })

  function countingApi() {
    let n = 0
    return { uploadCompletionPhoto: vi.fn(async () => `ref-${++n}`) }
  }

  it('two different files with identical metadata are uploaded separately and get different references', async () => {
    const api = countingApi()
    const first = twin('AAAA')
    const second = twin('BBBB')
    expect([first.name, first.size, first.lastModified, first.type]).toEqual([second.name, second.size, second.lastModified, second.type])

    const refs = await uploadSelectedPhotos(api, 'b-1', [first, second], new Map())

    expect(refs).toEqual(['ref-1', 'ref-2'])
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
    expect(api.uploadCompletionPhoto.mock.calls[0][2]).not.toBe(api.uploadCompletionPhoto.mock.calls[1][2])
  })

  it('replacing an uploaded photo with a different file with identical metadata uploads the new one', async () => {
    const api = countingApi()
    const uploads = new Map()
    const original = twin('AAAA')
    const replacement = twin('CCCC')
    await uploadSelectedPhotos(api, 'b-1', [original], uploads)

    const refs = await uploadSelectedPhotos(api, 'b-1', [replacement], uploads)

    expect(refs).toEqual(['ref-2'])
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
    expect(api.uploadCompletionPhoto.mock.calls[1][1]).toBe(replacement)
  })

  it('retrying the same unchanged selected file does not upload it again', async () => {
    const api = countingApi()
    const uploads = new Map()
    const file = twin('AAAA')

    const first = await uploadSelectedPhotos(api, 'b-1', [file], uploads)
    const again = await uploadSelectedPhotos(api, 'b-1', [file], uploads)

    expect(again).toEqual(first)
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(1)
  })

  it('submits only the references of the current selection', async () => {
    const api = countingApi()
    const uploads = new Map()
    const a = twin('AAAA')
    const b = twin('BBBB')
    await uploadSelectedPhotos(api, 'b-1', [a, b], uploads)

    expect(await uploadSelectedPhotos(api, 'b-1', [b], uploads)).toEqual(['ref-2'])
    expect(await uploadSelectedPhotos(api, 'b-1', [], uploads)).toEqual([])
    expect(api.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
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

  it('two selected photos with identical metadata but different content are both uploaded and submitted (F4-R1)', async () => {
    const user = userEvent.setup()
    const fake = api()
    let n = 0
    fake.uploadCompletionPhoto = vi.fn(async () => `ref-${++n}`)
    fake.markCompleted = vi.fn().mockResolvedValue({ ...started, markedCompletedAt: '2026-11-11T05:00:00Z' })
    render(<ServiceCompletionSection booking={bookingFor('b-1')} api={fake} now={NOW} />)

    const twinA = new File(['AAAA'], 'IMG_0001.jpg', { type: 'image/jpeg', lastModified: 1700000000000 })
    const twinB = new File(['BBBB'], 'IMG_0001.jpg', { type: 'image/jpeg', lastModified: 1700000000000 })
    await addPhotosAndSubmit(user, [twinA, twinB])

    await waitFor(() => expect(fake.markCompleted).toHaveBeenCalledTimes(1))
    expect(fake.uploadCompletionPhoto).toHaveBeenCalledTimes(2)
    expect(fake.markCompleted.mock.calls[0][1].photoUrls).toEqual(['ref-1', 'ref-2'])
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
