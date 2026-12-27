import { describe, expect, it } from 'vitest'

import { archiveDirectory, originalArchiveRouteCount } from '@/archive/directory'
import { archiveModuleRegistry } from '@/archive/registry'

describe('full Archive module registry', () => {
  it('registers every original business capability and no unknown modules', () => {
    const originalEntries = archiveDirectory.filter((entry) => entry.kind === 'module')
    expect(originalArchiveRouteCount).toBe(32)
    expect(Object.keys(archiveModuleRegistry).sort()).toEqual(originalEntries.map((entry) => entry.id).sort())
  })

  it('routes every original capability through the Archive module host', () => {
    const originalEntries = archiveDirectory.filter((entry) => entry.kind === 'module')
    for (const entry of originalEntries) {
      expect(entry.route).toBe(`/archive/module/${entry.id}`)
      expect(archiveModuleRegistry[entry.id]).toBeTruthy()
    }
  })
})
