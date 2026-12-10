import dayjs from 'dayjs'

export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '--'
  const matched = /^(\d{4}-\d{2}-\d{2})[T\s](\d{2}:\d{2}:\d{2})/.exec(value)
  if (matched) return `${matched[1]} ${matched[2]}`
  const parsed = dayjs(value)
  return parsed.isValid() ? parsed.format('YYYY-MM-DD HH:mm:ss') : value
}
