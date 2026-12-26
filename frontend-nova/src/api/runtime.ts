import Decimal from 'decimal.js'

import { ApiError } from '@/api/result'

export type UnknownRecord = Record<string, unknown>

export function expectRecord(value: unknown, label = '响应数据'): UnknownRecord {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    throw new ApiError(`${label}格式不正确`)
  }
  return value as UnknownRecord
}

export function expectRecordArray(value: unknown, label = '响应数据'): UnknownRecord[] {
  if (!Array.isArray(value)) throw new ApiError(`${label}格式不正确`)
  return value.map((item) => expectRecord(item, label))
}

export function readField(record: UnknownRecord, ...keys: string[]): unknown {
  for (const key of keys) {
    if (record[key] !== undefined && record[key] !== null) return record[key]
  }
  return undefined
}

export function readString(record: UnknownRecord, ...keys: string[]): string {
  const value = readField(record, ...keys)
  return value === undefined ? '' : String(value)
}

export function readNumber(record: UnknownRecord, ...keys: string[]): number {
  const value = Number(readField(record, ...keys) ?? 0)
  return Number.isFinite(value) ? value : 0
}

export function readOptionalNumber(record: UnknownRecord, ...keys: string[]): number | undefined {
  const value = readField(record, ...keys)
  if (value === undefined || value === '') return undefined
  const number = Number(value)
  return Number.isFinite(number) ? number : undefined
}

export function readAmount(record: UnknownRecord, ...keys: string[]): string | null {
  const value = readField(record, ...keys)
  if (value === undefined || value === '') return null
  if (typeof value !== 'string' && typeof value !== 'number') return null
  try {
    return new Decimal(value).isFinite() ? String(value) : null
  } catch {
    return null
  }
}

export function readBoolean(record: UnknownRecord, ...keys: string[]): boolean {
  return readField(record, ...keys) === true
}
