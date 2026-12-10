import axios, { AxiosError } from 'axios'
import type { AxiosRequestConfig, AxiosResponse } from 'axios'

import { ApiError, isResult } from '@/api/result'
import { clearAuth, getToken } from '@/utils/authStorage'

export const AUTH_UNAUTHORIZED_EVENT = 'hakira-ledger:unauthorized'

const client = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || 'http://localhost:9000',
  timeout: 20_000,
})

client.interceptors.request.use((config) => {
  const token = getToken()
  if (token) config.headers.setAuthorization(`Bearer ${token}`)
  return config
})

client.interceptors.response.use(
  (response) => {
    const body: unknown = response.data
    if (!isResult(body)) return body as AxiosResponse
    if (body.resultCode !== 0) {
      throw new ApiError(body.errorInfo || '业务处理失败', {
        resultCode: body.resultCode,
        errorCode: body.errorCode || undefined,
        httpStatus: response.status,
      })
    }
    return body.data as AxiosResponse
  },
  (error: AxiosError) => {
    const status = error.response?.status
    const body: unknown = error.response?.data
    const message = isResult(body)
      ? body.errorInfo || '请求失败'
      : status
        ? `请求失败（HTTP ${status}）`
        : error.code === 'ECONNABORTED'
          ? '请求超时，请稍后重试'
          : '无法连接网关，请检查后端服务'

    if (status === 401) {
      clearAuth()
      window.dispatchEvent(new CustomEvent(AUTH_UNAUTHORIZED_EVENT))
    }

    return Promise.reject(
      new ApiError(message, {
        resultCode: isResult(body) ? body.resultCode : undefined,
        errorCode: isResult(body) ? body.errorCode || undefined : undefined,
        httpStatus: status,
      }),
    )
  },
)

export function request<T>(config: AxiosRequestConfig): Promise<T> {
  return client.request(config) as unknown as Promise<T>
}
