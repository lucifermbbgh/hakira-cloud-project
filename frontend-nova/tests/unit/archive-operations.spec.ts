import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { getArchiveDirectoryEntry } from '@/archive/directory'
import operationsModules from '@/archive/domains/operations'

const { requestMock } = vi.hoisted(() => ({ requestMock: vi.fn() }))
vi.mock('@/api/http', () => ({ request: requestMock }))

interface RequestConfig {
  url?: string
  method?: string
  params?: Record<string, unknown>
}

const liveRun = {
  runId: 'RUN-LIVE', jobCode: 'STREAM_INGEST_NORMALIZE', jobVersion: 'phase3-02-v1.0.0',
  runMode: 'LIVE', logicalRunKey: 'STREAM_INGEST_NORMALIZE:LIVE', attempt: 3, status: 'RUNNING', stale: false,
  flinkJobId: 'FLINK-LIVE', checkpointNo: 128, checkpointAt: '2026-12-27 10:00:00',
  watermarkAt: '2026-12-27 09:59:59', heartbeatAt: '2026-12-27 10:00:10', startedAt: '2026-12-27 08:00:00',
  finishedAt: '', inputCount: 5201, outputCount: 5188, duplicateCount: 11, lateCount: 2, dlqCount: 1,
  errorCode: '', errorMsg: '', triggeredBy: 'operator', replayOfRunId: '',
}

const replayRun = {
  ...liveRun, runId: 'RUN-REPLAY', jobCode: 'STREAM_RISK_REVIEW', runMode: 'REPLAY', attempt: 1,
  status: 'SUCCESS', flinkJobId: 'FLINK-REPLAY', heartbeatAt: '2026-12-26 12:00:00',
  replayOfRunId: 'RUN-LIVE', finishedAt: '2026-12-26 12:10:00',
}

const snapshot = {
  snapshotId: 'SNP/1', snapshotType: 'MARKET_QUOTE_DAILY', targetDate: '2026-12-26',
  asOf: '2026-12-26 18:00:00', rowCount: 128, checksum: 'abc123', qualityStatus: 'PASS',
  status: 'PUBLISHED', runId: 'QPR/1', createdBy: 'scheduler', createdAt: '2026-12-26 18:01:00',
}

const pipeline = {
  runId: 'QPR/1', pipelineDefinitionId: 'P3_B3_DAILY_LITE', runKey: 'P3_B3_DAILY_LITE|2026-12-26|MARKET_QUALITY_SNAPSHOT',
  runMode: 'NORMAL', stage: 'MARKET_QUALITY_SNAPSHOT', status: 'SUCCESS', tradeDate: '2026-12-26',
  dataCutoff: '2026-12-26 18:00:00', attempt: 2, currentAttemptId: 'QPA/2', triggeredBy: 'scheduler',
  createdAt: '2026-12-26 17:59:00', updatedAt: '2026-12-26 18:01:00',
}

const roles = [
  { id: 1, roleCode: 'ADMIN', roleName: '管理员', remark: '全部权限', status: 1, userCount: 1, permissionIds: '1,2,3', createTime: '2026-12-01 09:00:00' },
  { id: 2, roleCode: 'AUDITOR', roleName: '审计员', remark: '审计与凭证查询', status: 1, userCount: 1, permissionIds: [3], createTime: '2026-12-01 09:01:00' },
]

const permissions = [
  { id: 1, permCode: 'MENU_SYSTEM', permName: '系统', permType: 'MENU', parentCode: '', path: '/system', sort: 1, status: 1 },
  { id: 2, permCode: 'USER_VIEW', permName: '用户查看', permType: 'BUTTON', parentCode: 'MENU_SYSTEM', path: '', sort: 2, status: 1 },
  { id: 3, permCode: 'AUDIT_VIEW', permName: '审计查询', permType: 'BUTTON', parentCode: 'MENU_SYSTEM', path: '', sort: 3, status: 1 },
]

