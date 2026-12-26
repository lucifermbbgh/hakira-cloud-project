const tokenKey = 'hakira.nova.token'
const usernameKey = 'hakira.nova.username'

export function getToken(): string {
  return localStorage.getItem(tokenKey) ?? ''
}

export function getStoredUsername(): string {
  return localStorage.getItem(usernameKey) ?? ''
}

export function saveAuth(token: string, username: string): void {
  localStorage.setItem(tokenKey, token)
  localStorage.setItem(usernameKey, username)
}

export function clearAuth(): void {
  localStorage.removeItem(tokenKey)
  localStorage.removeItem(usernameKey)
}
