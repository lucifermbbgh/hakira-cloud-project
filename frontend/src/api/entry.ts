import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import type { components } from '@/api/types/entry'

export type JournalEntry = components['schemas']['JournalEntryResponse']
export type EntryLine = components['schemas']['EntryLineResponse']
export type EntrySearchRequest = components['schemas']['EntrySearchRequest']
export type JournalEntryRequest = components['schemas']['JournalEntryRequest']
export type EntryLineRequest = components['schemas']['EntryLine']
export type EntryAction = 'submit' | 'approve' | 'reject' | 'reverse' | 'void'

export interface EntryLinePayload extends Omit<EntryLineRequest, 'debitAmount' | 'creditAmount'> {
  debitAmount: string
  creditAmount: string
}

export interface JournalEntryPayload extends Omit<JournalEntryRequest, 'entries'> {
  entries: EntryLinePayload[]
}

interface EntryPageData extends Omit<components['schemas']['PageResultJournalEntryResponse'], 'items'> {
  items?: JournalEntry[]
}

export async function searchEntries(payload: EntrySearchRequest): Promise<PageResult<JournalEntry>> {
  const data = await request<EntryPageData>({ url: '/entry/search', method: 'POST', data: payload })
  return {
    items: data.items ?? [],
    total: data.total ?? 0,
    page: data.page ?? payload.page ?? 1,
    size: data.size ?? payload.size ?? 20,
  }
}

export function getEntry(entryId: string): Promise<JournalEntry> {
  return request<JournalEntry>({ url: `/entry/${encodeURIComponent(entryId)}`, method: 'GET' })
}

export function postEntry(payload: JournalEntryPayload): Promise<JournalEntry> {
  return request<JournalEntry>({ url: '/entry/post', method: 'POST', data: payload })
}

export function executeEntryAction(action: EntryAction, entryId: string): Promise<JournalEntry> {
  return request<JournalEntry>({
    url: `/entry/${action}/${encodeURIComponent(entryId)}`,
    method: 'POST',
  })
}
