import csv
from decimal import Decimal
from collections import defaultdict
ROOT='.runtime/ai-backfill-20261201-20261228'
R=list(csv.DictReader(open(ROOT+'/roundtrips.csv')))
C=list(csv.DictReader(open(ROOT+'/quant-candidates-top10.csv')))  # note: source is analysis dir for dev; script copied after
rmap={(c['signalDate'],c['code']):int(c['rank']) for c in C}
for r in R: r['rank']=rmap[(r['entrySignal'],r['code'])]
L=[]; A=L.append
A('# AI 交易决策回补 — 交易决策复盘汇总（已卖出 358 笔）')
A('')
A('> 基于 `roundtrips.csv`（12-02–12-25 已实现的 358 笔；12-25 收盘仍持仓 20 笔与 12-28 补记不在内）；仅事后描述，不事后调参、不当作有效性证明。')
A('')
A('## 按行业')
A('')
A('| 行业 | 已卖出笔数 | 盈利 | 胜率 | 已实现净盈亏(元) | 每笔简单平均净收益率 | 平均净盈亏(元/笔) |')
A('|---|---:|---:|---:|---:|---:|---:|')
for ind,label in [('MED','医药生物'),('BANK','银行')]:
 a=[x for x in R if x['industry']==ind]; n=len(a); w=sum(1 for x in a if Decimal(x['netPnl'])>0); sp=sum(Decimal(x['netPnl']) for x in a); ar=sum(Decimal(x['netReturnPct']) for x in a)/n
 A(f'| {label} | {n} | {w} | {w/n*100:.2f}% | {sp:+.2f} | {ar:+.3f}% | {sp/n:+.2f} |')
A(f'| 合计 | {len(R)} | {sum(1 for x in R if Decimal(x["netPnl"])>0)} | {sum(1 for x in R if Decimal(x["netPnl"])>0)/len(R)*100:.2f}% | {sum(Decimal(x["netPnl"]) for x in R):+.2f} | {sum(Decimal(x["netReturnPct"]) for x in R)/len(R):+.3f}% | {sum(Decimal(x["netPnl"]) for x in R)/len(R):+.2f} |')
A('')
A('**读法**：累计盈亏与“每笔简单平均收益率”不是同一个加权口径（每笔固定100股，价格不同导致投入金额不同）；两者不可混用。')
A('')
A('## 按买入日 SCORE 排名（同一天同行业 Top10 的第 1–10 名）')
A('')
A('| 排名分组 | 笔数 | 盈利 | 胜率 | 已实现净盈亏(元) | 每笔简单平均净收益率 |')
A('|---|---:|---:|---:|---:|---:|')
for lo,hi in [(1,3),(4,7),(8,10)]:
 a=[x for x in R if lo<=x['rank']<=hi]; n=len(a); w=sum(1 for x in a if Decimal(x['netPnl'])>0)
 A(f'| {lo}–{hi} | {n} | {w} | {w/n*100:.2f}% | {sum(Decimal(x["netPnl"]) for x in a):+.2f} | {sum(Decimal(x["netReturnPct"]) for x in a)/n:+.3f}% |')
A('')
A('- 结论：排名与次日净收益**没有单调关系**（1–3 名累计盈亏为正但每笔简单平均仍为负；4–7 名累计净亏最大）。这组回补不能把“分数越高越会涨”当成已验证事实。')
A('- 这些是事后复盘，不回写规则、不改变权重；要看策略有效性，仍需更长样本与正式评估。')
A('')
A('## 最佳 / 最差已实现交易（按净收益率）')
A('')
A('| 类型 | 日期 | 行业 | 代码 | 名称 | 买→卖 | 净盈亏(元) | 净收益率 | 买入排名 |')
A('|---|---|---|---|---|---|---:|---:|---:|')
for label,rows in [('最佳',sorted(R,key=lambda x:Decimal(x['netReturnPct']),reverse=True)[:5]),('最差',sorted(R,key=lambda x:Decimal(x['netReturnPct']))[:5])]:
 for x in rows: A(f"| {label} | {x['date']} | {'医药' if x['industry']=='MED' else '银行'} | {x['code']} | {x['name']} | {x['buyPrice']}→{x['sellPrice']} | {Decimal(x['netPnl']):+.2f} | {Decimal(x['netReturnPct']):+.2f}% | {x['rank']} |")
A('')
A('## 具体复盘要点')
A('')
A('- **银行拖累最大**：180 笔银行交易只有 22 笔盈利（12.22%），已实现净亏 −2,223.37 元；医药 178 笔 39.89% 胜率、−401.26 元。低胜率与最低 5 元佣金对小额 100 股交易的成本拖累值得下一轮单独研究。')
A('- **高分不一定高收益**：高价股 `688235 百济神州`（12-01 买入排名 7）12-02 净亏 −1,273.70（−4.24%），是单笔最大亏损之一；`002432 九安医疗`（12-24 买入，信号日 12-23，排名 9）12-25 跌停顺延至 12-28 以 60.87 卖出，−1,026.17 元（−14.44%，属 12-28 补记）；12-23 买入的另一笔已在 12-24 以 71.0 卖出，赚 +390.31。')
A('- **好例子**：`600436 片仔癀`（12-10 买入排名 7）12-11 卖出 +712.53（+5.22%）；`300759 康龙化成`（12-21 买入排名 6）12-22 卖出 +246.42（+5.24%）。')
A('- **不因为单日盈亏改规则**；若要改进，需预登记新假设、用样本外数据验证。')
A('')
open(ROOT+'/REVIEW-SUMMARY.md','w',encoding='utf-8').write('\n'.join(L)+'\n')
print('wrote',ROOT+'/REVIEW-SUMMARY.md')
