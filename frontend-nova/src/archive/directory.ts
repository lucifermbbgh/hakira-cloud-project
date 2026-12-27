export type ArchiveDomain = 'command' | 'trade' | 'audit' | 'accounting' | 'realtime' | 'quant' | 'system'
export type ArchiveEntryKind = 'workspace' | 'module'

export interface ArchiveDomainDefinition {
  id: ArchiveDomain
  label: string
  english: string
  code: string
}

export interface ArchiveDirectoryEntry {
  id: string
  title: string
  english: string
  domain: ArchiveDomain
  sourcePath: string
  route: string
  kind: ArchiveEntryKind
  description: string
}

export const archiveDomains: ArchiveDomainDefinition[] = [
  { id: 'command', label: '指挥与决策', english: 'COMMAND', code: '00' },
  { id: 'trade', label: '交易与执行', english: 'EXECUTION', code: '01' },
  { id: 'audit', label: '审计与存证', english: 'ASSURANCE', code: '02' },
  { id: 'accounting', label: '会计与账簿', english: 'LEDGER', code: '03' },
  { id: 'realtime', label: '数据与运营', english: 'OPERATIONS', code: '04' },
  { id: 'quant', label: '量化研究', english: 'RESEARCH', code: '05' },
  { id: 'system', label: '系统配置', english: 'SYSTEM', code: '06' },
]

function workspace(id: string, title: string, english: string, sourcePath: string, description: string): ArchiveDirectoryEntry {
  return { id, title, english, domain: 'command', sourcePath, route: sourcePath, kind: 'workspace', description }
}

function moduleEntry(id: string, title: string, english: string, domain: ArchiveDomain, sourcePath: string, description: string): ArchiveDirectoryEntry {
  return { id, title, english, domain, sourcePath, route: `/archive/module/${id}`, kind: 'module', description }
}

