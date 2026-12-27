import type { ArchiveModuleRegistry } from '@/archive/contracts'

const domainRegistries = import.meta.glob<ArchiveModuleRegistry>('./domains/*/index.ts', {
  eager: true,
  import: 'default',
})

export const archiveModuleRegistry: ArchiveModuleRegistry = Object.assign(
  {},
  ...Object.values(domainRegistries),
)
