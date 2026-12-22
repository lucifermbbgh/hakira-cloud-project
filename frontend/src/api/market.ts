import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import type { components } from '@/api/types/trade'

export type MarketInstrument = components['schemas']['MarketInstrumentItem']
export type DailyBars = components['schemas']['MarketDailyBarResponse']
export type MinuteBars = components['schemas']['MarketMinuteBarResponse']
export type MarketJob = components['schemas']['MarketJobItem']
export type MarketDataset = components['schemas']['MarketDatasetItem']

export async function getMarketInstruments(params: { keyword?: string; market?: string; assetType?: string; status?: string; page?: number; size?: number } = {}): Promise<PageResult<MarketInstrument>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<components['schemas']['PageResultMarketInstrumentItem']>({ url: '/market/instruments', method: 'GET', params: { ...params, page, size } })
  return { items: data.items ?? [], total: data.total ?? 0, page: data.page ?? page, size: data.size ?? size }
}

export function getDailyBars(params: { code: string; start: string; end: string; adjust: 'none' | 'qfq' | 'hfq' }): Promise<DailyBars> {
  return request<DailyBars>({ url: '/market/bars/daily', method: 'GET', params })
}

export function getMinuteBars(params: { code: string; tradeDate?: string; interval?: number }): Promise<MinuteBars> {
  return request<MinuteBars>({ url: '/market/bars/minute', method: 'GET', params })
}

export async function getMarketJobs(params: { page?: number; size?: number } = {}): Promise<PageResult<MarketJob>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<components['schemas']['PageResultMarketJobItem']>({ url: '/market/jobs', method: 'GET', params: { page, size } })
  return { items: data.items ?? [], total: data.total ?? 0, page: data.page ?? page, size: data.size ?? size }
}

export function getMarketDatasets(dataType?: string): Promise<MarketDataset[]> {
  return request<MarketDataset[]>({ url: '/market/datasets', method: 'GET', params: { dataType } })
}
