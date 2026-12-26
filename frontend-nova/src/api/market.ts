import dayjs from 'dayjs'

import { request } from '@/api/http'
import { expectRecordArray, readNumber, readString } from '@/api/runtime'

export interface MarketCalendarItem {
  tradeDate: string
  isOpen: number
  nextTradeDate: string
}

export interface NextTradingDay {
  signalDate: string
  nextTradeDate: string
}

export async function getMarketCalendar(params: { start: string; end: string }): Promise<MarketCalendarItem[]> {
  const data = await request<unknown>({ url: '/market/calendar', method: 'GET', params })
  return expectRecordArray(data, '交易日历').map((record) => ({
    tradeDate: readString(record, 'tradeDate'), isOpen: readNumber(record, 'isOpen'),
    nextTradeDate: readString(record, 'nextTradeDate'),
  }))
}

export async function getNextTradingDay(signalDate: string): Promise<NextTradingDay> {
  if (!dayjs(signalDate).isValid()) throw new Error('signalDate 格式应为 yyyy-MM-dd')
  const items = await getMarketCalendar({ start: signalDate, end: dayjs(signalDate).add(45, 'day').format('YYYY-MM-DD') })
  const current = items.find((item) => item.tradeDate === signalDate)
  if (!current || current.isOpen !== 1) throw new Error(`signalDate 不是交易日或日历缺失: ${signalDate}`)
  if (!current.nextTradeDate) throw new Error(`signalDate 之后没有下一交易日: ${signalDate}`)
  return { signalDate, nextTradeDate: current.nextTradeDate }
}
