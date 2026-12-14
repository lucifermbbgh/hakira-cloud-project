import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'

import AckDialog from '@/components/audit/AckDialog.vue'
import type { AuditFinding } from '@/types/audit'

const finding: AuditFinding = {
  findingId: 'F1',
  ruleCode: 'BIG_AMOUNT',
  ruleName: '大额成交',
  severity: 'MEDIUM',
  entityType: 'TRADE_FILL',
  entityId: 'FILL-1',
  detail: '单笔成交超过阈值',
  status: 'OPEN',
  firstSeen: '2026-12-08 09:00:00',
  lastSeen: '2026-12-08 10:00:00',
  ackBy: '',
  ackTime: '',
  ackNote: '',
}

describe('审计处置弹窗', () => {
  it('展示命中并提交默认解决状态与备注', async () => {
    const wrapper = mount(AckDialog, {
      props: { modelValue: true, finding },
      attachTo: document.body,
      global: { plugins: [ElementPlus] },
    })
    await nextTick()
    expect(document.body.textContent).toContain('大额成交')
    const textarea = document.querySelector('textarea')
    expect(textarea).not.toBeNull()
    if (!textarea) return
    textarea.value = '已核对原始成交'
    textarea.dispatchEvent(new Event('input', { bubbles: true }))
    await nextTick()
    const submit = document.querySelector('.el-dialog__footer .el-button--primary')
    expect(submit).not.toBeNull()
    if (!submit) return
    submit.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await nextTick()
    expect(wrapper.emitted('submit')?.[0]).toEqual([{ status: 'RESOLVED', note: '已核对原始成交' }])
    wrapper.unmount()
  })
})
