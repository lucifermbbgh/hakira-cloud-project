import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { getArchiveDirectoryEntry } from '@/archive/directory'
import auditModules from '@/archive/domains/audit'
import { getAuditStats, getAuditTrace, getChainReconciles } from '@/archive/domains/audit/api'

const { requestMock } = vi.hoisted(() => ({ requestMock: vi.fn() }))
vi.mock('@/api/http', () => ({ request: requestMock }))

interface RequestConfig {
  url?: string
  method?: string
  params?: Record<string, unknown>
}

const run = {
  run_id: 'RUN-20261226-1', rule_count: 8, hit_count: 2, new_count: 1,
  start_time: '2026-12-26 09:00:00', end_time: '2026-12-26 09:00:04', status: 'DONE', error: '',
}

const stats = {
  totalFindings: 3,
  openFindings: 1,
  statusCounts: { OPEN: 1, RESOLVED: 2 },
  openBySeverity: [{ severity: 'HIGH', cnt: 1 }],
  openByRule: [{ rule_code: 'R-BALANCE', rule_name: '凭证借贷平衡检查', cnt: 1 }],
  trend: [{ day: '2026-12-26', cnt: 2 }],
  lastRun: run,
  recentRuns: [run],
}

const rules = [{ rule_code: 'R-BALANCE', rule_name: '凭证借贷平衡检查', severity: 'HIGH', entity_type: 'JOURNAL_ENTRY', enabled: 1 }]
const findings = [{
  finding_id: 'F-1', rule_code: 'R-BALANCE', rule_name: '凭证借贷平衡检查', severity: 'HIGH',
  entity_type: 'JOURNAL_ENTRY', entity_id: 'ENTRY/1', detail: '凭证借贷金额不一致，差额 120.00 元',
  status: 'OPEN', first_seen: '2026-12-26 09:00:00', last_seen: '2026-12-26 10:00:00',
  ack_by: '', ack_time: '', ack_note: '',
}]
const logs = [
  { logId: 1, operation: 'POST_ENTRY', operator: '张会计', entityType: 'JOURNAL_ENTRY', entityId: 'ENTRY/1', detail: '凭证号=记-2026-001, 借方=1200.00, 贷方=1200.00', createTime: '2026-12-26 10:00:00' },
  { logId: 2, operation: 'BUDGET_SET', operator: '李财务', entityType: 'BUDGET', entityId: '202612', detail: '科目=1001，金额=2000', createTime: '2026-12-26 09:30:00' },
]
const trace = {
  entryId: 'ENTRY/1', voucherNo: '记-2026-001', entryDate: '2026-12-26', description: '采购办公设备', status: 'POSTED',
  totalDebit: 1200, totalCredit: '1200.00',
  lines: [{ lineId: 11, subjectCode: '1001', subjectName: '库存现金', debitAmount: 1200, creditAmount: 0, aux: [{ dimensionCode: 'DEPARTMENT', valueCode: 'FIN' }] }],
  movements: [{ movementId: 'MOV-1', direction: 'IN', quantity: 2, itemCode: 'OFFICE-1', itemName: '办公设备' }],
}
const verification = {
  valid: true, chainValid: true, blockCount: 8, recordCount: 3,
  voucherRecords: 119, matchedVouchers: 119, mismatchedVouchers: 0,
  auditRecords: 136, matchedAudit: 136, mismatchedAudit: 0,
  periodRecords: 1, periodsAnchoredCurrent: 1, matchedPeriods: 1, mismatchedPeriods: 0,
  unanchoredPeriods: [], unanchoredVouchers: 2, unanchoredAuditEvents: 1, checkedAt: '2026-12-26 10:05:00', issues: [],
}
const blocks = [{ height: 8, blockHash: 'block-hash', prevHash: 'prev-hash', merkleRoot: 'merkle-root', anchorType: 'MIXED', period: '202612', itemCount: 3, note: 'VOUCHER=1, AUDIT_EVENT=1, PERIOD=1', createdAt: '2026-12-26 10:01:00' }]
const reconciles = [{
  runId: 'CR-1', runTime: '2026-12-26 10:05:00', chainValid: true, blockCount: 8, recordCount: 3,
  anchoredVouchers: 119, matchedVouchers: 119, mismatchedVouchers: 0, unanchoredVouchers: 2,
  status: 'PASS', detail: '链完整性正常；凭证存证与当前账簿一致。',
}]

function responseFor(config: RequestConfig): unknown {
  const page = Number(config.params?.page ?? 1)
  const size = Number(config.params?.size ?? 20)
  if (config.url?.startsWith('/audit/trace/')) return trace
  switch (config.url) {
    case '/audit/stats': return stats
    case '/audit/rules': return rules
    case '/audit/findings': return findings
    case '/audit/runs': return [run]
    case '/audit/logs/page': return { items: logs, total: 42, page, size }
    case '/chain/verify': return verification
    case '/chain/blocks': return { items: blocks, total: 21, page, size }
    case '/chain/reconciles': return reconciles
    default: throw new Error(`Unexpected request: ${config.method} ${config.url}`)
  }
}

function mountModule(id: string) {
  const component = auditModules[id]
  const entry = getArchiveDirectoryEntry(id)
  if (!component || !entry) throw new Error(`Missing audit module fixture: ${id}`)
  return mount(component, { props: { entry } })
}

beforeEach(() => {
  requestMock.mockReset()
  requestMock.mockImplementation(async (config: RequestConfig) => responseFor(config))
})

afterEach(() => {
  for (const [config] of requestMock.mock.calls) expect((config as RequestConfig).method).toBe('GET')
})

