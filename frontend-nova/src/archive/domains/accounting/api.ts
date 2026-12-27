import { request } from '@/api/http'

export type MoneyValue = string | number | null
export type ReportType = 'balance-sheet' | 'income-statement' | 'cash-flow'

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface AuxItem {
  dimensionCode: string
  dimensionName: string
  valueCode: string
  valueName: string
}

export interface EntryLine {
  accountCode: string
  accountName: string
  description: string
  debitAmount: MoneyValue
  creditAmount: MoneyValue
  aux: AuxItem[]
}

export interface JournalEntry {
  entryId: string
  voucherNo: string
  entryDate: string
  description: string
  totalDebit: MoneyValue
  totalCredit: MoneyValue
  status: string
  entries: EntryLine[]
}

export interface EntrySearchRequest {
  fromDate?: string
  toDate?: string
  accountCode?: string
  status?: string
  page: number
  size: number
}

export interface SubjectOption {
  code: string
  name: string
  category: string
  balanceDirection: string
}

export interface LedgerEntryItem {
  voucherNo: string
  entryDate: string
  description: string
  debitAmount: MoneyValue
  creditAmount: MoneyValue
}

export interface LedgerAccountItem {
  subjectCode: string
  subjectName: string
  openingDebit: MoneyValue
  openingCredit: MoneyValue
  periodDebit: MoneyValue
  periodCredit: MoneyValue
  closingDebit: MoneyValue
  closingCredit: MoneyValue
  entries: LedgerEntryItem[]
}

export interface StatementItem {
  subjectCode: string
  subjectName: string
  amount: MoneyValue
}

export interface BalanceSheet {
  period: string
  assets: StatementItem[]
  liabilities: StatementItem[]
  equity: StatementItem[]
  totalAssets: MoneyValue
  totalLiabilities: MoneyValue
  totalEquity: MoneyValue
  balanced: boolean
}

export interface IncomeStatement {
  period: string
  operatingRevenue: MoneyValue
  operatingCost: MoneyValue
  taxSurcharge: MoneyValue
  sellingExpense: MoneyValue
  adminExpense: MoneyValue
  financeExpense: MoneyValue
  investmentIncome: MoneyValue
  operatingProfit: MoneyValue
  nonOperatingIncome: MoneyValue
  nonOperatingExpense: MoneyValue
  totalProfit: MoneyValue
  incomeTax: MoneyValue
  netProfit: MoneyValue
}

export interface CashFlowStatement {
  period: string
  operatingInflow: MoneyValue
  operatingOutflow: MoneyValue
  operatingNet: MoneyValue
  investingInflow: MoneyValue
  investingOutflow: MoneyValue
  investingNet: MoneyValue
  financingInflow: MoneyValue
  financingOutflow: MoneyValue
  financingNet: MoneyValue
  netIncrease: MoneyValue
}

export interface BudgetItem {
  subjectCode: string
  subjectName: string
  budgetAmount: MoneyValue
  actualAmount: MoneyValue
  variance: MoneyValue
  overBudget: boolean
}

export interface BudgetPage extends PageResult<BudgetItem> {
  period: string
  totalBudget: MoneyValue
  totalActual: MoneyValue
  totalVariance: MoneyValue
}

export interface ReportCoverageLine {
  lineCode: string
  lineName: string
  mapped: boolean
  zeroFilled: boolean
  value: MoneyValue
}

export interface ReportCoverage {
  templateId: string
  reportType: string
  period: string
  sheet: string
  totalLines: number
  mappedLines: number
  zeroFilledLines: number
  renderedLines: number
  unmappedLines: number
  lines: ReportCoverageLine[]
}

export interface ReportExportLog {
  id: string
  reportType: string
  period: string
  format: string
  templateId: string
  operator: string
  status: string
  ip: string
  createdAt: string
}

export interface ReconciliationRun {
  runId: string
  startTime: string
  endTime: string
  ruleCount: number
  hitCount: number
  status: string
}

export interface ReconciliationResult {
  ruleCode: string
  ruleName: string
  status: string
  hitCount: number
  detail: string
  createdAt: string
}

type UnknownRecord = Record<string, unknown>

