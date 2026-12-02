// S02: the real API uploads one photo as multipart to the booking's completion/photos endpoint and
// returns the photo reference that mark-completed accepts.
import { describe, expect, it, vi } from 'vitest'

const http = vi.hoisted(() => ({ post: vi.fn() }))

vi.mock('axios', () => ({
  default: {
    create: () => ({
      post: (...args) => http.post(...args),
      get: vi.fn(),
      interceptors: { request: { use: () => {} } },
    }),
  },
}))

import { uploadCompletionPhoto } from '../api/completionApi'

describe('real completion photo upload', () => {
  it('posts the file as multipart field "file" and returns photoRef', async () => {
    http.post.mockResolvedValue({ data: { photoRef: 'completion/bk-1/abc', url: 'https://signed/abc' } })
    const file = new File(['x'], 'kitchen.jpg', { type: 'image/jpeg' })

    const ref = await uploadCompletionPhoto('bk-1', file)

    expect(ref).toBe('completion/bk-1/abc')
    const [url, body, options] = http.post.mock.calls[0]
    expect(url).toBe('/bookings/bk-1/completion/photos')
    expect(body).toBeInstanceOf(FormData)
    expect(body.get('file')).toBe(file)
    expect(options.headers['Content-Type']).toBe('multipart/form-data')
    expect(body.get('uploadKey')).toBeNull()
  })

  it('sends the upload key so a retry of the same file returns the same photo (PR #89 F4)', async () => {
    http.post.mockResolvedValue({ data: { photoRef: 'completion/bk-1/abc', url: null } })
    const file = new File(['x'], 'kitchen.jpg', { type: 'image/jpeg' })

    const ref = await uploadCompletionPhoto('bk-1', file, 'key-123')

    expect(ref).toBe('completion/bk-1/abc')
    expect(http.post.mock.calls.at(-1)[1].get('uploadKey')).toBe('key-123')
  })
})