export const archiveDirectory: ArchiveDirectoryEntry[] = [
  workspace('archive-home', '今日工作', 'TODAY AT A GLANCE', '/archive', '高优风险、待处理决策、执行异常与数据健康'),
  workspace('archive-decisions', '决策档案', 'DECISION EVIDENCE', '/archive/decisions', '按规则、日期和标的阅读决策证据，并进入 Decision 360'),

  moduleEntry('trade-dashboard', '交易驾驶舱', 'ACCOUNT OVERVIEW', 'trade', '/dashboard', '账户权益、持仓和每日盈亏'),
  moduleEntry('trade-positions', '持仓与估值', 'POSITIONS', 'trade', '/trade/positions', '账户持仓、T+1 可用数量与估值'),
  moduleEntry('trade-reconcile', '每日对账', 'RECONCILIATION', 'trade', '/trade/reconcile', '账户与账簿的现金、成本和盈亏核对'),
  moduleEntry('trade-fills', '成交记录', 'FILLS', 'trade', '/trade/fills', '真实成交流水与凭证标识'),
  moduleEntry('trade-orders', '委托与执行管理', 'ORDERS', 'trade', '/trade/orders', '委托状态、执行口径与成交明细'),
  moduleEntry('trade-market', '行情研究', 'MARKET', 'trade', '/trade/market', '标的、日历、日线、分钟线与指数'),
  moduleEntry('trade-strategies', '策略运行结果', 'STRATEGY RUNS', 'trade', '/trade/strategies', '回测和模拟盘运行档案'),
  moduleEntry('trade-strategy-detail', '策略运行详情', 'STRATEGY DOSSIER', 'trade', '/trade/strategies', '净值、成交和策略决策明细'),
  moduleEntry('trade-portfolios', '组合与风控', 'PORTFOLIO RISK', 'trade', '/trade/portfolios', '组合、再平衡、风险限额与告警'),
  moduleEntry('trade-operations', '交易运营', 'TRADE OPERATIONS', 'trade', '/trade/operations', '交易操作日志和运营概览'),

  moduleEntry('audit-dashboard', '审计看板', 'AUDIT OVERVIEW', 'audit', '/audit/dashboard', '审计统计和运行概况'),
  moduleEntry('audit-findings', '异常命中', 'FINDINGS', 'audit', '/audit/findings', '审计异常与复核状态'),
  moduleEntry('audit-rules', '审计规则目录', 'AUDIT RULES', 'audit', '/audit/rules', '审计规则、严重度和版本'),
  moduleEntry('audit-runs', '审计跑批历史', 'AUDIT RUNS', 'audit', '/audit/runs', '审计运行记录与结果'),
  moduleEntry('audit-logs', '操作审计日志', 'AUDIT LOGS', 'audit', '/audit/logs', '真实操作审计分页记录'),
  moduleEntry('audit-trace', '凭证全链路追溯', 'AUDIT TRACE', 'audit', '/audit/findings', '凭证、事件和业务对象追溯'),
  moduleEntry('audit-chain', '链上存证与校验', 'CHAIN PROOF', 'audit', '/audit/chain', '区块、Merkle 证明和完整性校验'),

  moduleEntry('accounting-vouchers', '凭证工作台', 'VOUCHERS', 'accounting', '/accounting/vouchers', '凭证查询、录入和状态流转'),
  moduleEntry('accounting-voucher-detail', '凭证详情', 'VOUCHER DOSSIER', 'accounting', '/accounting/vouchers', '凭证分录、附件和关联证据'),
  moduleEntry('accounting-ledger', '账簿中心', 'LEDGER', 'accounting', '/accounting/ledger', '科目账簿与期间记录'),
  moduleEntry('accounting-reports', '报表中心', 'REPORTS', 'accounting', '/accounting/reports', '财务报表和期间数据'),
  moduleEntry('accounting-delivery', '模板覆盖与导出记录', 'REPORT DELIVERY', 'accounting', '/accounting/report-delivery', '报表模板与导出审计'),
  moduleEntry('accounting-budget', '预算执行', 'BUDGET', 'accounting', '/accounting/budget', '预算、执行和差异分析'),
  moduleEntry('accounting-reconciliation', '批处理对账', 'BATCH RECONCILIATION', 'accounting', '/accounting/reconciliation-runs', '对账运行和规则结果'),

  moduleEntry('realtime-bigdata', '数据底座运行状态', 'DATA FOUNDATION', 'realtime', '/realtime/bigdata', '流作业、DLQ、快照、质量和血缘'),

  moduleEntry('quant-catalog', '行业与指标目录', 'RESEARCH CATALOG', 'quant', '/quant/research/catalog', '真实行业成员、指标定义和指标值'),
  moduleEntry('quant-rules', '规则编辑器', 'RULE BLUEPRINT', 'quant', '/quant/research/rules', '规则条件、权重和版本'),
  moduleEntry('quant-runs', '运行结果看板', 'RUN MATRIX', 'quant', '/quant/research/runs', '运行历史、排名和逐项指标'),
  moduleEntry('quant-decisions', '决策与复盘', 'DECISION REVIEW', 'quant', '/quant/research/decisions', '决策统计、买前报告和复盘'),

  moduleEntry('system-users', '用户与角色', 'USERS', 'system', '/system/users', '用户和角色分配'),
  moduleEntry('system-roles', '角色与权限', 'ROLES', 'system', '/system/roles', '角色、权限和菜单配置'),
  moduleEntry('system-dictionaries', '基础字典', 'DICTIONARIES', 'system', '/system/dictionaries', '业务基础字典'),
]

export const originalArchiveRouteCount = archiveDirectory.filter((entry) => entry.kind === 'module').length

export function getArchiveDirectoryEntry(id: string): ArchiveDirectoryEntry | undefined {
  return archiveDirectory.find((entry) => entry.id === id)
}

export function filterArchiveDirectory(query: string): ArchiveDirectoryEntry[] {
  const keyword = query.trim().toLocaleLowerCase()
  if (!keyword) return archiveDirectory
  return archiveDirectory.filter((entry) => [entry.title, entry.english, entry.sourcePath, entry.description, entry.id]
    .some((value) => value.toLocaleLowerCase().includes(keyword)))
}
