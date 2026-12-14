import type { EntryAction } from '@/api/entry'

export const entryActionMeta: Record<EntryAction, { label: string; confirm: string; danger: boolean }> = {
  submit: { label: '提交审核', confirm: '确定提交这张凭证进行审核吗？', danger: false },
  approve: { label: '审核通过', confirm: '确定审核通过并入账吗？', danger: false },
  reject: { label: '驳回', confirm: '确定驳回这张凭证为草稿吗？', danger: true },
  reverse: { label: '冲销', confirm: '冲销将生成反向凭证，原凭证不可恢复。确定继续吗？', danger: true },
  void: { label: '作废', confirm: '确定作废这张凭证吗？', danger: true },
}

export function availableEntryActions(status: string | undefined): EntryAction[] {
  switch (status) {
    case 'DRAFT': return ['submit', 'void']
    case 'PENDING': return ['approve', 'reject']
    case 'POSTED': return ['reverse', 'void']
    default: return []
  }
}