describe('Archive OS audit and evidence domain', () => {
  it('registers exactly the seven required modules', () => {
    expect(Object.keys(auditModules)).toEqual([
      'audit-dashboard', 'audit-findings', 'audit-rules', 'audit-runs', 'audit-logs', 'audit-trace', 'audit-chain',
    ])
  })

  it('renders every module with real human-readable records and root identity', async () => {
    const expectedText: Record<string, string> = {
      'audit-dashboard': '凭证借贷平衡检查',
      'audit-findings': '凭证借贷金额不一致',
      'audit-rules': '凭证借贷平衡检查',
      'audit-runs': '规则执行结果与异常说明',
      'audit-logs': '张会计 · 凭证记账',
      'audit-trace': '请先从左侧选择一张真实凭证',
      'audit-chain': '完整性校验通过',
    }
    for (const [id, text] of Object.entries(expectedText)) {
      const wrapper = mountModule(id)
      await flushPromises()
      expect(wrapper.attributes('data-testid')).toBe('archive-domain-module')
      expect(wrapper.attributes('data-module-id')).toBe(id)
      expect(wrapper.text()).toContain(text)
      expect(wrapper.text()).not.toContain('{"')
      wrapper.unmount()
    }
  })

  it('adapts snake_case audit maps and current chain reconcile fields', async () => {
    const auditStats = await getAuditStats()
    expect(auditStats.lastRun).toMatchObject({ runId: 'RUN-20261226-1', ruleCount: 8, hitCount: 2 })
    expect(auditStats.openByRule[0]).toMatchObject({ ruleName: '凭证借贷平衡检查', count: 1 })

    const history = await getChainReconciles()
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/chain/reconciles', method: 'GET', params: { limit: 50 } })
    expect(history[0]).toMatchObject({ runId: 'CR-1', runTime: '2026-12-26 10:05:00', matchedVouchers: 119, status: 'PASS' })

    const detail = await getAuditTrace('ENTRY/1')
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/audit/trace/ENTRY%2F1', method: 'GET' })
    expect(detail).toMatchObject({ voucherNo: '记-2026-001', totalDebit: '1200', totalCredit: '1200.00' })
    expect(detail.lines[0]?.aux[0]).toEqual({ dimensionCode: 'DEPARTMENT', valueCode: 'FIN' })
  })

  it('loads a selected real voucher and displays the complete trace with formatted values', async () => {
    const wrapper = mountModule('audit-trace')
    await flushPromises()
    expect(requestMock.mock.calls.some(([config]) => (config as RequestConfig).url?.startsWith('/audit/trace/'))).toBe(false)

    await wrapper.get('[data-testid="trace-candidate"]').trigger('click')
    await flushPromises()
    expect(requestMock).toHaveBeenCalledWith({ url: '/audit/trace/ENTRY%2F1', method: 'GET' })
    expect(wrapper.text()).toContain('凭证 记-2026-001')
    expect(wrapper.text()).toContain('采购办公设备')
    expect(wrapper.text()).toContain('库存现金')
    expect(wrapper.text()).toContain('办公设备')
    expect(wrapper.text()).toContain('1,200.00')
    expect(wrapper.text()).toContain('2026-12-26')
    expect(wrapper.text()).toContain('已记账')
    wrapper.unmount()
  })

  it('uses only the findings status and limit contract', async () => {
    const wrapper = mountModule('audit-findings')
    await flushPromises()
    await wrapper.get('select[aria-label="按复核状态筛选"]').setValue('OPEN')
    await wrapper.get('select[aria-label="异常命中读取上限"]').setValue('200')
    await flushPromises()
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/audit/findings', method: 'GET', params: { status: 'OPEN', limit: 200 },
    })
    expect(wrapper.text()).toContain('不提供服务端分页')
    wrapper.unmount()
  })

  it('requests real server pages for logs and chain blocks', async () => {
    const logWrapper = mountModule('audit-logs')
    await flushPromises()
    await logWrapper.get('[data-testid="audit-next-page"]').trigger('click')
    await flushPromises()
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/audit/logs/page', method: 'GET', params: { page: 2, size: 20 } })
    expect(logWrapper.text()).toContain('第 2 / 3 页')
    logWrapper.unmount()

    const chainWrapper = mountModule('audit-chain')
    await flushPromises()
    expect(chainWrapper.text()).toContain('119 / 119')
    expect(chainWrapper.text()).toContain('2026 年 12 月')
    expect(chainWrapper.text()).toContain('凭证 1 条 · 审计事件 1 条 · 期间快照 1 条')
    await chainWrapper.get('[data-testid="audit-next-page"]').trigger('click')
    await flushPromises()
    expect(requestMock.mock.calls.some(([config]) => {
      const request = config as RequestConfig
      return request.url === '/chain/blocks' && request.params?.page === 2 && request.params?.size === 20
    })).toBe(true)
    chainWrapper.unmount()
  })

  it('shows request errors and retries the same read endpoint', async () => {
    requestMock.mockRejectedValueOnce(new Error('gateway unavailable'))
    const wrapper = mountModule('audit-rules')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('gateway unavailable')

    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('凭证借贷平衡检查')
    expect(requestMock.mock.calls.filter(([config]) => (config as RequestConfig).url === '/audit/rules')).toHaveLength(2)
    wrapper.unmount()
  })

  it('keeps an empty real result empty instead of fabricating records', async () => {
    requestMock.mockImplementation(async (config: RequestConfig) => config.url === '/audit/findings' ? [] : responseFor(config))
    const wrapper = mountModule('audit-findings')
    await flushPromises()
    expect(wrapper.get('[data-testid="archive-empty-state"]').text()).toContain('当前筛选条件下没有审计异常')
    expect(wrapper.text()).not.toContain('凭证借贷金额不一致')
    wrapper.unmount()
  })
})
