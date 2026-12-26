export interface Result<T> {
  resultCode: number
  errorCode?: string | null
  errorInfo?: string | null
  data: T
}

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export class ApiError extends Error {
  resultCode?: number
  errorCode?: string
  httpStatus?: number

  constructor(message: string, options: { resultCode?: number; errorCode?: string; httpStatus?: number } = {}) {
    super(message)
    this.name = 'ApiError'
    this.resultCode = options.resultCode
    this.errorCode = options.errorCode
    this.httpStatus = options.httpStatus
  }
}

export function isResult(value: unknown): value is Result<unknown> {
  return typeof value === 'object' && value !== null && 'resultCode' in value && typeof value.resultCode === 'number'
}

export function getErrorMessage(error: unknown): string {
  return error instanceof Error ? error.message : '请求失败，请稍后重试'
}
