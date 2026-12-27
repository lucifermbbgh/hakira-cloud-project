<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps } from '@/archive/contracts'
import { getStrategyRuns } from '@/archive/domains/trade/api'
import { date, dateTime, formatNumber, formatPercent, money, statusLabel, strategyName } from '@/archive/domains/trade/format'
import type { StrategyRun } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

defineProps<ArchiveModuleProps>()
const runs = ref<StrategyRun[]>([])
const loading = ref(false)
const error = ref('')
const filters = reactive({ strategy: '', mode: '' })
let sequence = 0

async function load(): Promise<void> {
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  try {
    runs.value = await getStrategyRuns({ strategy: filters.strategy.trim() || undefined, mode: filters.mode || undefined, limit: 50 })
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
}

onMounted(() => { void load() })
</script>

<template>
  <TradeModuleFrame :module-id="entry.id" title="策略运行档案" :kicker="`${entry.english} / RESEARCH EXECUTION`" description="阅读真实历史回测与模拟盘结果；每张档案以策略名称和运行窗口为主，不以运行 ID 代替策略。">
    <TradeSection title="运行检索" eyebrow="LIMIT QUERY · 50" meta="结果数量由服务端 limit 参数控制">
      <form class="strategy-filters" @submit.prevent="load">
        <label>策略标识<input v-model="filters.strategy" placeholder="例如 etf_momentum"></label>
        <label>运行模式<select v-model="filters.mode"><option value="">全部模式</option><option value="BACKTEST">历史回测</option><option value="PAPER">模拟盘</option></select></label>
        <button type="submit" :disabled="loading">{{ loading ? '读取中…' : '读取运行档案' }}</button>
      </form>
    </TradeSection>

    <ArchiveDataState :loading="loading" :error="error" :empty="!runs.length" empty-text="当前条件下没有策略运行记录" @retry="load">
      <div class="strategy-grid">
        <article v-for="run in runs" :key="run.runId" class="strategy-card">
          <header><div><span class="archive-eyebrow">{{ statusLabel(run.mode) }} · {{ date(run.windowStart) }} — {{ date(run.windowEnd) }}</span><h2>{{ strategyName(run) }}</h2></div><ArchiveStatus :status="run.mode" :label="statusLabel(run.mode)" /></header>
          <p>{{ run.tradingDays }} 个交易日 · 基准 {{ run.benchmarkCode || '--' }} · {{ run.fills }} 笔成交</p>
          <dl class="strategy-card__metrics">
            <div><dt>总收益</dt><dd :class="{ 'is-negative': run.totalReturn < 0 }">{{ formatPercent(run.totalReturn) }}</dd></div>
            <div><dt>最大回撤</dt><dd>{{ formatPercent(run.maxDrawdown) }}</dd></div>
            <div><dt>期末权益</dt><dd>{{ money(run.finalEquity) }}</dd></div>
            <div><dt>夏普比率</dt><dd>{{ formatNumber(run.sharpe, 2) }}</dd></div>
          </dl>
          <div class="strategy-card__secondary"><span>年化 {{ formatPercent(run.annualizedReturn) }}</span><span>超额 {{ formatPercent(run.excessReturn) }}</span><span>胜率 {{ formatPercent(run.winRate) }}</span><span>费用 {{ money(run.feesTotal) }}</span></div>
          <footer><ArchiveTechnicalId label="运行技术标识" :value="run.runId" /><time>{{ dateTime(run.createdAt) }}</time></footer>
        </article>
      </div>
    </ArchiveDataState>
  </TradeModuleFrame>
</template>

<style scoped>
.strategy-filters { display: grid; grid-template-columns: minmax(220px, 1fr) minmax(170px, .6fr) auto; align-items: end; gap: 13px; }
.strategy-filters label { display: flex; flex-direction: column; color: var(--archive-muted); font-size: 9px; gap: 7px; }
.strategy-filters input, .strategy-filters select { height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); border-radius: 0; font-size: 11px; }
.strategy-filters button { height: 38px; padding: 0 18px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-size: 10px; }
.strategy-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); gap: 0; }
.strategy-card { display: flex; min-width: 0; min-height: 330px; flex-direction: column; padding: 23px; background: rgba(255,255,255,.16); border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); }
.strategy-card header { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; }
.strategy-card h2 { margin: 10px 0 0; color: var(--archive-ink); font-size: 23px; font-weight: 400; letter-spacing: -.035em; line-height: 1.3; overflow-wrap: anywhere; }
.strategy-card > p { margin: 12px 0 20px; color: var(--archive-muted); font-size: 10px; line-height: 1.7; }
.strategy-card__metrics { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: 0; border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); }
.strategy-card__metrics > div { padding: 13px; border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); }
.strategy-card__metrics dt { color: var(--archive-muted); font-size: 9px; }
.strategy-card__metrics dd { margin: 7px 0 0; color: var(--archive-ready); font-family: var(--archive-mono); font-size: 18px; overflow-wrap: anywhere; }
.strategy-card__metrics dd.is-negative { color: #8a4437; }
.strategy-card__secondary { display: flex; flex-wrap: wrap; padding: 14px 0; color: var(--archive-muted); font-size: 9px; gap: 8px 18px; }
.strategy-card footer { display: flex; align-items: center; justify-content: space-between; margin-top: auto; padding-top: 14px; border-top: 1px solid var(--archive-line); gap: 12px; }
.strategy-card time { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
@media (max-width: 900px) { .strategy-grid { grid-template-columns: 1fr; } }
@media (max-width: 640px) { .strategy-filters { grid-template-columns: 1fr; } .strategy-card { padding: 17px; } .strategy-card footer { align-items: flex-start; flex-direction: column; } }
</style>
