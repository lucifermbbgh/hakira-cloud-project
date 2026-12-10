const TOKEN_KEY = 'hakira-ledger.token'
const USERNAME_KEY = 'hakira-ledger.username'

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) ?? ''
}

export function getStoredUsername(): string {
  return localStorage.getItem(USERNAME_KEY) ?? ''
}

export function saveAuth(token: string, username: string): void {
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USERNAME_KEY, username)
}

export function clearAuth(): void {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USERNAME_KEY)
}