function responseFor(config: RequestConfig): unknown {
  switch (config.url) {
    case '/quant/bigdata/stream/jobs': return [liveRun, replayRun]
    case '/quant/bigdata/stream/runs': return { items: [liveRun, replayRun], limit: 100, total: 2 }
    case '/quant/bigdata/stream/runs/RUN-LIVE': return {
      ...liveRun, inputFromOffsets: 'trade-events-0:100', inputToOffsets: '', committedOffsets: 'trade-events-0:120',
    }
    case '/quant/bigdata/stream/dlq': return {
      items: [
        { dlqId: 1, eventId: 'EVENT-BUSINESS', ingestRunId: 'RUN-LIVE', topic: 'trade-events', partitionNo: 0, kafkaOffset: 120, reasonCode: 'SCHEMA_VALIDATION_FAILED', reasonDetail: '成交数量字段缺失', status: 'OPEN', firstSeenAt: '2026-12-27 09:00:00', lastSeenAt: '2026-12-27 09:01:00', resolvedAt: '', resolvedBy: '', resolveReason: '' },
        { dlqId: 2, eventId: 'TEST-20261227-0001', ingestRunId: 'RUN-LIVE', topic: 'trade-events', partitionNo: 0, kafkaOffset: 121, reasonCode: 'INVALID_PAYLOAD', reasonDetail: '验收脚本注入的无效载荷', status: 'OPEN', firstSeenAt: '2026-12-27 09:02:00', lastSeenAt: '2026-12-27 09:02:00', resolvedAt: '', resolvedBy: '', resolveReason: '' },
      ], limit: 100, total: 2,
    }
    case '/quant/bigdata/snapshots': return { items: [snapshot], limit: 100, total: 1 }
    case '/quant/bigdata/snapshots/SNP%2F1': return {
      ...snapshot, sourceRefsJson: { dataset: 'trade-events', targetDate: '2026-12-26' },
      lineage: [{ lineageId: 1, sourceType: '行情日线记录', sourceId: '600000 / 2026-12-26', targetType: 'SNAPSHOT', targetId: 'SNP/1', relation: 'AGGREGATES', jobCode: 'STREAM_MARKET_REVIEW', runId: 'QPR/1', createdAt: '2026-12-26 18:01:00' }],
    }
    case '/quant/bigdata/quality': return {
      items: [{ resultId: 1, runId: 'QPR/1', dataset: 'MARKET_QUOTE_DAILY', targetDate: '2026-12-26', asOf: '2026-12-26 18:00:00', ruleCode: 'PRICE_POSITIVE', scope: '行情价格', severity: 'HIGH', status: 'PASS', checkedCount: 128, failedCount: 0, detail: '全部成交价格大于零' }], limit: 100, total: 1,
    }
    case '/quant/bigdata/pipeline-runs': return { items: [pipeline], limit: 100, total: 1 }
    case '/quant/bigdata/pipeline-runs/QPR%2F1': return {
      ...pipeline,
      attempts: [{ attemptId: 'QPA/2', runId: 'QPR/1', attempt: 2, status: 'SUCCESS', startedAt: '2026-12-26 18:00:00', finishedAt: '2026-12-26 18:01:00', dataCutoff: '2026-12-26 18:00:00', outputSnapshotId: 'SNP/1', errorCode: '', errorMsg: '', triggeredBy: 'scheduler', metrics: { qualityOverall: 'PASS', rowCount: 128, durationMs: 42, snapshotReused: false } }],
    }
    case '/user/getList': return [
      { id: null, username: 'admin', status: 1, registrationDate: '2026-12-01 08:00:00', lastLoginDate: '2026-12-27 09:00:00' },
      { id: 2, username: 'auditor', status: 1, registrationDate: '2026-12-02 08:00:00', lastLoginDate: '2026-12-26 09:00:00' },
    ]
    case '/rbac/me': return { userId: 1, username: 'admin', roles: ['ADMIN'], permissions: ['USER_VIEW'] }
    case '/rbac/roles': return roles
    case '/rbac/permissions': return permissions
    case '/rbac/users/1/roles': return [1]
    case '/rbac/users/2/roles': return [2]
    case '/subject/list': return [{ subject_code: '1001', subject_name: '库存现金', category: 'ASSET', balance_direction: 'DEBIT' }]
    case '/aux/dimensions': return [{ dimension_code: 'DEPARTMENT', dimension_name: '部门', values: [{ value_code: 'FIN', value_name: '财务部' }] }]
    case '/trade/instruments': return [{ instrument_code: '600000', instrument_name: '浦发银行' }]
    case '/trade/accounts': return [{ account_id: 'SIM-001', account_name: '模拟一号', cash_total: '100000.00', cash_available: '80000.00' }]
    default: throw new Error(`Unexpected request: ${config.method} ${config.url}`)
  }
}

