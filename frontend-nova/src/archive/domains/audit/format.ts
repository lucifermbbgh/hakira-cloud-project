import dayjs from 'dayjs'

import { formatAmount, formatDateTime, formatNumber } from '@/utils/format'

export { formatAmount, formatDateTime, formatNumber }

const statusLabels: Record<string, string> = {
  ACK: '已确认', ACTIVE: '生效中', BOOKED: '已入账', CLOSED: '已闭环', DONE: '已完成', DRAFT: '草稿',
  FAIL: '未通过', FAILED: '失败', FALSE_POSITIVE: '误报', OPEN: '待处理', PASS: '通过', PENDING: '待审核',
  POSTED: '已记账', RESOLVED: '已解决', RUNNING: '运行中', SUCCESS: '成功', VOID: '已作废',
}

const severityLabels: Record<string, string> = { HIGH: '高风险', MEDIUM: '中风险', LOW: '低风险', INFO: '提示' }

const operationLabels: Record<string, string> = {
  POST_ENTRY: '凭证记账', SUBMIT_ENTRY: '提交凭证审核', APPROVE_ENTRY: '凭证审核通过', REJECT_ENTRY: '凭证审核驳回',
  REVERSE_ENTRY: '凭证冲销', VOID_ENTRY: '凭证作废', APPROVAL_CALLBACK: '审批结果回写', CLOSE_PERIOD: '期间结账',
  REOPEN_PERIOD: '期间反结账', ASSET_CREATE: '固定资产登记', ASSET_DEPRECIATE: '固定资产折旧', ASSET_DISPOSE: '固定资产处置',
  COST_ALLOCATE: '制造费用分配', BUDGET_SET: '预算编制', TRADE_ORDER_CREATE: '创建交易委托', TRADE_ORDER_CANCEL: '取消交易委托',
}

const entityLabels: Record<string, string> = {
  JOURNAL_ENTRY: '会计凭证', ENTRY: '会计凭证', VOUCHER: '会计凭证', PERIOD: '会计期间', FIXED_ASSET: '固定资产',
  COST: '成本核算', BUDGET: '预算', TRADE_ORDER: '交易委托', TRADE_FILL: '成交记录', AUDIT_EVENT: '审计事件',
}

const issueLabels: Record<string, string> = {
  PREV_HASH: '前驱哈希不连续', BLOCK_HASH: '区块哈希异常', MERKLE_ROOT: 'Merkle 根异常', ITEM_COUNT: '区块记录数异常',
  VOUCHER_MISMATCH: '凭证存证不一致', VOUCHER_MISSING: '凭证数据缺失', AUDIT_MISMATCH: '审计事件存证不一致',
  AUDIT_MISSING: '审计事件缺失', PERIOD_MISMATCH: '期间快照不一致',
}

export function formatDate(value: string | null | undefined): string {
  if (!value) return '--'
  const date = dayjs(value)
  return date.isValid() ? date.format('YYYY-MM-DD') : value
}

export function statusLabel(status: string | null | undefined): string {
  if (!status) return '状态未知'
  return statusLabels[status.toUpperCase()] || status
}

export function severityLabel(severity: string | null | undefined): string {
  if (!severity) return '严重度未知'
  return severityLabels[severity.toUpperCase()] || severity
}

export function operationLabel(operation: string | null | undefined): string {
  if (!operation) return '未说明操作'
  return operationLabels[operation.toUpperCase()] || operation
}

export function entityTypeLabel(entityType: string | null | undefined): string {
  if (!entityType) return '未分类对象'
  return entityLabels[entityType.toUpperCase()] || entityType
}

export function directionLabel(direction: string | null | undefined): string {
  const labels: Record<string, string> = { IN: '入库', OUT: '出库', BUY: '买入', SELL: '卖出', INCREASE: '增加', DECREASE: '减少' }
  if (!direction) return '方向未知'
  return labels[direction.toUpperCase()] || direction
}

export function anchorTypeLabel(anchorType: string | null | undefined): string {
  const labels: Record<string, string> = { VOUCHER: '凭证存证', AUDIT_EVENT: '审计事件存证', PERIOD: '期间快照', MIXED: '混合存证' }
  if (!anchorType) return '未分类存证'
  return labels[anchorType.toUpperCase()] || anchorType
}

export function issueLabel(type: string | null | undefined): string {
  if (!type) return '存证校验问题'
  return issueLabels[type.toUpperCase()] || type
}

export function formatPeriod(period: string | null | undefined): string {
  if (!period) return '跨期间存证'
  const [yearMonth, status] = period.split('@')
  const match = /^(\d{4})(\d{2})$/.exec(yearMonth || '')
  const label = match ? `${match[1]} 年 ${match[2]} 月` : yearMonth || '未标注期间'
  if (!status) return label
  const periodStatus = status.toUpperCase() === 'OPEN' ? '开放中' : status.toUpperCase() === 'CLOSED' ? '已结账' : statusLabel(status)
  return `${label} · ${periodStatus}`
}

export function formatAnchorNote(note: string | null | undefined): string {
  if (!note) return '没有附加说明'
  return note
    .replace(/VOUCHER\s*=\s*(\d+)/gi, '凭证 $1 条')
    .replace(/AUDIT_EVENT\s*=\s*(\d+)/gi, '审计事件 $1 条')
    .replace(/PERIOD\s*=\s*(\d+)/gi, '期间快照 $1 条')
    .replace(/\s*,\s*/g, ' · ')
}

export function voucherNumberFromLog(detail: string): string {
  return /(?:^|[，,]\s*)凭证号=([^，,]+)/.exec(detail)?.[1]?.trim() || ''
}

export function isVoucherLog(log: { entityType: string; entityId: string }): boolean {
  return Boolean(log.entityId) && ['JOURNAL_ENTRY', 'ENTRY', 'VOUCHER'].includes(log.entityType.toUpperCase())
}
