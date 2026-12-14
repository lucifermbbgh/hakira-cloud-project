import { describe, expect, it } from 'vitest'

import { ApiError, getErrorMessage, isResult } from '@/api/result'

describe('统一返回体', () => {
  it('识别 Result 响应', () => {
    expect(isResult({ resultCode: 0, data: [] })).toBe(true)
    expect(isResult([])).toBe(false)
  })

  it('业务错误保留错误码与提示', () => {
    const error = new ApiError('借贷不平衡', { errorCode: '1001', resultCode: 1 })
    expect(getErrorMessage(error)).toBe('借贷不平衡（错误码：1001）')
  })
})
