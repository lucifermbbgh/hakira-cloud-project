<script setup lang="ts">
import { ref, watch } from 'vue'

import type { HumanPostSummaryNarrative } from '@/api/human'

const props = defineProps<{ narrative?: HumanPostSummaryNarrative }>()
const collapsed = ref(false)
watch(() => props.narrative, () => { collapsed.value = false })

function sectionTestId(key: string | undefined, index: number): string {
  return `posttrade-narrative-${key || index + 1}`
}
</script>

<template>
  <section v-if="narrative && narrative.sections?.length" class="posttrade-narrative" data-testid="posttrade-summary-narrative">
    <header class="posttrade-narrative__header">
      <div>
        <span class="posttrade-narrative__eyebrow">结构化评价总结 · {{ narrative.sectionCount ?? narrative.sections.length }} 节</span>
        <h3>{{ narrative.title || '阶段交易评价·完整总结' }}</h3>
        <p v-if="narrative.coverage" class="posttrade-narrative__coverage">{{ narrative.coverage }}</p>
      </div>
      <button type="button" class="posttrade-narrative__toggle" :aria-expanded="!collapsed" aria-controls="posttrade-narrative-body" @click="collapsed = !collapsed">
        {{ collapsed ? '展开全文' : '收起全文' }}
      </button>
    </header>
    <div v-show="!collapsed" id="posttrade-narrative-body" class="posttrade-narrative__body" data-testid="posttrade-narrative-body">
      <article v-for="(section, index) in narrative.sections" :key="section.key || index" class="posttrade-narrative__section" :data-testid="sectionTestId(section.key, index)">
        <h4>{{ section.title || `第 ${index + 1} 节` }}</h4>
        <p v-if="section.text" class="posttrade-narrative__text">{{ section.text }}</p>
        <ul v-if="section.bullets?.length" class="posttrade-narrative__bullets">
          <li v-for="(bullet, bulletIndex) in section.bullets" :key="bulletIndex">{{ bullet }}</li>
        </ul>
      </article>
    </div>
  </section>
</template>

<style scoped>
.posttrade-narrative { margin: 0 0 18px; padding: 22px 26px 6px; border: 1px solid #cdd9ec; border-radius: 12px; background: #fff; box-shadow: 0 5px 18px rgba(25,43,76,.035); }
.posttrade-narrative__header { display: flex; align-items: flex-start; justify-content: space-between; gap: 24px; padding-bottom: 16px; border-bottom: 1px solid #e5ebf4; }
.posttrade-narrative__eyebrow { display: block; margin-bottom: 6px; color: #7183a4; font-size: 11px; font-weight: 650; letter-spacing: .04em; }
.posttrade-narrative h3 { margin: 0 0 7px; color: #1d3153; font-size: 20px; }
.posttrade-narrative__coverage { max-width: 1020px; margin: 0; color: #52627a; font-size: 12px; line-height: 1.75; }
.posttrade-narrative__toggle { flex-shrink: 0; padding: 7px 14px; border: 1px solid #b9cdea; border-radius: 6px; background: #f3f7ff; color: #305e9f; font-size: 12px; cursor: pointer; }
.posttrade-narrative__section { padding: 18px 0; border-bottom: 1px solid #edf1f7; }
.posttrade-narrative__section:last-child { border-bottom: none; }
.posttrade-narrative__section h4 { margin: 0 0 8px; color: #1d3153; font-size: 16px; }
.posttrade-narrative__text { margin: 0 0 10px; color: #33445d; font-size: 14px; line-height: 1.85; }
.posttrade-narrative__bullets { margin: 0; padding-left: 20px; color: #52627a; font-size: 12px; line-height: 1.75; }
.posttrade-narrative__bullets li { margin: 4px 0; overflow-wrap: anywhere; }
.posttrade-narrative__bullets li::marker { color: #8da4c7; }
@media (max-width: 600px) { .posttrade-narrative__header { flex-direction: column; } }
</style>