function record(value: unknown, label: string): UnknownRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(`${label}响应格式不正确`)
  return value as UnknownRecord
}

function records(value: unknown, label: string): UnknownRecord[] {
  if (!Array.isArray(value)) throw new Error(`${label}响应格式不正确`)
  return value.map((item) => record(item, label))
}

function field(source: UnknownRecord, ...keys: string[]): unknown {
  for (const key of keys) {
    if (source[key] !== undefined && source[key] !== null) return source[key]
  }
  return undefined
}

function text(source: UnknownRecord, ...keys: string[]): string {
  const value = field(source, ...keys)
  return value === undefined || value === null ? '' : String(value)
}

function money(source: UnknownRecord, ...keys: string[]): MoneyValue {
  const value = field(source, ...keys)
  return typeof value === 'string' || typeof value === 'number' ? value : null
}

function numeric(source: UnknownRecord, ...keys: string[]): number {
  const value = Number(field(source, ...keys) ?? 0)
  return Number.isFinite(value) ? value : 0
}

function adaptEntry(value: unknown): JournalEntry {
  const item = record(value, '凭证')
  return {
    entryId: text(item, 'entryId', 'entry_id'),
    voucherNo: text(item, 'voucherNo', 'voucher_no'),
    entryDate: text(item, 'entryDate', 'entry_date'),
    description: text(item, 'description'),
    totalDebit: money(item, 'totalDebit', 'total_debit'),
    totalCredit: money(item, 'totalCredit', 'total_credit'),
    status: text(item, 'status'),
    entries: records(field(item, 'entries') ?? [], '凭证分录').map((line) => ({
      accountCode: text(line, 'accountCode', 'account_code', 'subjectCode', 'subject_code'),
      accountName: text(line, 'accountName', 'account_name', 'subjectName', 'subject_name'),
      description: text(line, 'description'),
      debitAmount: money(line, 'debitAmount', 'debit_amount'),
      creditAmount: money(line, 'creditAmount', 'credit_amount'),
      aux: records(field(line, 'aux') ?? [], '辅助核算').map((aux) => ({
        dimensionCode: text(aux, 'dimensionCode', 'dimension_code'),
        dimensionName: text(aux, 'dimensionName', 'dimension_name'),
        valueCode: text(aux, 'valueCode', 'value_code'),
        valueName: text(aux, 'valueName', 'value_name'),
      })),
    })),
  }
}

function adaptLedgerEntry(value: unknown): LedgerEntryItem {
  const item = record(value, '账簿分录')
  return {
    voucherNo: text(item, 'voucherNo', 'voucher_no'),
    entryDate: text(item, 'entryDate', 'entry_date'),
    description: text(item, 'description'),
    debitAmount: money(item, 'debitAmount', 'debit_amount'),
    creditAmount: money(item, 'creditAmount', 'credit_amount'),
  }
}

function adaptStatementItem(value: unknown): StatementItem {
  const item = record(value, '报表项目')
  return {
    subjectCode: text(item, 'subjectCode', 'subject_code'),
    subjectName: text(item, 'subjectName', 'subject_name'),
    amount: money(item, 'amount'),
  }
}

export async function searchEntries(payload: EntrySearchRequest): Promise<PageResult<JournalEntry>> {
  const data = record(await request<unknown>({ url: '/entry/search', method: 'POST', data: payload }), '凭证分页')
  return {
    items: records(field(data, 'items') ?? [], '凭证分页').map(adaptEntry),
    total: numeric(data, 'total'),
    page: numeric(data, 'page') || payload.page,
    size: numeric(data, 'size') || payload.size,
  }
}

export async function getEntry(entryId: string): Promise<JournalEntry> {
  return adaptEntry(await request<unknown>({ url: `/entry/${encodeURIComponent(entryId)}`, method: 'GET' }))
}

export async function getSubjects(): Promise<SubjectOption[]> {
  const data = await request<unknown>({ url: '/subject/list', method: 'GET' })
  return records(data, '科目字典').map((item) => ({
    code: text(item, 'subjectCode', 'subject_code'),
    name: text(item, 'subjectName', 'subject_name'),
    category: text(item, 'category'),
    balanceDirection: text(item, 'balanceDirection', 'balance_direction'),
  }))
}