function mountModule(id: string) {
  const component = operationsModules[id]
  const entry = getArchiveDirectoryEntry(id)
  if (!component || !entry) throw new Error(`Missing operations module fixture: ${id}`)
  return mount(component, { props: { entry } })
}

function callsFor(url: string): RequestConfig[] {
  return requestMock.mock.calls.map(([config]) => config as RequestConfig).filter((config) => config.url === url)
}

async function settle(): Promise<void> {
  await flushPromises()
  await flushPromises()
}

beforeEach(() => {
  requestMock.mockReset()
  requestMock.mockImplementation(async (config: RequestConfig) => responseFor(config))
})

afterEach(() => {
  for (const [config] of requestMock.mock.calls) expect((config as RequestConfig).method).toBe('GET')
})

describe('Archive OS operations and system configuration domain', () => {
  it('registers exactly the four required module ids', () => {
    expect(Object.keys(operationsModules).sort()).toEqual([
      'realtime-bigdata', 'system-dictionaries', 'system-roles', 'system-users',
    ])
  })

  it('reads all six big-data collections with human-first LIVE and REPLAY records', async () => {
    const wrapper = mountModule('realtime-bigdata')
    await settle()
    expect(wrapper.attributes('data-testid')).toBe('archive-domain-module')
    expect(wrapper.attributes('data-module-id')).toBe('realtime-bigdata')
    expect(wrapper.text()).toContain('交易事件接入与标准化')
    expect(wrapper.text()).toContain('实时账簿风险复核')
    expect(wrapper.text()).toContain('LIVE · 实时连续处理')
    expect(wrapper.text()).toContain('REPLAY · 有界历史重放')
    expect(wrapper.text()).toContain('当前返回业务 DLQ')
    expect(wrapper.text()).toContain('另有 1 条测试记录')
    for (const url of [
      '/quant/bigdata/stream/jobs', '/quant/bigdata/stream/runs', '/quant/bigdata/stream/dlq',
      '/quant/bigdata/snapshots', '/quant/bigdata/quality', '/quant/bigdata/pipeline-runs',
    ]) expect(callsFor(url)).toHaveLength(1)
    expect(wrapper.text()).not.toContain('{"')

    await wrapper.findAll('.operations-primary-link')[0]!.trigger('click')
    await settle()
    expect(callsFor('/quant/bigdata/stream/runs/RUN-LIVE')).toHaveLength(1)
    expect(wrapper.get('[data-testid="stream-run-detail"]').text()).toContain('第 128 次')
    expect(wrapper.get('[data-testid="stream-run-detail"]').text()).toContain('trade-events-0:120')
    wrapper.unmount()
  })

  it('labels test DLQ separately and expands business reason evidence', async () => {
    const wrapper = mountModule('realtime-bigdata')
    await settle()
    const tab = wrapper.findAll('.operations-tabs button').find((button) => button.text().startsWith('异常事件 / DLQ'))
    await tab!.trigger('click')
    expect(wrapper.text()).toContain('事件结构校验未通过')
    expect(wrapper.text()).toContain('成交数量字段缺失')
    expect(wrapper.text()).toContain('测试数据')
    expect(wrapper.text()).toContain('仅作验收测试证据，不代表业务异常')
    await wrapper.findAll('button[aria-label="展开或收起记录详情"]')[0]!.trigger('click')
    expect(wrapper.text()).toContain('事件 ID')
    expect(wrapper.text()).toContain('EVENT-BUSINESS')
    expect(wrapper.text()).toContain('trade-events')
    expect(wrapper.text()).not.toContain('解决 DLQ')
    wrapper.unmount()
  })

  it('loads encoded snapshot lineage and pipeline attempt details without raw JSON panels', async () => {
    const wrapper = mountModule('realtime-bigdata')
    await settle()
    const snapshotTab = wrapper.findAll('.operations-tabs button').find((button) => button.text().startsWith('数据快照'))
    await snapshotTab!.trigger('click')
    expect(wrapper.text()).toContain('行情日线质量快照')
    expect(wrapper.text()).toContain('2026-12-26')
    await wrapper.get('.operations-primary-link').trigger('click')
    await settle()
    expect(callsFor('/quant/bigdata/snapshots/SNP%2F1')).toHaveLength(1)
    expect(wrapper.get('[data-testid="snapshot-detail"]').text()).toContain('行情日线记录')
    expect(wrapper.get('[data-testid="snapshot-detail"]').text()).toContain('聚合自')
    expect(wrapper.get('[data-testid="snapshot-detail"]').text()).toContain('来源引用')
    expect(wrapper.text()).not.toContain('{"')

    const pipelineTab = wrapper.findAll('.operations-tabs button').find((button) => button.text().startsWith('Pipeline 账本'))
    await pipelineTab!.trigger('click')
    expect(wrapper.text()).toContain('行情质量与快照')
    await wrapper.get('.operations-primary-link').trigger('click')
    await settle()
    expect(callsFor('/quant/bigdata/pipeline-runs/QPR%2F1')).toHaveLength(1)
    expect(wrapper.get('[data-testid="pipeline-detail"]').text()).toContain('第 2 次')
    expect(wrapper.get('[data-testid="pipeline-detail"]').text()).toContain('总体质量')
    expect(wrapper.get('[data-testid="pipeline-detail"]').text()).toContain('耗时（毫秒）')
    expect(wrapper.get('[data-testid="pipeline-detail"]').text()).toContain('复用已有快照')

    const qualityTab = wrapper.findAll('.operations-tabs button').find((button) => button.text().startsWith('质量结果'))
    await qualityTab!.trigger('click')
    expect(wrapper.text()).toContain('行情日线数据')
    expect(wrapper.text()).toContain('价格有效性检查')
    await wrapper.get('button[aria-label="展开或收起记录详情"]').trigger('click')
    expect(wrapper.text()).toContain('全部成交价格大于零')
    wrapper.unmount()
  })

  it('resolves the current user id and renders usernames with Chinese role names', async () => {
    const wrapper = mountModule('system-users')
    await settle()
    expect(wrapper.attributes('data-module-id')).toBe('system-users')
    expect(callsFor('/rbac/users/1/roles')).toHaveLength(1)
    expect(callsFor('/rbac/users/2/roles')).toHaveLength(1)
    expect(wrapper.text()).toContain('admin')
    expect(wrapper.text()).toContain('auditor')
    expect(wrapper.text()).toContain('管理员')
    expect(wrapper.text()).toContain('审计员')
    expect(wrapper.text()).toContain('2026-12-27 09:00:00')
    expect(wrapper.findAll('button').some((button) => button.text() === '分配角色')).toBe(false)
    wrapper.unmount()
  })

  it('shows Chinese role grants and the complete permission directory', async () => {
    const wrapper = mountModule('system-roles')
    await settle()
    expect(wrapper.attributes('data-module-id')).toBe('system-roles')
    expect(wrapper.text()).toContain('管理员')
    expect(wrapper.text()).toContain('用户查看')
    await wrapper.findAll('.operations-primary-link')[0]!.trigger('click')
    expect(wrapper.get('[data-testid="role-permission-detail"]').text()).toContain('审计查询')
    expect(wrapper.get('[data-testid="role-permission-detail"]').text()).toContain('操作权限')
    const tab = wrapper.findAll('.operations-tabs button').find((button) => button.text().startsWith('权限目录'))
    await tab!.trigger('click')
    expect(wrapper.text()).toContain('权限中文目录')
    expect(wrapper.text()).toContain('系统')
    expect(wrapper.text()).toContain('/system')
    expect(wrapper.text()).not.toContain('新建角色')
    wrapper.unmount()
  })

  it('adapts snake_case dictionaries and switches across all four real collections', async () => {
    const wrapper = mountModule('system-dictionaries')
    await settle()
    expect(wrapper.attributes('data-module-id')).toBe('system-dictionaries')
    expect(wrapper.text()).toContain('库存现金')
    expect(wrapper.text()).toContain('资产')
    expect(wrapper.text()).toContain('借方')

    const tabs = wrapper.findAll('.operations-tabs button')
    await tabs[1]!.trigger('click')
    expect(wrapper.text()).toContain('部门')
    expect(wrapper.text()).toContain('财务部')
    await tabs[2]!.trigger('click')
    expect(wrapper.text()).toContain('浦发银行')
    expect(wrapper.text()).toContain('600000')
    await tabs[3]!.trigger('click')
    expect(wrapper.text()).toContain('模拟一号')
    expect(wrapper.text()).toContain('100,000.00')
    expect(wrapper.text()).toContain('80,000.00')
    await wrapper.get('input[aria-label="搜索当前字典分类"]').setValue('不存在')
    expect(wrapper.get('[data-testid="archive-empty-state"]').text()).toContain('没有匹配')
    expect(wrapper.text()).not.toContain('{"')
    wrapper.unmount()
  })

  it('exposes initial loading, request failure and a working GET retry', async () => {
    let releaseJobs!: () => void
    const pendingJobs = new Promise<void>((resolve) => { releaseJobs = resolve })
    requestMock.mockImplementation((config: RequestConfig) => config.url === '/quant/bigdata/stream/jobs'
      ? pendingJobs.then(() => responseFor(config))
      : Promise.resolve(responseFor(config)))
    const loadingWrapper = mountModule('realtime-bigdata')
    await nextTick()
    expect(loadingWrapper.get('[role="status"]').text()).toContain('正在读取真实数据')
    releaseJobs()
    await settle()
    expect(loadingWrapper.text()).toContain('交易事件接入与标准化')
    loadingWrapper.unmount()

    requestMock.mockReset()
    requestMock.mockImplementation(async (config: RequestConfig) => responseFor(config))
    requestMock.mockRejectedValueOnce(new Error('运营网关不可用'))
    const errorWrapper = mountModule('realtime-bigdata')
    await settle()
    expect(errorWrapper.get('[role="alert"]').text()).toContain('运营网关不可用')
    await errorWrapper.get('[role="alert"] button').trigger('click')
    await settle()
    expect(errorWrapper.text()).toContain('交易事件接入与标准化')
    expect(callsFor('/quant/bigdata/stream/jobs')).toHaveLength(2)
    errorWrapper.unmount()
  })

  it('keeps a real empty user result empty', async () => {
    requestMock.mockImplementation(async (config: RequestConfig) => {
      if (config.url === '/user/getList' || config.url === '/rbac/roles') return []
      return responseFor(config)
    })
    const wrapper = mountModule('system-users')
    await settle()
    expect(wrapper.get('[data-testid="archive-empty-state"]').text()).toContain('当前没有系统用户')
    expect(wrapper.text()).not.toContain('admin ·')
    wrapper.unmount()
  })
})
