<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { getReportTemplates, saveReportTemplates } from '@/api/report'
import type { ReportTemplateLine } from '@/api/report'
import { getErrorMessage } from '@/api/result'
import ReportTemplateEditor from '@/components/accounting/ReportTemplateEditor.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'

const reportCode = 'INCOME_STATEMENT'
const templatesRequest = useRequest(getReportTemplates)
const lines = computed(() => templatesRequest.data.value ?? [])
const saving = ref(false)

async function load(): Promise<void> {
  await templatesRequest.execute(reportCode)
}

async function handleSave(payload: ReportTemplateLine[]): Promise<void> {
  if (!payload.length || payload.some((line) => !line.lineCode || !line.lineName || line.sort < 1)) {
    ElMessage.warning('请完整填写行编码、项目名称和有效排序')
    return
  }
  try {
    await ElMessageBox.confirm(`将覆盖保存利润表模板的 ${payload.length} 行配置，是否继续？`, '保存报表模板', {
      type: 'warning',
      confirmButtonText: '覆盖保存',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  saving.value = true
  try {
    const count = await saveReportTemplates(reportCode, payload)
    ElMessage.success(`报表模板保存成功，共 ${count} 行`)
    await load()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="报表模板管理" description="维护利润表行项目、取数科目、排序和启用状态">
      <template #extra><el-button :icon="Refresh" :loading="templatesRequest.loading.value" @click="load">刷新</el-button></template>
    </PageHeader>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="templatesRequest.loading.value && !templatesRequest.data.value" :error="templatesRequest.error.value" :empty="!lines.length && !templatesRequest.loading.value && !templatesRequest.error.value" empty-text="当前报表没有模板行" @retry="load">
        <ReportTemplateEditor :lines="lines" :saving="saving" @save="handleSave" />
      </DataState>
    </el-card>
  </section>
</template>
