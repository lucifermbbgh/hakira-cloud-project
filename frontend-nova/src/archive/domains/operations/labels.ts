const jobPurposes: Record<string, { name: string; description: string }> = {
  STREAM_INGEST_NORMALIZE: { name: '交易事件接入与标准化', description: '接收交易事件，完成结构校验、标准化与实时事件入账。' },
  STREAM_RISK_REVIEW: { name: '实时账簿风险复核', description: '基于实时事件复核账簿与交易风险，并记录风险证据。' },
  STREAM_MARKET_REVIEW: { name: '实时行情复核', description: '处理行情事件并复核行情风险，为市场观察提供实时证据。' },
}

const snapshotTypes: Record<string, string> = {
  STREAM_EVENT_DAILY: '标准化事件日快照',
  MARKET_QUOTE_DAILY: '行情日线质量快照',
  RESEARCH_DATASET: '研究数据集快照',
}

const datasets: Record<string, string> = {
  STREAM_EVENT_DAILY: '标准化事件日数据',
  MARKET_QUOTE_DAILY: '行情日线数据',
}

const stages: Record<string, { name: string; description: string }> = {
  STREAM_DAILY_CLOSE: { name: '日终事件封存', description: '汇总标准化事件，执行质量检查并生成日快照。' },
  AUDIT_FULL: { name: '全量审计', description: '按审计规则检查当前账簿与业务记录。' },
  MARKET_QUALITY_SNAPSHOT: { name: '行情质量与快照', description: '检查行情完整性、有效性并封存日线快照。' },
  RECONCILE_STREAM_BATCH: { name: '流批对账', description: '核对实时事件与批处理账簿之间的差异及解释。' },
  DATASET_BUILD: { name: '研究数据集构建', description: '按研究口径构建可追溯的数据集版本。' },
}

const qualityRules: Record<string, string> = {
  NON_NULL: '关键字段非空检查',
  UNIQUENESS: '记录唯一性检查',
  ROW_COUNT: '记录数量检查',
  REFERENTIAL_INTEGRITY: '引用完整性检查',
  FRESHNESS: '数据新鲜度检查',
  VALUE_RANGE: '取值范围检查',
  BUSINESS_BALANCE: '业务平衡检查',
  REQUIRED_COLUMNS: '必需字段检查',
  DUPLICATE_CHECK: '重复记录检查',
  PRICE_POSITIVE: '价格有效性检查',
  OHLC_CONSISTENCY: '开高低收一致性检查',
  PREV_CLOSE_POSITIVE: '前收盘价有效性检查',
  VOLUME_NON_NEGATIVE: '成交量非负检查',
  AMOUNT_NON_NEGATIVE: '成交额非负检查',
  TRADE_DATE_MATCH: '交易日期一致性检查',
  CODE_UNIQUENESS: '标的代码唯一性检查',
}

const dlqReasons: Record<string, string> = {
  SCHEMA_VALIDATION_FAILED: '事件结构校验未通过',
  INVALID_PAYLOAD: '事件内容无法解析',
  MISSING_REQUIRED_FIELD: '事件缺少必需字段',
  DESERIALIZATION_ERROR: '事件反序列化失败',
  NORMALIZE_FAILED: '事件标准化失败',
  DUPLICATE_EVENT: '重复事件未接入',
}

const runModes: Record<string, string> = {
  LIVE: 'LIVE · 实时连续处理',
  REPLAY: 'REPLAY · 有界历史重放',
  NORMAL: 'NORMAL · 正常运行',
  BACKFILL: 'BACKFILL · 历史补跑',
}

const statusLabels: Record<string, string> = {
  RUNNING: '运行中', PENDING: '等待中', SUCCESS: '成功', FAILED: '失败', FAIL: '未通过',
  CANCELLED: '已取消', OPEN: '待处理', RESOLVED: '已解决', PUBLISHED: '已发布',
  PASS: '通过', WARN: '警告', SKIPPED: '已跳过', STALE: '心跳过期', EMPTY: '暂无数据',
  HIGH: '高', MEDIUM: '中', LOW: '低', INFO: '提示', DISABLED: '停用', UNKNOWN: '未知',
}

const subjectCategories: Record<string, string> = {
  ASSET: '资产', LIABILITY: '负债', EQUITY: '所有者权益', COMMON: '共同', COST: '成本',
  PROFIT: '损益', REVENUE: '收入', EXPENSE: '费用', INCOME: '收入',
}

const permissionTypes: Record<string, string> = {
  MENU: '菜单权限', BUTTON: '操作权限', API: '接口权限',
}

export function jobPurpose(jobCode: string): { name: string; description: string } {
  return jobPurposes[jobCode] ?? { name: '流处理作业', description: '该作业的用途说明尚未配置，运行事实仍以接口返回为准。' }
}

export function snapshotTypeLabel(type: string): string {
  return snapshotTypes[type] ?? (type ? '业务数据快照' : '未分类数据快照')
}

export function datasetLabel(dataset: string): string {
  return datasets[dataset] ?? snapshotTypes[dataset] ?? (dataset || '未分类数据集')
}

export function stageLabel(stage: string): { name: string; description: string } {
  return stages[stage] ?? { name: '数据处理阶段', description: '该阶段的用途说明尚未配置。' }
}

export function qualityRuleLabel(ruleCode: string): string {
  return (qualityRules[ruleCode] ?? ruleCode.replaceAll('_', ' ')) || '数据质量检查'
}

export function dlqReasonLabel(reasonCode: string): string {
  return dlqReasons[reasonCode] ?? '事件未通过接入处理'
}

export function runModeLabel(runMode: string): string {
  return (runModes[runMode] ?? runMode) || '运行模式未提供'
}

export function archiveStatusLabel(status: string): string {
  return (statusLabels[status.toUpperCase()] ?? status) || '未知'
}

export function enabledLabel(status: number): string {
  return status === 1 ? '启用' : '停用'
}

export function subjectCategoryLabel(category: string): string {
  return (subjectCategories[category.toUpperCase()] ?? category) || '未分类'
}

export function balanceDirectionLabel(direction: string): string {
  const value = direction.toUpperCase()
  if (value === 'DEBIT' || direction === '借') return '借方'
  if (value === 'CREDIT' || direction === '贷') return '贷方'
  return direction || '未提供'
}

export function permissionTypeLabel(type: string): string {
  return (permissionTypes[type.toUpperCase()] ?? type) || '其他权限'
}

export function lineageRelationLabel(relation: string): string {
  const labels: Record<string, string> = {
    DERIVED_FROM: '派生自', AGGREGATES: '聚合自', CHECKS: '质量检查', CONSUMES: '消费', PRODUCES: '生成',
  }
  return (labels[relation.toUpperCase()] ?? relation) || '关联'
}

export function isTestEvidence(...values: string[]): boolean {
  return /(^|[-_])TEST([-_]|$)/i.test(values.join(' '))
}

export function metricLabel(key: string): string {
  const labels: Record<string, string> = {
    durationMs: '耗时（毫秒）', snapshotReused: '复用已有快照', qualityOverall: '总体质量',
    rowCount: '记录行数', diffCount: '差异数量', explainedCount: '已解释差异',
    unexplainedCount: '未解释差异', totalHits: '异常命中数', dailyAnomalyHits: '日终异常命中数',
    reconcileOnlyHits: '仅对账命中数', ruleCount: '规则数量', checkedCount: '检查数量', failedCount: '失败数量',
  }
  return labels[key] ?? key
}
