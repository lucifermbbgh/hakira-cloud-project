import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface ChainVerification {
  valid: boolean
  chainValid: boolean
  blockCount: number
  recordCount: number
  voucherRecords: number
  matchedVouchers: number
  mismatchedVouchers: number
  auditRecords: number
  matchedAudit: number
  mismatchedAudit: number
  periodRecords: number
  matchedPeriods: number
  mismatchedPeriods: number
  unanchoredVouchers: number
  unanchoredAuditEvents: number
  checkedAt: string
  issues: unknown[]
}

export interface ChainBlock {
  height: number
  blockHash: string
  prevHash: string
  merkleRoot: string
  anchorType: string
  period: string
  itemCount: number
  note: string
  createdAt: string
}

export interface ChainReconcile {
  id: string
  status: string
  blockCount: number
  recordCount: number
  issueCount: number
  detail: string
  createdAt: string
}

function numberValue(record: UnknownRecord, key: string): number {
  return Number(readField(record, key) ?? 0)
}

export async function verifyChain(): Promise<ChainVerification> {
  const record = expectRecord(await request<unknown>({ url: '/chain/verify', method: 'GET' }), '链校验')
  return {
    valid: readField(record, 'valid') === true, chainValid: readField(record, 'chainValid') === true,
    blockCount: numberValue(record, 'blockCount'), recordCount: numberValue(record, 'recordCount'),
    voucherRecords: numberValue(record, 'voucherRecords'), matchedVouchers: numberValue(record, 'matchedVouchers'), mismatchedVouchers: numberValue(record, 'mismatchedVouchers'),
    auditRecords: numberValue(record, 'auditRecords'), matchedAudit: numberValue(record, 'matchedAudit'), mismatchedAudit: numberValue(record, 'mismatchedAudit'),
    periodRecords: numberValue(record, 'periodRecords'), matchedPeriods: numberValue(record, 'matchedPeriods'), mismatchedPeriods: numberValue(record, 'mismatchedPeriods'),
    unanchoredVouchers: numberValue(record, 'unanchoredVouchers'), unanchoredAuditEvents: numberValue(record, 'unanchoredAuditEvents'),
    checkedAt: readString(record, 'checkedAt'), issues: Array.isArray(record.issues) ? record.issues : [],
  }
}

export async function getChainBlocks(params: { page?: number; size?: number } = {}): Promise<PageResult<ChainBlock>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const record = expectRecord(await request<unknown>({ url: '/chain/blocks', method: 'GET', params: { page, size } }), '链区块')
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], '链区块').map((item) => ({
      height: numberValue(item, 'height'), blockHash: readString(item, 'blockHash'), prevHash: readString(item, 'prevHash'), merkleRoot: readString(item, 'merkleRoot'),
      anchorType: readString(item, 'anchorType'), period: readString(item, 'period'), itemCount: numberValue(item, 'itemCount'), note: readString(item, 'note'), createdAt: readString(item, 'createdAt'),
    })), total: numberValue(record, 'total'), page: numberValue(record, 'page') || page, size: numberValue(record, 'size') || size,
  }
}

export async function getChainReconciles(limit = 50): Promise<ChainReconcile[]> {
  const data = await request<unknown>({ url: '/chain/reconciles', method: 'GET', params: { limit } })
  return expectRecordArray(data, '链对账历史').map((record) => ({
    id: readString(record, 'id'), status: readString(record, 'status'), blockCount: numberValue(record, 'blockCount'),
    recordCount: numberValue(record, 'recordCount'), issueCount: numberValue(record, 'issueCount'), detail: readString(record, 'detail'), createdAt: readString(record, 'createdAt'),
  }))
}
