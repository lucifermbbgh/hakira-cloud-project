<script setup lang="ts" generic="Row extends object">
import { ref } from 'vue'

import type { ArchiveRecordColumn } from '@/archive/contracts'

const props = withDefaults(defineProps<{
  rows: Row[]
  columns: ArchiveRecordColumn<Row>[]
  rowKey?: string
  expandable?: boolean
  emptyText?: string
}>(), {
  rowKey: 'id',
  expandable: false,
  emptyText: '当前没有记录',
})

const emit = defineEmits<{ rowClick: [row: Row] }>()
const expandedKey = ref('')

function keyFor(row: Row, index: number): string {
  const value = (row as Record<string, unknown>)[props.rowKey]
  return value === null || value === undefined || value === '' ? String(index) : String(value)
}

function cellValue(row: Row, column: ArchiveRecordColumn<Row>): unknown {
  return column.value ? column.value(row) : (row as Record<string, unknown>)[column.key]
}

function displayValue(value: unknown): string {
  if (value === null || value === undefined || value === '') return '--'
  if (Array.isArray(value)) return `${value.length} 项`
  if (typeof value === 'object') return JSON.stringify(value)
  return String(value)
}

function toggle(row: Row, index: number): void {
  const key = keyFor(row, index)
  expandedKey.value = expandedKey.value === key ? '' : key
}
</script>

<template>
  <div class="archive-record-table">
    <table>
      <thead><tr><th v-if="expandable" class="archive-record-table__expander" scope="col"><span class="sr-only">详情</span></th><th v-for="column in columns" :key="column.key" scope="col" :class="`is-${column.align || 'left'}`" :style="column.width ? { width: column.width } : undefined">{{ column.label }}</th></tr></thead>
      <tbody>
        <template v-for="(row, index) in rows" :key="keyFor(row, index)">
          <tr class="archive-record-table__row" tabindex="0" @click="emit('rowClick', row)" @keydown.enter.prevent="emit('rowClick', row)">
            <td v-if="expandable" class="archive-record-table__expander"><button type="button" :aria-expanded="expandedKey === keyFor(row, index)" aria-label="展开或收起记录详情" @click.stop="toggle(row, index)">{{ expandedKey === keyFor(row, index) ? '−' : '+' }}</button></td>
            <td v-for="column in columns" :key="column.key" :class="`is-${column.align || 'left'}`">
              <slot :name="`cell-${column.key}`" :row="row" :value="cellValue(row, column)">{{ displayValue(cellValue(row, column)) }}</slot>
            </td>
          </tr>
          <tr v-if="expandable && expandedKey === keyFor(row, index)" class="archive-record-table__detail"><td :colspan="columns.length + 1"><slot name="detail" :row="row">{{ displayValue(row) }}</slot></td></tr>
        </template>
        <tr v-if="rows.length === 0"><td class="archive-record-table__empty" :colspan="columns.length + (expandable ? 1 : 0)">{{ emptyText }}</td></tr>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.archive-record-table { width: 100%; overflow-x: auto; border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); }
.archive-record-table table { width: 100%; min-width: 620px; border-collapse: collapse; table-layout: auto; }
.archive-record-table th { padding: 10px 13px; color: var(--archive-muted); background: var(--archive-paper-deep); border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); font-family: var(--archive-mono); font-size: 8px; font-weight: 400; letter-spacing: .05em; text-align: left; white-space: nowrap; }
.archive-record-table td { padding: 12px 13px; color: var(--archive-ink); border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); font-size: 11px; line-height: 1.55; vertical-align: middle; overflow-wrap: anywhere; }
.archive-record-table .is-right { text-align: right; }
.archive-record-table .is-center { text-align: center; }
.archive-record-table__row { cursor: pointer; outline: none; transition: background 150ms; }
.archive-record-table__row:hover, .archive-record-table__row:focus-visible { background: rgba(165,111,53,.06); }
.archive-record-table__row:focus-visible { box-shadow: 0 0 0 2px var(--archive-accent) inset; }
.archive-record-table__expander { width: 38px; text-align: center; }
.archive-record-table__expander button { width: 22px; height: 22px; padding: 0; color: var(--archive-muted); background: transparent; border: 1px solid var(--archive-line); cursor: pointer; }
.archive-record-table__detail td { padding: 16px; background: rgba(255,255,255,.23); }
.archive-record-table__empty { height: 100px; color: var(--archive-muted) !important; text-align: center; }
.sr-only { position: absolute; width: 1px; height: 1px; padding: 0; overflow: hidden; clip: rect(0,0,0,0); white-space: nowrap; border: 0; }
</style>
