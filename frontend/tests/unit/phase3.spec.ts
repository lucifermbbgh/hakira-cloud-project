import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import dayjs from 'dayjs'
import { nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { request } from '@/api/http'
import { getLatestNextTradingDay, getNextTradingDay } from '@/api/market'
import { createTradeOrder, executeTradeOrders, getTradeOrders } from '@/api/trade'
import type { OrderCreatePayload, TradeExecutionResult } from '@/api/trade'
import TradeExecutionResultView from '@/components/trade/TradeExecutionResult.vue'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('PHASE3-01 NEXT_OPEN 前端', () => {
  beforeEach(() => requestMock.mockReset())

  it('按真实日历读取周五的下一交易日，不使用自然日加一', async () => {
    requestMock.mockResolvedValue([{ tradeDate: '2026-12-25', isOpen: 1, nextTradeDate: '2026-12-28' }])
    await expect(getNextTradingDay('2026-12-25')).resolves.toEqual({ signalDate: '2026-12-25', nextTradeDate: '2026-12-28' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/market/calendar', method: 'GET',
      params: { start: '2026-12-25', end: dayjs('2026-12-25').add(45, 'day').format('YYYY-MM-DD') },
    })
  })

  it('默认信号日取最近开市日，非交易日和下一交易日缺失均明确失败', async () => {
    requestMock.mockResolvedValueOnce([{ tradeDate: '2026-12-24', isOpen: 1, nextTradeDate: '2026-12-25' }, { tradeDate: '2026-12-25', isOpen: 1, nextTradeDate: '2026-12-28' }])
    await expect(getLatestNextTradingDay()).resolves.toEqual({ signalDate: '2026-12-25', nextTradeDate: '2026-12-28' })
    requestMock.mockResolvedValueOnce([])
    await expect(getNextTradingDay('2026-12-26')).rejects.toThrow('不是交易日或日历缺失')
    requestMock.mockResolvedValueOnce([{ tradeDate: '2026-12-25', isOpen: 1 }])
    await expect(getNextTradingDay('2026-12-25')).rejects.toThrow('没有下一交易日')
  })

  it('创建请求保留 NEXT_OPEN 字段且执行日由后端返回，legacy 空字段正常适配', async () => {
    const payload: OrderCreatePayload = { accountId: 'SIM-001', portfolioId: 'PF-PAPER', code: '510300', side: 'BUY', qty: 100, orderType: 'MARKET', tif: 'DAY', executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-25' }
    requestMock.mockResolvedValueOnce({ orderId: 'O-NEXT', executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-25', portfolioId: 'PF-PAPER', tradeDate: '2026-12-28', status: 'NEW', fills: [{ fillId: 'F-NEXT', tradeTime: '2026-12-28T09:30:00', voucherNo: 'V-1' }] })
    const created = await createTradeOrder(payload)
    expect(requestMock).toHaveBeenCalledWith({ url: '/trade/orders', method: 'POST', data: payload })
    expect(payload).not.toHaveProperty('tradeDate')
    expect(created).toMatchObject({ executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-25', tradeDate: '2026-12-28', portfolioId: 'PF-PAPER' })
    expect(created.fills[0]).toMatchObject({ tradeTime: '2026-12-28T09:30:00', voucherNo: 'V-1' })

    requestMock.mockResolvedValueOnce({ page: 1, size: 20, total: 1, items: [{ orderId: 'O-LEGACY', executionPolicy: null, signalDate: null, tradeDate: '2026-12-24' }] })
    const legacy = await getTradeOrders()
    expect(legacy.items[0]).toMatchObject({ executionPolicy: '', signalDate: '', tradeDate: '2026-12-24' })
  })

  it('执行结果适配成交、拒绝、跳过与剩余过期明细', async () => {
    requestMock.mockResolvedValue({
      tradeDate: '2026-12-28', accountId: 'SIM-001', participationRate: 0.1, scanned: 4,
      filled: [{ orderId: 'O1', fillId: 'F1', code: '510300', side: 'BUY', qty: 100, fillQty: 40, fillPrice: 4, amount: 160, status: 'PARTIALLY_FILLED', entryId: 'E1', voucherNo: 'V1' }],
      rejected: [{ orderId: 'O2', code: '510300', side: 'BUY', qty: 100, reason: '可用资金不足' }],
      skipped: [{ orderId: 'O3', code: '510300', side: 'BUY', qty: 100, reason: '无行情' }],
      expired: [{ orderId: 'O1', code: '510300', side: 'BUY', qty: 100, remainingQty: 60, reason: 'NEXT_OPEN 当日未成交（剩余未成交）' }],
    })
    const result = await executeTradeOrders({ tradeDate: '2026-12-28', accountId: 'SIM-001', participationRate: 0.1 })
    expect(result).toMatchObject({ scanned: 4, filledCount: 1, rejectedCount: 1, skippedCount: 1, expiredCount: 1, participationRate: '0.1' })
    expect(result.filled[0]).toMatchObject({ fillQty: '40', fillPrice: '4', amount: '160', status: 'PARTIALLY_FILLED', voucherNo: 'V1' })
    expect(result.rejected[0]?.reason).toBe('可用资金不足')
    expect(result.skipped[0]?.reason).toBe('无行情')
    expect(result.expired[0]).toMatchObject({ remainingQty: '60', reason: 'NEXT_OPEN 当日未成交（剩余未成交）' })
  })

  it('执行结果组件展示成交均价、部分成交状态和剩余过期数量', async () => {
    const item = { orderId: 'O1', fillId: 'F1', code: '510300', side: 'BUY', qty: '100', fillQty: '40', fillPrice: '4', remainingQty: '60', amount: '160', status: 'PARTIALLY_FILLED', reason: '', entryId: 'E1', voucherNo: 'V1' }
    const result: TradeExecutionResult = {
      tradeDate: '2026-12-28', accountId: 'SIM-001', participationRate: '0.1', scanned: 2,
      filledCount: 1, rejectedCount: 0, skippedCount: 0, expiredCount: 1,
      filled: [item], rejected: [], skipped: [], expired: [{ ...item, fillId: '', fillQty: null, fillPrice: null, amount: null, status: 'EXPIRED', reason: 'NEXT_OPEN 当日未成交（剩余未成交）', voucherNo: '' }],
    }
    const wrapper = mount(TradeExecutionResultView, { props: { result }, global: { plugins: [ElementPlus] }, attachTo: document.body })
    await nextTick()
    await wrapper.find('.el-tabs__item').trigger('click')
    await nextTick()
    expect(wrapper.text()).toContain('部分成交')
    expect(wrapper.text()).toContain('160.00')
    const expiredTab = wrapper.findAll('.el-tabs__item').find((tab) => tab.text().includes('过期'))
    expect(expiredTab).toBeDefined()
    await expiredTab?.trigger('click')
    await nextTick()
    expect(wrapper.text()).toContain('60')
    expect(wrapper.text()).toContain('NEXT_OPEN 当日未成交（剩余未成交）')
    wrapper.unmount()
  })
})
