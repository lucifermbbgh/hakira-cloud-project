import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EvidenceChain from '@/components/decision/EvidenceChain.vue'

describe('NOVA common components', () => {
  it('exposes loading, error and empty states accessibly', () => {
    const loading = mount(DataState, { props: { loading: true }, global: { stubs: { 'el-button': true } } })
    expect(loading.get('[role="status"]').text()).toContain('正在同步真实数据')
    const error = mount(DataState, { props: { error: 'gateway unavailable' }, global: { stubs: { 'el-button': true } } })
    expect(error.get('[role="alert"]').text()).toContain('gateway unavailable')
    const empty = mount(DataState, { props: { empty: true, emptyText: '今天无需行动' }, global: { stubs: { 'el-button': true } } })
    expect(empty.get('[data-testid="empty-state"]').text()).toContain('今天无需行动')
  })

  it('uses text and semantic classes for statuses', () => {
    const tag = mount(StatusTag, { props: { status: 'HIGH' } })
    expect(tag.classes()).toContain('status-tag--danger')
    expect(tag.text()).toBe('HIGH')
  })

  it('renders signed decimal money with direction classes', () => {
    const positive = mount(MoneyText, { props: { value: '74.30', signed: true } })
    expect(positive.text()).toBe('+74.30')
    expect(positive.classes()).toContain('text-success')
  })

  it('emits evidence navigation without inventing nodes', async () => {
    const chain = mount(EvidenceChain, { props: { ruleId: 'QR-1', runId: 'RUN-1', decisionId: 'QD-1', orderCount: 0, fillCount: 0, active: 'overview' } })
    expect(chain.findAll('.evidence-node')).toHaveLength(6)
    expect(chain.text()).toContain('尚未生成复盘')
    await chain.findAll('.evidence-node')[3]?.trigger('click')
    expect(chain.emitted('select')).toEqual([['orders']])
  })
})