export async function getGeneralLedger(period: string): Promise<LedgerAccountItem[]> {
  const data = await request<unknown>({ url: '/report/ledger', method: 'GET', params: { period } })
  return records(data, '总账').map((item) => ({
    subjectCode: text(item, 'subjectCode', 'subject_code'),
    subjectName: text(item, 'subjectName', 'subject_name'),
    openingDebit: money(item, 'openingDebit', 'opening_debit'),
    openingCredit: money(item, 'openingCredit', 'opening_credit'),
    periodDebit: money(item, 'periodDebit', 'period_debit'),
    periodCredit: money(item, 'periodCredit', 'period_credit'),
    closingDebit: money(item, 'closingDebit', 'closing_debit'),
    closingCredit: money(item, 'closingCredit', 'closing_credit'),
    entries: records(field(item, 'entries') ?? [], '总账分录').map(adaptLedgerEntry),
  }))
}

export async function getDetailLedger(subjectCode: string, period: string): Promise<LedgerEntryItem[]> {
  const data = await request<unknown>({ url: '/report/detail-ledger', method: 'GET', params: { subjectCode, period } })
  return records(data, '明细账').map(adaptLedgerEntry)
}

export async function getJournal(period: string): Promise<LedgerEntryItem[]> {
  const data = await request<unknown>({ url: '/report/journal', method: 'GET', params: { period } })
  return records(data, '日记账').map(adaptLedgerEntry)
}

export async function getBalanceSheet(period: string): Promise<BalanceSheet> {
  const item = record(await request<unknown>({ url: '/report/balance-sheet', method: 'GET', params: { period } }), '资产负债表')
  return {
    period: text(item, 'period'),
    assets: records(field(item, 'assets') ?? [], '资产项目').map(adaptStatementItem),
    liabilities: records(field(item, 'liabilities') ?? [], '负债项目').map(adaptStatementItem),
    equity: records(field(item, 'equity') ?? [], '权益项目').map(adaptStatementItem),
    totalAssets: money(item, 'totalAssets', 'total_assets'),
    totalLiabilities: money(item, 'totalLiabilities', 'total_liabilities'),
    totalEquity: money(item, 'totalEquity', 'total_equity'),
    balanced: field(item, 'balanced') === true,
  }
}

export async function getIncomeStatement(period: string): Promise<IncomeStatement> {
  const item = record(await request<unknown>({ url: '/report/income-statement', method: 'GET', params: { period } }), '利润表')
  return {
    period: text(item, 'period'),
    operatingRevenue: money(item, 'operatingRevenue'), operatingCost: money(item, 'operatingCost'),
    taxSurcharge: money(item, 'taxSurcharge'), sellingExpense: money(item, 'sellingExpense'),
    adminExpense: money(item, 'adminExpense'), financeExpense: money(item, 'financeExpense'),
    investmentIncome: money(item, 'investmentIncome'), operatingProfit: money(item, 'operatingProfit'),
    nonOperatingIncome: money(item, 'nonOperatingIncome'), nonOperatingExpense: money(item, 'nonOperatingExpense'),
    totalProfit: money(item, 'totalProfit'), incomeTax: money(item, 'incomeTax'), netProfit: money(item, 'netProfit'),
  }
}

export async function getCashFlowStatement(period: string): Promise<CashFlowStatement> {
  const item = record(await request<unknown>({ url: '/report/cash-flow', method: 'GET', params: { period } }), '现金流量表')
  return {
    period: text(item, 'period'),
    operatingInflow: money(item, 'operatingInflow'), operatingOutflow: money(item, 'operatingOutflow'),
    operatingNet: money(item, 'operatingNet'), investingInflow: money(item, 'investingInflow'),
    investingOutflow: money(item, 'investingOutflow'), investingNet: money(item, 'investingNet'),
    financingInflow: money(item, 'financingInflow'), financingOutflow: money(item, 'financingOutflow'),
    financingNet: money(item, 'financingNet'), netIncrease: money(item, 'netIncrease'),
  }
}

