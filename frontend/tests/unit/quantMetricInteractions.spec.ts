import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'

import type { QuantMetric } from '@/api/quant'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import QuantMetricParameterEditor from '@/components/quant/QuantMetricParameterEditor.vue'

const metric: QuantMetric = { metricCode: 'RSI14', metricName: '14日RSI', category: '超买超卖', direction: 'NEUTRAL', unit: 'point', windowDays: 14, formula: 'Wilder RSI(14)', description: 'RSI健康分', version: 'v1', status: 'ACTIVE' }

describe('指标参数与证据交互', () => {
  it('参数草稿可编辑，实例保存保持禁用且不冒充后端重算', async () => {
    const wrapper = mount(QuantMetricParameterEditor, { props: { metric }, global: { plugins: [ElementPlus] } })
    const windowInput = wrapper.find('input[type="number"]')
    await windowInput.setValue('30')
    expect(wrapper.text()).toContain('不会重算或篡改已返回的观测值')
    expect(wrapper.find('textarea').element.value).toContain('"windowDays": 30')
    expect(wrapper.get('[data-testid="metric-save-instance"]').attributes('disabled')).toBeDefined()
  })

  it('指标弹窗用实际值、阈值和后端 pass 解释判定', async () => {
    const wrapper = mount(QuantMetricEvidenceDialog, {
      props: { modelValue: true, metric, observation: { code: '000423', name: '东阿阿胶', tradeDate: '2026-12-22', value: 64.820214, operator: '<', threshold1: 70, pass: true, sourceLabel: '真实 TRIGGER run' } },
      global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body,
    })
    await nextTick()
    expect(document.body.textContent).toContain('Wilder RSI(14)')
    expect(document.body.textContent).toContain('64.820214 < 70 → 通过（后端返回）')
    expect(document.body.textContent).toContain('东阿阿胶')
    wrapper.unmount()
  })
})
