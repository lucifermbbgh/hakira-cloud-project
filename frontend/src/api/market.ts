import dayjs from 'dayjs'

import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import type { components } from '@/api/types/trade'

export type MarketInstrument = components['schemas']['MarketInstrumentItem']
export type DailyBars = components['schemas']['MarketDailyBarResponse']
export type MinuteBars = components['schemas']['MarketMinuteBarResponse']
export type MarketJob = components['schemas']['MarketJobItem']
export type MarketDataset = components['schemas']['MarketDatasetItem']
export type MarketCalendarItem = components['schemas']['MarketCalendarItem']

export interface NextTradingDay {
  signalDate: string
  nextTradeDate: string
}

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

export function getMarketCalendar(params: { start: string; end: string }): Promise<MarketCalendarItem[]> {
  return request<MarketCalendarItem[]>({ url: '/market/calendar', method: 'GET', params })
}

function requireNextTradingDay(item: MarketCalendarItem, signalDate: string): NextTradingDay {
  if (item.isOpen !== 1) throw new Error(`signalDate 不是交易日: ${signalDate}`)
  if (!item.nextTradeDate) throw new Error(`signalDate 之后没有下一交易日: ${signalDate}`)
  return { signalDate, nextTradeDate: item.nextTradeDate }
}

export async function getNextTradingDay(signalDate: string): Promise<NextTradingDay> {
  if (!dayjs(signalDate).isValid()) throw new Error('signalDate 格式应为 yyyy-MM-dd')
  const items = await getMarketCalendar({ start: signalDate, end: dayjs(signalDate).add(45, 'day').format('YYYY-MM-DD') })
  const current = items.find((item) => item.tradeDate === signalDate)
  if (!current) throw new Error(`signalDate 不是交易日或日历缺失: ${signalDate}`)
  return requireNextTradingDay(current, signalDate)
}

export async function getLatestNextTradingDay(): Promise<NextTradingDay> {
  const today = dayjs().format('YYYY-MM-DD')
  const items = await getMarketCalendar({ start: dayjs().subtract(45, 'day').format('YYYY-MM-DD'), end: today })
  const latest = items.filter((item) => item.isOpen === 1).at(-1)
  if (!latest?.tradeDate) throw new Error('未找到可用交易日，请检查交易日历')
  return requireNextTradingDay(latest, latest.tradeDate)
}
