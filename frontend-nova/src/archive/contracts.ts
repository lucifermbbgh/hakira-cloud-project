import type { Component } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'

export type ArchiveModuleRegistry = Record<string, Component>

export interface ArchiveModuleProps {
  entry: ArchiveDirectoryEntry
}

export type ArchiveTone = 'neutral' | 'info' | 'success' | 'warning' | 'danger'

export interface ArchiveRecordColumn<Row = Record<string, unknown>> {
  key: string
  label: string
  value?: (row: Row) => unknown
  align?: 'left' | 'center' | 'right'
  width?: string
}

export interface ArchiveDetailItem {
  label: string
  value: string | number | null | undefined
  copy?: boolean
  mono?: boolean
}

export interface ArchiveWorkFact {
  label: string
  value: string | number | null | undefined
}
