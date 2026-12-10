import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readAmount, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface TradeAccount {
  accountId: string
  name: string
  initialCash: string | null
  cashTotal: string | null
  cashAvailable: string | null
}

export interface TradePosition {
  code: string
  name: string
  quantity: string | null
  costAmount: string | null
  marketValue: string | null
  unrealizedPnl: string | null
}

export interface TradeReconcile {
  accountId: string
  cashAccount: string | null
  cashLedger: string | null
  diffCash: string | null
  positionCost: string | null
  costLedger: string | null
  diffCost: string | null
  realizedPnl: string | null
  pnlLedger: string | null
  diffPnl: string | null
  positions: TradePosition[]
}

function toAccount(record: UnknownRecord): TradeAccount {
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    name: readString(record, 'name', 'accountName', 'account_name'),
    initialCash: readAmount(record, 'initialCash', 'initial_cash'),
    cashTotal: readAmount(record, 'cashTotal', 'cash_total'),
    cashAvailable: readAmount(record, 'cashAvailable', 'cash_available'),
  }
}

function toPosition(record: UnknownRecord): TradePosition {
  return {
    code: readString(record, 'code', 'instrumentCode', 'instrument_code'),
    name: readString(record, 'name', 'instrumentName', 'instrument_name'),
    quantity: readAmount(record, 'quantity', 'qtyTotal', 'qty_total'),
    costAmount: readAmount(record, 'costAmount', 'cost_amount'),
    marketValue: readAmount(record, 'marketValue', 'market_value'),
    unrealizedPnl: readAmount(record, 'unrealizedPnl', 'unrealized_pnl'),
  }
}

/** 这些接口的 OpenAPI 目前仅声明 Map<String, Object>，在运行时边界做适配。 */
export async function getTradeAccounts(): Promise<TradeAccount[]> {
  const data = await request<unknown>({ url: '/trade/accounts', method: 'GET' })
  return expectRecordArray(data, '账户列表').map(toAccount)
}

export async function getTradePositions(): Promise<TradePosition[]> {
  const data = await request<unknown>({ url: '/trade/positions', method: 'GET' })
  return expectRecordArray(data, '持仓列表').map(toPosition)
}

export async function getTradeReconcile(accountId?: string): Promise<TradeReconcile> {
  const data = await request<unknown>({
    url: '/trade/reconcile',
    method: 'GET',
    params: accountId ? { accountId } : undefined,
  })
  const record = expectRecord(data, '对账结果')
  const positionData = readField(record, 'positions')
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    cashAccount: readAmount(record, 'cashAccount', 'cash_account'),
    cashLedger: readAmount(record, 'cashLedger', 'cash_ledger'),
    diffCash: readAmount(record, 'diffCash', 'diff_cash'),
    positionCost: readAmount(record, 'positionCost', 'position_cost'),
    costLedger: readAmount(record, 'costLedger', 'cost_ledger'),
    diffCost: readAmount(record, 'diffCost', 'diff_cost'),
    realizedPnl: readAmount(record, 'realizedPnl', 'realized_pnl'),
    pnlLedger: readAmount(record, 'pnlLedger', 'pnl_ledger'),
    diffPnl: readAmount(record, 'diffPnl', 'diff_pnl'),
    positions: Array.isArray(positionData)
      ? expectRecordArray(positionData, '对账持仓').map(toPosition)
      : [],
  }
}
