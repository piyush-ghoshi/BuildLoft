import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, getJson } from './client'

function mockFetch(response: Response | Error) {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => (response instanceof Error ? Promise.reject(response) : Promise.resolve(response))),
  )
}

afterEach(() => vi.unstubAllGlobals())

describe('getJson', () => {
  it('returns parsed JSON on success', async () => {
    mockFetch(new Response(JSON.stringify({ ok: true }), { status: 200 }))
    await expect(getJson('/x')).resolves.toEqual({ ok: true })
  })

  it('maps the standard backend error body to ApiError', async () => {
    const body = {
      timestamp: '2026-12-18T00:00:00Z',
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'Request validation failed.',
      path: '/x',
      fieldErrors: [{ field: 'name', message: 'must not be blank' }],
    }
    mockFetch(new Response(JSON.stringify(body), { status: 400 }))
    const error = await getJson('/x').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 400, code: 'VALIDATION_FAILED', fieldErrors: body.fieldErrors })
  })

  it('uses a generic message when the error body is not the standard contract', async () => {
    mockFetch(new Response('<html>502 Bad Gateway</html>', { status: 502 }))
    const error = await getJson('/x').catch((e: unknown) => e)
    expect(error).toMatchObject({ status: 502, code: 'UNKNOWN_ERROR' })
    expect((error as ApiError).message).not.toContain('html')
  })

  it('reports network failure with a user-safe message', async () => {
    mockFetch(new TypeError('Failed to fetch'))
    await expect(getJson('/x')).rejects.toMatchObject({ code: 'NETWORK_ERROR', status: 0 })
  })
})
