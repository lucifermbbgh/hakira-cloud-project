<script setup lang="ts">
import { computed } from 'vue'

export type EvidenceNode = 'rule' | 'run' | 'decision' | 'orders' | 'fills' | 'review'

const props = defineProps<{ ruleId: string | null; runId: string | null; decisionId: string; orderCount: number; fillCount: number; reviewId?: string; active: string }>()
const emit = defineEmits<{ select: [EvidenceNode] }>()
const nodes = computed(() => [
  { id: 'rule' as const, index: '01', label: '规则', english: 'RULE', value: props.ruleId || '未记录 / 不适用', state: props.ruleId ? 'READY' : 'EMPTY', target: 'overview' },
  { id: 'run' as const, index: '02', label: '运行', english: 'RUN', value: props.runId || '未记录 / 不适用', state: props.runId ? 'READY' : 'EMPTY', target: 'overview' },
  { id: 'decision' as const, index: '03', label: '决策', english: 'DECISION', value: props.decisionId, state: 'READY', target: 'overview' },
  { id: 'orders' as const, index: '04', label: '委托', english: 'ORDERS', value: `${props.orderCount} 笔关联委托`, state: props.orderCount ? 'LINKED' : 'EMPTY', target: 'execution' },
  { id: 'fills' as const, index: '05', label: '成交', english: 'FILLS', value: `${props.fillCount} 笔成交流水`, state: props.fillCount ? 'LINKED' : 'EMPTY', target: 'execution' },
  { id: 'review' as const, index: '06', label: '复盘', english: 'REVIEW', value: props.reviewId || '尚未生成复盘', state: props.reviewId ? 'CLOSED' : 'EMPTY', target: 'review' },
])
function select(node: EvidenceNode): void {
  emit('select', node)
}
</script>

<template>
  <div class="evidence-chain" data-testid="evidence-chain">
    <template v-for="(node, index) in nodes" :key="node.id">
      <button class="evidence-node" :class="{ 'is-empty': node.state === 'EMPTY', 'is-active': active === node.target }" @click="select(node.id)">
        <span class="evidence-node__top"><b>{{ node.index }}</b><i :class="node.state === 'EMPTY' ? 'is-empty' : ''">{{ node.state }}</i></span>
        <span class="evidence-node__label">{{ node.label }}<small>{{ node.english }}</small></span>
        <span class="evidence-node__value">{{ node.value }}</span>
      </button>
      <span v-if="index < nodes.length - 1" class="evidence-connector" aria-hidden="true"><i /></span>
    </template>
  </div>
</template>

<style scoped>
.evidence-chain { display: flex; align-items: stretch; width: 100%; overflow-x: auto; padding: 8px 2px 12px; }
.evidence-node { display: flex; flex: 1; flex-direction: column; min-width: 150px; min-height: 132px; padding: 14px; color: var(--text-secondary); text-align: left; background: linear-gradient(140deg, var(--surface-glass), var(--surface-panel)); border: 1px solid var(--border-subtle); border-radius: 8px; cursor: pointer; transition: all var(--duration-fast); gap: 12px; }
.evidence-node:hover, .evidence-node.is-active { border-color: var(--border-strong); transform: translateY(-2px); box-shadow: 0 8px 24px rgba(var(--accent-primary-rgb), .06); }
.evidence-node.is-empty { opacity: .68; }
.evidence-node__top { display: flex; align-items: center; justify-content: space-between; }
.evidence-node__top b { color: var(--accent-primary); font-family: var(--font-mono); font-size: 9px; font-weight: 400; }
.evidence-node__top i { color: var(--success); font-family: var(--font-mono); font-size: 7px; font-style: normal; letter-spacing: .08em; }
.evidence-node__top i.is-empty { color: var(--warning); }
.evidence-node__label { display: flex; align-items: baseline; color: var(--text-primary); font-size: 15px; gap: 7px; }
.evidence-node__label small { color: var(--text-muted); font-family: var(--font-mono); font-size: 7px; letter-spacing: .08em; }
.evidence-node__value { display: -webkit-box; overflow: hidden; color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; line-height: 1.5; overflow-wrap: anywhere; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
.evidence-connector { display: flex; flex: 0 0 24px; align-items: center; justify-content: center; }
.evidence-connector::before { width: 100%; height: 1px; content: ""; background: var(--border-strong); }
.evidence-connector i { position: absolute; width: 5px; height: 5px; background: var(--accent-primary); border-radius: 50%; box-shadow: 0 0 8px rgba(var(--accent-primary-rgb), .6); }
</style>
