# PHASE2-20 二期验收与收口 — 设计文档

> **版本：** v1.0 · 2026-12-24
> **阶段：** PHASE2-20（二期验收与收口，验收性阶段，不新增业务功能）
> **状态：** ✅ 已完成（验收通过，2026-12-24）

---

## 一、目标与边界

二期从 PHASE2-01 到 PHASE2-19 的开发/测试已经完成；在宣布“二期完成”前，需要一个可核对、有证据的验收口。PHASE2-20 的职责只有三件：

1. 把二期范围、依赖与完成定义(DoD)固定下来；
2. 用当前可复跑的回归 + 各阶段测试报告，对 PHASE2-01–19 逐项验收；
3. 记录验收发现、已知限制和三期候选，不把新功能塞进二期。

## 二、验收范围

| 组 | 阶段 | 主题 |
|----|------|------|
| 二期基础 | PHASE2-01–07 | 行情模拟器/交易记账/审计规则/事件化/真实行情/组合风控/区块链存证 |
| 二期深化 | PHASE2-08–14 | 信号与策略回测/模拟盘执行/委托管理/每日采集 Docker/RB/T+1/策略结果 API/RBAC与可观测性 |
| 二期修补 | PHASE2-15–17 | task JDBC SSL 修复/SIM-001 多品类样例/Compose 单项目统一 |
| 量化研究 | PHASE2-18–19 | 量化研究域（行业/指标/规则/结果）、决策卡/T+1 preview/review/stats + 前端页面 |

PHASE2-20 只签收上述范围。**明确不纳入二期验收**（不视为失败，列三期候选）：官方全行业/全市场行业成分、实时/分钟级交易、Flink/Spark 实际作业、FISCO BCOS 真链接入、多租户/生产硬化、通用参数中心。

## 三、二期完成定义（DoD，必须全部满足）

1. PHASE2-01–19 均有设计/详细设计/测试报告，并已在 docs/INDEX.md 登记；`bash scripts/doc-lint.sh` → 0 error/0 warning；
2. `bash scripts/ci-local.sh` 退出码 0（后端编译、common 单测、只读会计冒烟、doc-lint）；
3. 前端 `npm run typecheck` → `npm run test:unit` → `npm run build` → `npm run test:e2e` 全部通过；
4. `docker compose ls` 只有 `hakira-cloud-project running(15)`，`python3 scripts/docker-healthcheck.py` 全部通过，行情最新交易日与当日/上一已结算日一致，近 10 分钟 ERROR/Exception=0；
5. `GET /chain/verify` valid=true，blocks/records/matchedVouchers 与当前账实一致，无 unanchored/mismatch；reconcile 关键账户差异 0；
6. 量化研究验收基线：行业节点7、成员79、指标9、规则3、指标值1422；决策2 条/items20/review1；tradable instrument 87（我们探索性银行实验已回滚）；
7. 没有阻断缺陷；剩余事项均有归属（三期候选/明确不做），不为“验收”临时加功能。

## 四、验收方式

- **文档审视**：PHASE2-01–19 三件套 + INDEX/ARCHITECTURE 对照；
- **可复跑回归**：本阶段实际执行 ci-local、前端四步、healthcheck、chain verify；
- **当前状态快照**：compose、DB 计数、量化接口、链状态；
- **探索性实验只作参考，不作验收依据**：12-23/24 人工 vs AI 的 1 天对照仍有单独留档（无 quant_decision 记录、使用成交事件记账），不签入二期交付。

## 五、验收结论

**PHASE2-20 验收通过。** PHASE2-01–19 完成后，二期 v1.0 于 **2026-12-24** 收口：0 阻断项，主链路（行情→策略/指标→决策→成交→凭证→审计→链→复盘）全链路可演示。

详见 [PHASE2-20 测试报告](../../test/phase2/PHASE2-20-PHASE2-ACCEPTANCE-TEST-REPORT.md)。

## 六、三期候选（未立项，待评估；不叫 PHASE3 编号）

1. **模拟执行口径统一**：现行 `execute` 仅按开盘价，收盘决策只能以 `POST /trade/fills` 直接记账（绕开 TRADE_ORDER + portfolio 试算，且不会回填 filled_amount/avg_fill_price）。三期的首要项是设计正式的 close/auction 口径（或固定次日开盘口径），并清理手工回填。
2. **决策/复盘闭环 2.0**：手工决策（600036 这类不是 rule run 的非规则单）无 `quant_decision` 记录；需要 source=MANUAL 的决策入口、decision→trade→review 强绑定、真实复盘统计；把 12-23/24 演练变成可重复的受控对照。
3. **自动化日跑与评估标准**：collector→指标→规则→决策→次日执行→review→锚定目前靠人工；需幂等调度、验收口径、固定样本（20–30 次）、等额/同行业/同时间比较、基准/超额/回撤/费用后收益。
4. **行业/数据扩容**：官方申万 2021 全行业/全市场（当前只有 79 医药人工种子、38 银行临时名池已回滚）；需要官方成分、时点快照、更多因子/基准。一个已暴露的 UI 限制：QuantCatalog 的树只取第一个无父级行业，多行业要修成多根。
5. **风控告警处置语义**：ACK 只改 status/acked_by；总仓位仍超限时再 scan 仍会新建 OPEN 告警；需要处置动作/结果/备注/去重周期。
6. **暂缓**：Flink/Spark 实际作业（先等全市场日频/实时需求触发）、多租户/生产硬化、FISCO BCOS。

三期建议先做 1+2（执行与决策闭环的工艺标准），并行做 3 的评估方法和 4 的数据底座；满足触发条件后再起 Spark/Flink 专项。

三期启动交接（新对话先读）：[THIRD-PHASE-HANDOFF-2026-12-25.md](../../requirements/THIRD-PHASE-HANDOFF-2026-12-25.md)。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-24 | 首版：二期验收 DoD、范围、PHASE2-20 验收通过、三期候选评估 |
