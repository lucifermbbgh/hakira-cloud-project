import ElementPlus, { ElMessageBox } from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { createQuantDecision } from '@/api/quant'
import type { QuantRule, QuantRun } from '@/api/quant'
import DecisionCreateFromRunDialog from '@/components/quant/DecisionCreateFromRunDialog.vue'
import { useTradeAccountStore } from '@/stores/tradeAccount'

vi.mock('@/api/quant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/quant')>()
  return { ...actual, createQuantDecision: vi.fn() }
})
const createMock = vi.mocked(createQuantDecision)
const run: QuantRun = { runId: 'QRUN-1', ruleId: 'QR-1', ruleVersion: 1, tradeDate: '2026-12-16', industryCode: 'SW21-MED', status: 'DONE', universeSize: 79, hitCount: 10, topN: 10, createdAt: '2026-12-29T17:09:09' }
const rule: QuantRule = { ruleId: 'QR-1', ruleName: '医药趋势质量评分', ruleType: 'SCORE', logicOp: 'AND', industryCode: 'SW21-MED', description: '', topN: 10, status: 'ACTIVE', items: [] }
const decision = { decisionId: 'QD-NEW', decisionDate: '2026-12-16', ruleId: 'QR-1', ruleVersion: 1, runId: 'QRUN-1', accountId: 'SIM-QTEST-01', totalBudget: 100000, maxItems: 10, status: 'DRAFT', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '' }

function mountDialog(currentRun = run) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const store = useTradeAccountStore()
  store.accounts = [{ accountId: 'SIM-QTEST-01', name: '量化对照-AI', initialCash: '100000', cashTotal: '90000', cashAvailable: '90000' }]
  store.selectedAccountId = 'SIM-QTEST-01'
  return mount(DecisionCreateFromRunDialog, { props: { modelValue: true, run: currentRun, rule, canManage: true }, global: { plugins: [ElementPlus, pinia] }, attachTo: document.body })
}

describe('从已选运行创建 BUY 草案', () => {
  beforeEach(() => { createMock.mockReset(); createMock.mockResolvedValue({ decision, items: [], review: null }); document.body.innerHTML = '' })
  it('展示来源上下文，历史批次提交时携带回补原因', async () => {
    const confirmMock = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm')
    const wrapper = mountDialog()
    await flushPromises()
    expect(wrapper.text()).toContain('医药趋势质量评分')
    expect(wrapper.text()).toContain('QRUN-1')
    expect(wrapper.text()).toContain('BACKFILL 历史回补')
    expect(wrapper.text()).toContain('退出策略（中文模板）')
    expect(wrapper.text()).not.toContain('退出策略 JSON')
    expect(createMock).not.toHaveBeenCalled()
    const submit = wrapper.find('[data-testid="submit-run-decision"]')
    expect(submit.attributes('disabled')).toBeDefined()
    await wrapper.find('[data-testid="backfill-reason"]').setValue('复核历史策略')
    await flushPromises()
    expect(submit.attributes('disabled')).toBeUndefined()
    await submit.trigger('click')
    await flushPromises()
    expect(confirmMock).toHaveBeenCalled()
    expect(createMock).toHaveBeenCalledWith(expect.objectContaining({
      runId: 'QRUN-1', accountId: 'SIM-QTEST-01', backfill: true, backfillReason: '复核历史策略',
      exitPolicy: { takeProfitNetPct: 0.005, stopLossPct: 0.03, stopRule: 'T+1_OPEN_GAP_OR_INTRADAY', timeExit: 'T+1_CLOSE' },
    }))
    expect(wrapper.emitted('created')?.[0]?.[0]).toMatchObject({ decisionId: 'QD-NEW' })
    wrapper.unmount()
  })

  it('没有入选或命中标的时禁止创建', async () => {
    const wrapper = mountDialog({ ...run, hitCount: 0, topN: 0 })
    await flushPromises()
    expect(wrapper.text()).toContain('没有入选或命中标的')
    expect(wrapper.find('[data-testid="submit-run-decision"]').attributes('disabled')).toBeDefined()
    expect(createMock).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
