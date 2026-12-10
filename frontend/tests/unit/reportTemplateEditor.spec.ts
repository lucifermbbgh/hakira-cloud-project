import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'

import ReportTemplateEditor from '@/components/accounting/ReportTemplateEditor.vue'
import type { ReportTemplateLine } from '@/api/report'

const lines: ReportTemplateLine[] = [
  { id: 21, reportCode: 'INCOME_STATEMENT', lineCode: 'operatingRevenue', lineName: '营业收入', subjectCodes: '6001,6051', sort: 1, status: 1 },
]

describe('报表模板编辑器', () => {
  it('编辑项目名称并提交独立草稿', async () => {
    const wrapper = mount(ReportTemplateEditor, { props: { lines }, global: { plugins: [ElementPlus] } })
    await nextTick()
    await flushPromises()
    await wrapper.get('.el-table__body .el-input input').setValue('营业收入（测试）')
    await wrapper.get('.template-editor-footer .el-button--primary').trigger('click')
    const payload = wrapper.emitted('save')?.[0]?.[0] as ReportTemplateLine[]
    expect(payload[0]?.lineName).toBe('营业收入（测试）')
    expect(lines[0]?.lineName).toBe('营业收入')
  })
})
