import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))

import type { QuantIndustry, QuantRule } from '@/api/quant'
import QuantRulesView from '@/views/quant/QuantRulesView.vue'
import { buildIndustryTree, metricNumber } from '@/utils/quantResearch'

function industry(industryCode: string, parentCode = ''): QuantIndustry {
  return { industryCode, industryName: industryCode, standardCode: 'TEST', parentCode, level: 1, memberCount: 0 }
}
function rule(ruleId: string, ruleType: string): QuantRule {
  return { ruleId, ruleName: ruleId, ruleType, logicOp: 'AND', industryCode: 'SW21-MED', description: '', status: 'ACTIVE', version: 1, createdBy: 'admin', createdAt: '', updatedAt: '', items: [] }
}

describe('量化研究目录与规则库', () => {
  it('行业树递归保留多个根、后代与孤儿节点', () => {
    const tree = buildIndustryTree([industry('ROOT-A'), industry('LEVEL-2', 'ROOT-A'), industry('LEVEL-3', 'LEVEL-2'), industry('ROOT-B'), industry('ORPHAN', 'MISSING')])
    expect(tree.map((item) => item.industryCode)).toEqual(['ROOT-A', 'ROOT-B', 'ORPHAN'])
    expect(tree[0]?.children[0]?.children[0]?.industryCode).toBe('LEVEL-3')
    expect(tree).toHaveLength(3)
    expect(tree[2]?.unassigned).toBe(true)
  })

  it('数值缺失不被格式化为 0，CNY 只压缩展示', () => {
    expect(metricNumber(null)).toBe('--')
    expect(metricNumber(0)).toBe('0')
    expect(metricNumber(286091265.6, 'CNY')).toBe('2.86 亿')
  })

  it('规则库分类显示真实 EXIT 空态', async () => {
    const wrapper = mount(QuantRulesView, {
      props: { rules: [rule('R-SCORE', 'SCORE'), rule('R-TRIGGER', 'TRIGGER')], metrics: [], industries: [], selectedRuleId: 'R-SCORE', canManage: false },
      global: { plugins: [ElementPlus], stubs: { QuantRunDashboard: true, QuantRuleEditor: true, RouterLink: { template: '<a><slot /></a>' } } },
    })
    expect(wrapper.text()).toContain('SCORE 1')
    expect(wrapper.text()).toContain('TRIGGER 1')
    const exit = wrapper.findAll('.el-radio-button').find((item) => item.text() === 'EXIT 0')
    expect(exit).toBeDefined()
    await exit?.find('input').setValue(true)
    expect(wrapper.text()).toContain('当前没有独立 EXIT 规则实体')
    expect(wrapper.text()).toContain('退出策略不等同于 EXIT 规则')
  })
})
