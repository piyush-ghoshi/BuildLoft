/** Mirrors the backend ApiError contract (see backend common/error/ApiError.java). */
export interface FieldViolation {
  field: string
  message: string
}

export interface ApiErrorBody {
  timestamp: string
  status: number
  code: string
  message: string
  path: string
  fieldErrors?: FieldViolation[]
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: FieldViolation[]

  constructor(status: number, code: string, message: string, fieldErrors: FieldViolation[] = []) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
  }
}

function isApiErrorBody(value: unknown): value is ApiErrorBody {
  return (
    typeof value === 'object' &&
    value !== null &&
    typeof (value as ApiErrorBody).status === 'number' &&
    typeof (value as ApiErrorBody).code === 'string' &&
    typeof (value as ApiErrorBody).message === 'string'
  )
}

/**
 * GET JSON from the backend. Non-2xx responses become ApiError, using the standard error body
 * when present and a generic message otherwise. The signal lets TanStack Query cancel stale requests.
 */
export async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  let response: Response
  try {
    response = await fetch(path, { signal, headers: { Accept: 'application/json' } })
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') throw cause
    throw new ApiError(0, 'NETWORK_ERROR', 'Cannot reach the server. Check your connection and try again.')
  }

  if (!response.ok) {
    let body: unknown
    try {
      body = await response.json()
    } catch {
      body = undefined
    }
    if (isApiErrorBody(body)) {
      throw new ApiError(body.status, body.code, body.message, body.fieldErrors ?? [])
    }
    throw new ApiError(response.status, 'UNKNOWN_ERROR', 'Something went wrong. Please try again later.')
  }
  return (await response.json()) as T
}
