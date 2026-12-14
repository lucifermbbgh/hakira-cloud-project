export interface Result<T> {
  resultCode: number
  errorCode: string | null
  errorInfo: string | null
  data: T
}

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export class ApiError extends Error {
  readonly resultCode?: number
  readonly errorCode?: string
  readonly httpStatus?: number

  constructor(
    message: string,
    options: { resultCode?: number; errorCode?: string; httpStatus?: number } = {},
  ) {
    super(message)
    this.name = 'ApiError'
    this.resultCode = options.resultCode
    this.errorCode = options.errorCode
    this.httpStatus = options.httpStatus
  }
}

export function isResult(value: unknown): value is Result<unknown> {
  return (
    typeof value === 'object' &&
    value !== null &&
    'resultCode' in value &&
    typeof value.resultCode === 'number'
  )
}

export function getErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return error.errorCode
      ? `${error.message}（错误码：${error.errorCode}）`
      : error.message
  }
  if (error instanceof Error) return error.message
  return '请求失败，请稍后重试'
}
