<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import ExitDecisionReview from '@/components/quant/ExitDecisionReview.vue'
import QuantDecisionReview from '@/components/quant/QuantDecisionReview.vue'

const props = defineProps<{ canManage: boolean }>()
const route = useRoute()
const router = useRouter()
const activeType = ref(route.query.type === 'SELL' ? 'SELL' : 'BUY')
const buyDecisionId = computed(() => typeof route.query.decisionId === 'string' ? route.query.decisionId : undefined)
const exitDecisionId = computed(() => typeof route.query.exitDecisionId === 'string' ? route.query.exitDecisionId : undefined)
watch(activeType, (type) => {
  const query: Record<string, string> = { type }
  if (type === 'BUY' && buyDecisionId.value) query.decisionId = buyDecisionId.value
  if (type === 'SELL' && exitDecisionId.value) query.exitDecisionId = exitDecisionId.value
  void router.replace({ query })
})
watch(() => route.query.type, (type) => { activeType.value = type === 'SELL' ? 'SELL' : 'BUY' })
</script>

<template>
  <section data-testid="decision-archive">
    <el-tabs v-model="activeType" data-testid="decision-archive-tabs" class="decision-archive-tabs">
      <el-tab-pane label="买入决策档案" name="BUY"><QuantDecisionReview v-if="activeType === 'BUY'" :can-manage="props.canManage" :initial-decision-id="buyDecisionId" /></el-tab-pane>
      <el-tab-pane label="卖出决策档案" name="SELL"><ExitDecisionReview v-if="activeType === 'SELL'" :can-manage="props.canManage" :initial-exit-decision-id="exitDecisionId" /></el-tab-pane>
    </el-tabs>
  </section>
</template>

<style scoped>
.decision-archive-tabs { margin-bottom: 18px; }
</style>
