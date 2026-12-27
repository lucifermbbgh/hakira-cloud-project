import { expect, test as base } from '@playwright/test'

export const test = base.extend<{ networkGuard: void }>({
  networkGuard: [async ({ page }, use) => {
    const violations: string[] = []
    const pageErrors: string[] = []
    page.on('request', (request) => {
      const url = new URL(request.url())
      const readOnlyEntrySearch = url.pathname === '/entry/search' && request.method() === 'POST'
      if (url.hostname === 'localhost' && url.port === '9000' && url.pathname !== '/login' && request.method() !== 'GET' && !readOnlyEntrySearch) {
        violations.push(`${request.method()} ${url.pathname}`)
      }
      if (['9010', '9020', '9030', '9040', '9045', '8085', '8086'].includes(url.port)) {
        violations.push(`downstream ${url.href}`)
      }
    })
    page.on('pageerror', (error) => pageErrors.push(error.message))
    await use()
    expect(violations, '业务请求只读且只能访问网关').toEqual([])
    expect(pageErrors, '页面运行时不应有未捕获异常').toEqual([])
  }, { auto: true }],
})

export { expect }
