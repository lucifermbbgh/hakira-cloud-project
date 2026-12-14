import dayjs from 'dayjs'

export function formatDate(value: string | null | undefined): string {
  if (!value) return '--'
  const matched = /^\d{4}-\d{2}-\d{2}/.exec(value)
  if (matched) return matched[0]
  const parsed = dayjs(value)
  return parsed.isValid() ? parsed.format('YYYY-MM-DD') : value
}
