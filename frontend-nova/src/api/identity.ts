import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readNumber, readString } from '@/api/runtime'

export interface CurrentIdentity {
  userId: number
  username: string
  roles: string[]
  permissions: string[]
}

export interface TradeAccount {
  accountId: string
  name: string
  initialCash: string | null
  cashTotal: string | null
  cashAvailable: string | null
}

export async function getCurrentIdentity(): Promise<CurrentIdentity> {
  const record = expectRecord(await request<unknown>({ url: '/rbac/me', method: 'GET' }), '当前身份')
  return {
    userId: readNumber(record, 'userId'),
    username: readString(record, 'username'),
    roles: Array.isArray(record.roles) ? record.roles.map(String) : [],
    permissions: Array.isArray(record.permissions) ? record.permissions.map(String) : [],
  }
}

export async function getTradeAccounts(): Promise<TradeAccount[]> {
  const data = await request<unknown>({ url: '/trade/accounts', method: 'GET' })
  return expectRecordArray(data, '账户列表').map((record) => ({
    accountId: readString(record, 'accountId', 'account_id'),
    name: readString(record, 'name', 'accountName', 'account_name'),
    initialCash: readString(record, 'initialCash', 'initial_cash') || null,
    cashTotal: readString(record, 'cashTotal', 'cash_total') || null,
    cashAvailable: readString(record, 'cashAvailable', 'cash_available') || null,
  }))
}
