export type TagType = 'primary' | 'success' | 'warning' | 'info' | 'danger'

const statusLabels: Record<string, string> = {
  DRAFT: '草稿',
  PENDING: '待审核',
  POSTED: '已入账',
  REVERSED: '已冲销',
  VOID: '已作废',
  OPEN: '待处置',
  ACKNOWLEDGED: '已确认',
  ACK: '已确认',
  FALSE_POSITIVE: '误报',
  RESOLVED: '已解决',
  DONE: '已完成',
  BUY: '买入',
  SELL: '卖出',
  FILLED: '已成交',
  PARTIALLY_FILLED: '部分成交',
  PASS: '通过',
  FAIL: '失败',
  PARTIAL: '部分失败',
  RUNNING: '执行中',
  CRITICAL: '严重',
  HIGH: '高',
  MEDIUM: '中',
  LOW: '低',
  MATCHED: '已平账',
  UNMATCHED: '有差异',
  SUCCESS: '成功',
  FAILED: '失败',
}

const statusTypes: Record<string, TagType> = {
  DRAFT: 'info',
  PENDING: 'warning',
  POSTED: 'success',
  REVERSED: 'warning',
  VOID: 'danger',
  OPEN: 'danger',
  ACKNOWLEDGED: 'warning',
  ACK: 'warning',
  FALSE_POSITIVE: 'info',
  RESOLVED: 'success',
  DONE: 'success',
  BUY: 'danger',
  SELL: 'success',
  FILLED: 'success',
  PARTIALLY_FILLED: 'warning',
  PASS: 'success',
  FAIL: 'danger',
  PARTIAL: 'warning',
  RUNNING: 'primary',
  CRITICAL: 'danger',
  HIGH: 'warning',
  MEDIUM: 'primary',
  LOW: 'info',
  MATCHED: 'success',
  UNMATCHED: 'danger',
  SUCCESS: 'success',
  FAILED: 'danger',
}

export function statusLabel(status: string | null | undefined): string {
  if (!status) return '--'
  return statusLabels[status] ?? status
}

export function statusType(status: string | null | undefined): TagType {
  return statusTypes[status ?? ''] ?? 'info'
}
