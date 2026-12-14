import { request } from '@/api/http'
import { ApiError } from '@/api/result'

export interface LoginData {
  token: string
  roles?: string[]
  username?: string
}

export interface LoginCredentials {
  username: string
  password: string
}

interface LegacyLoginResponse {
  code: number
  message?: string
  data: LoginData
}

/** 登录由认证过滤器提供，当前仍可能返回 code/message；业务接口统一使用 Result。 */
export async function login(credentials: LoginCredentials): Promise<LoginData> {
  const response = await request<LoginData | LegacyLoginResponse>({
    url: '/login',
    method: 'POST',
    data: new URLSearchParams({
      username: credentials.username,
      password: credentials.password,
    }),
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
  })
  if ('token' in response) return response
  if (response.code !== 0) throw new ApiError(response.message || '登录失败')
  return response.data
}
