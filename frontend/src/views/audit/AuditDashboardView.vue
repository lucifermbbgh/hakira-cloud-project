<script setup lang="ts">
import { Refresh, VideoPlay } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { getAuditStats, runAuditRules } from '@/api/audit'
import { getErrorMessage } from '@/api/result'
import AuditRunTable from '@/components/audit/AuditRunTable.vue'
import AuditStatsCards from '@/components/audit/AuditStatsCards.vue'
import AuditTrendChart from '@/components/audit/AuditTrendChart.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const statsRequest = useRequest(getAuditStats)
const stats = computed(() => statsRequest.data.value)
const running = ref(false)

async function load(): Promise<void> {
  await statsRequest.execute()
}

async function handleRun(): Promise<void> {
  try {
    await ElMessageBox.confirm('将执行全部启用的审计规则，并记录一次跑批历史。是否继续？', '手动执行审计', {
      type: 'warning',
      confirmButtonText: '执行跑批',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  running.value = true
  try {
    const result = await runAuditRules()
    const message = `跑批完成：${result.ruleCount} 条规则，${result.hitCount} 条命中，${result.newCount} 条新增`
    if (result.status === 'DONE') ElMessage.success(message)
    else ElMessage.warning(`${message}，状态：${result.status || '未知'}`)
    await load()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    running.value = false
  }
}

onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="审计看板" description="监控规则命中、待处置异常与最近审计跑批">
      <template #extra>
        <el-button :icon="Refresh" :loading="statsRequest.loading.value" @click="load">刷新</el-button>
        <el-button type="primary" :icon="VideoPlay" :loading="running" @click="handleRun">手动跑批</el-button>
      </template>
    </PageHeader>
    <DataState :loading="statsRequest.loading.value && !stats" :error="statsRequest.error.value" :empty="!stats && !statsRequest.loading.value && !statsRequest.error.value" @retry="load">
      <template v-if="stats">
        <AuditStatsCards :stats="stats" />
        <div class="dashboard-grid">
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">近 7 天命中趋势</div></template>
            <AuditTrendChart v-if="stats.trend.length" :stats="stats" type="trend" />
            <el-empty v-else description="暂无命中趋势" />
          </el-card>
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">最近跑批</div></template>
            <el-descriptions v-if="stats.lastRun" :column="1" border>
              <el-descriptions-item label="跑批 ID"><span class="entry-id">{{ stats.lastRun.runId }}</span></el-descriptions-item>
              <el-descriptions-item label="开始时间">{{ formatDateTime(stats.lastRun.startTime) }}</el-descriptions-item>
              <el-descriptions-item label="结束时间">{{ formatDateTime(stats.lastRun.endTime) }}</el-descriptions-item>
              <el-descriptions-item label="执行结果"><StatusTag :status="stats.lastRun.status" /></el-descriptions-item>
              <el-descriptions-item label="规则 / 命中 / 新增">{{ stats.lastRun.ruleCount }} / {{ stats.lastRun.hitCount }} / {{ stats.lastRun.newCount }}</el-descriptions-item>
            </el-descriptions>
            <el-empty v-else description="暂无跑批记录" />
          </el-card>
        </div>
        <div class="dashboard-grid audit-distribution-grid">
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">待处置严重度分布</div></template>
            <AuditTrendChart v-if="stats.openBySeverity.length" :stats="stats" type="severity" />
            <el-empty v-else description="暂无待处置异常" />
          </el-card>
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">待处置规则分布</div></template>
            <AuditTrendChart v-if="stats.openByRule.length" :stats="stats" type="rule" />
            <el-empty v-else description="暂无待处置异常" />
          </el-card>
        </div>
        <el-card class="panel-card audit-recent-runs" shadow="never">
          <template #header><div class="panel-title">最近跑批历史 <small>{{ stats.recentRuns.length }} 次</small></div></template>
          <AuditRunTable v-if="stats.recentRuns.length" :runs="stats.recentRuns" />
          <el-empty v-else description="暂无跑批历史" />
        </el-card>
      </template>
    </DataState>
  </section>
</template>