export async function getReportCoverage(reportType: ReportType, period: string): Promise<ReportCoverage> {
  const item = record(await request<unknown>({ url: '/report/render/coverage', method: 'GET', params: { reportType, period } }), '模板覆盖')
  return {
    templateId: text(item, 'templateId'), reportType: text(item, 'reportType'), period: text(item, 'period'), sheet: text(item, 'sheet'),
    totalLines: numeric(item, 'totalLines'), mappedLines: numeric(item, 'mappedLines'), zeroFilledLines: numeric(item, 'zeroFilledLines'),
    renderedLines: numeric(item, 'renderedLines'), unmappedLines: numeric(item, 'unmappedLines'),
    lines: records(field(item, 'lines') ?? [], '模板覆盖明细').map((line) => ({
      lineCode: text(line, 'lineCode'), lineName: text(line, 'lineName'), mapped: field(line, 'mapped') === true,
      zeroFilled: field(line, 'zeroFilled') === true, value: money(line, 'value'),
    })),
  }
}

export async function getReportExportLogs(page: number, size: number): Promise<PageResult<ReportExportLog>> {
  const item = record(await request<unknown>({ url: '/report/export/logs', method: 'GET', params: { page, size } }), '报表导出日志')
  return {
    items: records(field(item, 'items') ?? [], '报表导出日志').map((log) => ({
      id: text(log, 'id'), reportType: text(log, 'reportType'), period: text(log, 'period'), format: text(log, 'format'),
      templateId: text(log, 'templateId'), operator: text(log, 'operator'), status: text(log, 'status'), ip: text(log, 'ip'), createdAt: text(log, 'createdAt'),
    })),
    total: numeric(item, 'total'), page: numeric(item, 'page') || page, size: numeric(item, 'size') || size,
  }
}

async function getBudgetPage(url: string, period: string, page: number, size: number): Promise<BudgetPage> {
  const item = record(await request<unknown>({ url, method: 'GET', params: { period, page, size } }), '预算分页')
  return {
    period: text(item, 'period'),
    items: records(field(item, 'items') ?? [], '预算项目').map((budget) => ({
      subjectCode: text(budget, 'subjectCode', 'subject_code'), subjectName: text(budget, 'subjectName', 'subject_name'),
      budgetAmount: money(budget, 'budgetAmount'), actualAmount: money(budget, 'actualAmount'), variance: money(budget, 'variance'),
      overBudget: field(budget, 'overBudget') === true,
    })),
    total: numeric(item, 'total'), page: numeric(item, 'page') || page, size: numeric(item, 'size') || size,
    totalBudget: money(item, 'totalBudget'), totalActual: money(item, 'totalActual'), totalVariance: money(item, 'totalVariance'),
  }
}

export function getBudgetExecution(period: string, page: number, size: number): Promise<BudgetPage> {
  return getBudgetPage('/budget/query/page', period, page, size)
}

export function getBudgetVariance(period: string, page: number, size: number): Promise<BudgetPage> {
  return getBudgetPage('/budget/variance/page', period, page, size)
}

export async function getReconciliationRuns(): Promise<ReconciliationRun[]> {
  const data = await request<unknown>({ url: '/task/reconciliation/runs', method: 'GET' })
  return records(data, '对账运行').map((item) => ({
    runId: text(item, 'runId', 'run_id'), startTime: text(item, 'startTime', 'start_time'), endTime: text(item, 'endTime', 'end_time'),
    ruleCount: numeric(item, 'ruleCount', 'rule_count'), hitCount: numeric(item, 'hitCount', 'hit_count'), status: text(item, 'status'),
  }))
}

export async function getReconciliationResults(runId?: string): Promise<ReconciliationResult[]> {
  const data = await request<unknown>({ url: '/task/reconciliation/results', method: 'GET', params: { runId: runId || undefined } })
  return records(data, '对账结果').map((item) => ({
    ruleCode: text(item, 'ruleCode', 'rule_code'), ruleName: text(item, 'ruleName', 'rule_name'), status: text(item, 'status'),
    hitCount: numeric(item, 'hitCount', 'hit_count'), detail: text(item, 'detail'), createdAt: text(item, 'createdAt', 'created_at'),
  }))
}
