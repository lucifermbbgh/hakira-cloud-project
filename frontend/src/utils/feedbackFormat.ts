export function formatMetricNumber(value: number | null | undefined, digits = 2): string {
  return value === null || value === undefined || !Number.isFinite(value) ? '--' : value.toFixed(digits)
}

export function formatBps(value: number | null | undefined): string {
  return value === null || value === undefined || !Number.isFinite(value) ? '--' : `${value.toFixed(2)} bps`
}

export function warningText(value: unknown): string {
  if (typeof value === 'string') return value
  if (typeof value === 'object' && value !== null) {
    const record = value as Record<string, unknown>
    const code = typeof record.code === 'string' ? record.code : ''
    const message = typeof record.message === 'string' ? record.message : ''
    if (code && message) return `${code}: ${message}`
    if (message) return message
    if (code) return code
  }
  return JSON.stringify(value)
}
