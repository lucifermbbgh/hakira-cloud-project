import { describe, expect, it } from 'vitest'

import { formatDate } from '@/utils/formatDate'
import { formatDateTime } from '@/utils/formatDateTime'

describe('日期格式化', () => {
  it('保持后端日期格式且不发生时区偏移', () => {
    expect(formatDate('2026-03-27')).toBe('2026-03-27')
    expect(formatDate('2026-03-27T23:12:10')).toBe('2026-03-27')
    expect(formatDateTime('2026-03-27 12:30:59')).toBe('2026-03-27 12:30:59')
    expect(formatDateTime('2026-03-27T12:30:59')).toBe('2026-03-27 12:30:59')
  })

  it('处理空值', () => {
    expect(formatDate(undefined)).toBe('--')
    expect(formatDateTime(null)).toBe('--')
  })
})
