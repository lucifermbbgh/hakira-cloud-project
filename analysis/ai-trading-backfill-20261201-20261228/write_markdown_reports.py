import os,runpy,json,csv
from decimal import Decimal
from collections import Counter
G=runpy.run_path('.runtime/ai-backfill-20261201-20261228/generate_backfill_report.py')
daily=G['daily']; roundtrips=G['roundtrips']; stats=json.load(open('.runtime/ai-backfill-20261201-20261228/stats.json'))
lead_find=G['lead_find']; audit_info=G['audit_info']; names=G['names']; scoresfn=G['scores']; met=G['met']; idx=G['idx']; days=G['days']; INIT=G['INIT']
ROOT='.runtime/ai-backfill-20261201-20261228'; os.makedirs(ROOT+'/daily',exist_ok=True)
IND={'MED':'医药生物','BANK':'银行'}
ML={'TREND_STRENGTH':'趋势强度','ROC20':'20日动量','VOL20':'20日波动','AMT20':'20日均额','RSI14':'RSI14'}

def pnum(x,d=2):
 try:return f'{float(x):+.{d}f}%'
 except:return '—'
def amt(x):
 try:return f'{float(x)/100000000:.2f}亿'
 except:return '—'
def sub(a,b): return Decimal(str(a))-Decimal(str(b))
def ind_summary(day,ind):
 top=day['industries'][ind]['top10']
 lines=[]
 lines.append(f"### {IND[ind]}（样本 {day['industries'][ind]['universeSize']} 只｜基础 TRIGGER 通过 {day['industries'][ind]['triggerPassCount']} 只｜SCORE Top10 命中）")
 lines.append('')
 lines.append('| 排名 | 代码 | 名称 | 综合分 | 趋势强度 | 20日动量 | 20日波动 | 20日均额 | RSI14 | 基础TRIGGER | 本轮执行 |')
 lines.append('|---:|---|---|---:|---:|---:|---:|---:|---:|:---:|---|')
 buys={(x['code']):x for x in day['buys'] if x['industry']==ind}
 skips={x.get('code'):x for x in day['skipped'] if x.get('side')=='BUY' and x['industry']==ind}
 for x in top:
  dm={it['metric']:it for it in x['detail']}
  v=lambda m: f"{float(dm[m]['value'])*100:+.2f}%" if m in ('TREND_STRENGTH','ROC20','VOL20') else (f"{float(dm[m]['value']):.1f}" if m=='RSI14' else amt(dm[m]['value']))
  if x['code'] in buys: ex='买入100股'
  elif x['code'] in skips: ex='未成交（'+skips[x['code']]['reason']+'）'
  else: ex='观察'
  lines.append(f"| {x['rank']} | {x['code']} | {x['name']} | {x['score']} | {v('TREND_STRENGTH')} | {v('ROC20')} | {v('VOL20')} | {v('AMT20')} | {v('RSI14')} | {'✓' if x['trigger'] else '—'} | {ex} |")
 lines.append('')
 # reason for highest score (and explain all components)
 first=top[0]; dm={it['metric']:it for it in first['detail']}
 lines.append(f"**为什么买：** {first['name']}（{first['code']}）综合分 {first['score']}，本行业第 1。"
              f"分项：趋势强度 {float(dm['TREND_STRENGTH']['value'])*100:.2f}%（p={float(dm['TREND_STRENGTH']['pct'])*100:.1f}%）、"
              f"20日动量 {float(dm['ROC20']['value'])*100:.2f}%（p={float(dm['ROC20']['pct'])*100:.1f}%）、"
              f"20日年化波动 {float(dm['VOL20']['value'])*100:.2f}%（低波 p={float(dm['VOL20']['pct'])*100:.1f}%）、"
              f"20日均额 {amt(dm['AMT20']['value'])}（p={float(dm['AMT20']['pct'])*100:.1f}%）、"
              f"RSI14 {float(dm['RSI14']['value']):.1f}（健康 p={float(dm['RSI14']['pct'])*100:.1f}%）。"
              f"加权（30/25/20/15/10）后进入 SCORE Top10；基础 TRIGGER {'通过' if first['trigger'] else '未全通过'}。")
 lines.append('')
 return '\n'.join(lines)

def audit_by_rule(D):
 c=Counter(r for d,r,s,st in lead_find if d<=D); return c

def buy_sell_tables(day):
 D=day['date']; lines=[]
 lines.append('**今日开盘卖出（上日买入，T+1 全部卖出）**')
 if day['sells']:
  lines.append('')
  lines.append('| 行业 | 代码 | 名称 | 数量 | 买入日→卖出日 | 买价→卖价 | 净盈亏(元) | 净收益率 |')
  lines.append('|---|---|---|---:|---|---|---:|---:|')
  for s in day['sells']:
   lines.append(f"| {IND[s['industry']]} | {s['code']} | {s['name']} | {s['qty']} | {s['buyDate']}→{s['date']} | {s['buyPrice']}→{s['sellPrice']} | {float(s['netPnl']):+,.2f} | {float(s['netReturnPct']):+.2f}% |")
 else: lines.append('\n- 无（12-01 为首个回补交易日）。')
 lines.append('')
 lines.append('**今日开盘买入（由上一交易日收盘后 S 评分确定，每只 100 股）**')
 if day['buys']:
  lines.append('')
  lines.append('| 行业 | 排名 | 代码 | 名称 | 价（开盘） | 金额 | 费用 |')
  lines.append('|---|---:|---|---|---:|---:|---:|')
  for b in day['buys']:
   lines.append(f"| {IND[b['industry']]} | {b['rank']} | {b['code']} | {b['name']} | {b['price']} | {b['amount']} | {b['fee']} |")
 else: lines.append('\n- 无。')
 if day['skipped']:
  lines.append('')
  lines.append('**未成交/跳过：** '+ '；'.join(f"{IND.get(x['industry'],x['industry'])} {x['code']} {x.get('name',names.get(x['code'],''))} {x['side']} → {x['reason']}" for x in day['skipped']))
 lines.append('')
 return '\n'.join(lines)

def flow_table(i,day):
 prev=daily[i-1] if i>0 else None
 e=day['eod']; pe=prev['eod'] if prev else None
 lines=[]
 lines.append('| 项目 | 医药生物 | 银行 | 合计 |')
 lines.append('|---|---:|---:|---:|')
 starts={k:(Decimal(pe['cash'][k]) if pe else INIT) for k in ['MED','BANK']}
 sells={k:sum(Decimal(s['amount'])-Decimal(s['sellFee']) for s in day['sells'] if s['industry']==k) for k in ['MED','BANK']}
 buys={k:sum(Decimal(b['amount'])+Decimal(b['fee']) for b in day['buys'] if b['industry']==k) for k in ['MED','BANK']}
 ends={k:Decimal(e['cash'][k]) for k in ['MED','BANK']}
 for k in ['MED','BANK']: assert abs((starts[k]+sells[k]-buys[k])-ends[k])<Decimal('0.01'), (day['date'],k,starts[k],sells[k],buys[k],ends[k])
 lines.append('| 期初现金 |'+''.join(f' {starts[k]} |' for k in ['MED','BANK'])+f' {sum(starts.values())} |')
 lines.append('| 卖出证券收到现金（净额） |'+''.join(f' {sells[k]} |' for k in ['MED','BANK'])+f' {sum(sells.values())} |')
 lines.append('| 买入证券支付现金（含费用） |'+''.join(f' {buys[k]} |' for k in ['MED','BANK'])+f' {sum(buys.values())} |')
 lines.append('| 买卖净现金流 |'+''.join(f' {sells[k]-buys[k]} |' for k in ['MED','BANK'])+f' {sum(sells.values())-sum(buys.values())} |')
 lines.append('| 期末现金 |'+''.join(f' {ends[k]} |' for k in ['MED','BANK'])+f' {sum(ends.values())} |')
 lines.append('| 收盘持仓市值 |'+''.join(f' {e["marketValue"][k]} |' for k in ['MED','BANK'])+f' {Decimal(e["marketValue"]["MED"])+Decimal(e["marketValue"]["BANK"])} |')
 lines.append('| 日终总权益 |'+''.join(f' {e["equity"][k]} |' for k in ['MED','BANK'])+f' {e["equityTotal"]} |')
 rets={k:((Decimal(e['equity'][k])/(Decimal(pe['equity'][k]) if pe else INIT)-1)*100).quantize(Decimal('0.0001')) for k in ['MED','BANK']}
 total_ret=Decimal(e['dayReturnPct'])
 lines.append('| 当日收益率 |'+''.join(f' {rets[k]}% |' for k in ['MED','BANK'])+f' {total_ret}% |')
 cum={k:((Decimal(e['equity'][k])/INIT-1)*100).quantize(Decimal('0.0001')) for k in ['MED','BANK']}
 lines.append('| 累计收益率（每行业初始 200000） |'+''.join(f' {cum[k]}% |' for k in ['MED','BANK'])+f' {e["cumReturnPct"]}% |')
 pnl={k:Decimal(e['equity'][k])-(Decimal(pe['equity'][k]) if pe else INIT) for k in ['MED','BANK']}
 lines.append('| 当日盈亏（元） |'+''.join(f' {pnl[k]:+.2f} |' for k in ['MED','BANK'])+f' {sum(pnl.values()):+.2f} |')
 lines.append('')
 return '\n'.join(lines)

cum_score=0; cum_trig=0
for i,day in enumerate(daily):
 D=day['date']; e=day['eod']; ai=audit_info(D); prev=daily[i-1] if i>0 else None
 # audit: before this day cumulative? Use audit_info for D=ends through D.
 sells=day['sells']; wins=sum(1 for s in sells if Decimal(s['netPnl'])>0); losses=len(sells)-wins
 avg=sum(Decimal(s['netReturnPct']) for s in sells)/len(sells) if sells else None
 best=max(sells,key=lambda s:Decimal(s['netReturnPct'])) if sells else None; worst=min(sells,key=lambda s:Decimal(s['netReturnPct'])) if sells else None
 cum_score += sum(1 for ind in ['MED','BANK'] for x in day['industries'][ind]['top10'] if x['rank']<=10)
 cum_trig += sum(day['industries'][ind]['triggerPassCount'] for ind in ['MED','BANK'])
 rulec=audit_by_rule(D)
 rule_line='、'.join(f'{k} {v}' for k,v in rulec.most_common()) or '无'
 # index context
 prev_idx=idx.get(day['signalDate']); cur_idx=idx.get(D)
 idxline=f"沪深300：前收 {prev_idx[1]:.2f} → 今开 {cur_idx[0]:.2f} → 今收 {cur_idx[1]:.2f}（{e['benchmarkReturnPct']}%）。" if prev_idx and cur_idx else ''
 lines=[]
 lines.append(f'# {D} 开盘量化分析 / 交易决策 / 日终复盘')
 lines.append('')
 lines.append(f'> **影子研究回补（非正式前瞻样本、非账本入账）**｜信号日（数据截止）：{day["signalDate"]} 收盘｜执行日：{D} 开盘｜生成：2026-12-28')
 lines.append('')
 lines.append('## 一、市场与决策口径')
 lines.append('')
 lines.append('- '+idxline+' 本日涨跌按前收到收盘计算。')
 lines.append('- **买入条件**：SCORE 规则 `QR-MED-SCORE-V1` 的 Top10 命中（银行按同公式计算）；加权项：趋势强度30%、20日动量25%、20日年化波动20%、20日均额15%、RSI14 10%。方向：波动越低越好；RSI 以 50 为中性，越偏离 50 健康分越低。')
 lines.append('- **基础 TRIGGER 观察**：RSI14<70、趋势强度>0、20日年化波动<0.60、20日均额≥5000万。该条件只作辅助解释，不改变 SCORE Top10 名单。')
 lines.append('- **执行**：每行业 200,000 元影子现金；开盘每只 100 股；次一交易日开盘全部卖出；未计分红/复权/参与率/滑点，费用：佣金0.025%最低5元、过户0.001%、卖出印花税0.05%。')
 lines.append('')
 lines.append('## 二、盘前量化研究指标与规则判（数据截至 '+day['signalDate']+' 收盘）')
 lines.append('')
 lines.append(ind_summary(day,'MED'))
 lines.append(ind_summary(day,'BANK'))
 lines.append('## 三、今日开盘交易')
 lines.append('')
 lines.append(buy_sell_tables(day))
 lines.append('## 四、日终现金与权益报表')
 lines.append('')
 lines.append(flow_table(i,day))
 lines.append(f"- 上日收盘总权益：{prev['eod']['equityTotal'] if prev else '400000.00'} 元 → 本日收盘 {e['equityTotal']} 元；日收益 {e['dayReturnPct']}%，累计 {e['cumReturnPct']}%。")
 lines.append(f"- 累计费用 {e['cumFees']} 元，累计成交额 {e['cumTurnover']} 元；本日总权益与前日差：{Decimal(e['equityTotal'])-Decimal(prev['eod']['equityTotal']) if prev else Decimal(e['equityTotal'])-INIT*2:+.2f} 元。")
 lines.append('')
 lines.append('## 五、交易决策复盘（今日卖出的是上一交易日买入）')
 lines.append('')
 if sells:
  lines.append(f"- 卖出 {len(sells)} 笔；盈利 {wins} 笔、亏损 {losses} 笔；平均净收益率 {avg:+.2f}%。")
  lines.append(f"- 最佳：{best['name']} {best['code']} {float(best['netReturnPct']):+.2f}%；最差：{worst['name']} {worst['code']} {float(worst['netReturnPct']):+.2f}%。")
  lines.append('- 复盘结论：这只是规则 Top10 的历史统计验证；不调参、不因为单日盈亏改规则；逐笔明细见 `roundtrips.csv`。')
 else: lines.append('- 今日为首个决策日，无上一交易日买入可复盘。')
 if day['skipped']:
  lines.append('- 未执行：'+ '；'.join(f"{x['code']} {x.get('name',names.get(x['code'],''))} {x['side']} {x['reason']}" for x in day['skipped'])+ '。涨跌停按不成交处理；未卖出仓位留到下一正常交易时点。')
 lines.append('')
 lines.append('## 六、累计审计指标与规则命中')
 lines.append('')
 lines.append(f"- **系统审计（全系统，非影子交易）**：累计发现 {ai['cum']} 条（{ai['bySeverity'] or '无'}；OPEN {ai['open']}）；按规则：{rule_line}。当日 audit_run {ai['runs']} 次，最新 rule_count={ai['latestRules'] if ai['latestRules'] is not None else '—'}、hit_count={ai['latestHit'] if ai['latestHit'] is not None else '—'}、new_count={ai['latestNew'] if ai['latestNew'] is not None else '—'}。")
 lines.append(f"- **量化规则命中**：今日 SCORE Top10 命中 20 只（每行业10只）；累计 {cum_score} 次。基础 TRIGGER 今日通过 {day['industries']['MED']['triggerPassCount']+day['industries']['BANK']['triggerPassCount']} 只；累计 {cum_trig} 只。")
 lines.append('- **说明**：审计数字取自现有 `audit_finding` / `audit_run`，是系统审计域累计，不是本次影子回补产生的交易审计；回补未写 `quant_decision`、`trade_order`、`trade_fill`、`journal_entry`、`quant_daily_run`，也不纳入正式前瞻评估。')
 lines.append('')
 lines.append('---')
 lines.append('完整 CSV：`quant-candidates-top10.csv` / `roundtrips.csv` / `daily-summary.csv`。方法、全期汇总与局限见 `../SUMMARY.md`。')
 with open(f'{ROOT}/daily/{D}.md','w',encoding='utf-8') as f: f.write('\n'.join(lines)+'\n')

# pending 12-28 pre-open report using 12-25 close signals (no execution; 12-28 daily bar not in DB yet)
lines=['# 2026-12-28（周一）盘前量化分析与待执行清单（未成交，非日终）','',
'> **影子研究回补**｜数据截止 2026-12-25 收盘｜截至生成时间 2026-12-28 11:46，数据库最新完整日线只到 12-25，12-28 日线/分钟线未入库，因此以下只列盘前规则输出，不计算 12-28 开盘收益或日终权益。','',
'## 待卖：12-25 开盘买入、按规则应在今日开盘卖出的持仓','']
# pending holdings from final state snapshot: we don't have it imported except via daily? use buys - sells mapping by compute from roundtrips? easier reconstruct from generator's state not in dict.
# group buys on 12-25 not in roundtrips sold on 12-25
soldkeys={(t['buyDate'],t['code']) for t in roundtrips if t['date']=='2026-12-25'}
held=[b for b in daily[-1]['buys'] if (b['date'],b['code']) not in soldkeys]
# also any unsold from earlier: none from simulation output except 002432; include via positions not available. Use note from all skipped.
lines.append('| 行业 | 代码 | 名称 | 数量 | 12-25 买价 |')
lines.append('|---|---|---|---:|---:|')
for b in held:
 lines.append(f"| {IND[b['industry']]} | {b['code']} | {b['name']} | {b['qty']} | {b['price']} |")
lines.append(''); lines.append('另：12-25 医药持仓 002432 九安医疗 LIMIT_DOWN 未卖出，继续持有；见当日报告。')
lines.append(''); lines.append('## 今日盘前 SCORE Top10（用 2026-12-25 收盘数据）')
for ind in ['MED','BANK']:
 lines.append(''); lines.append(f'### {IND[ind]}')
 lines.append('')
 lines.append('| 排名 | 代码 | 名称 | 综合分 | 基础TRIGGER |'); lines.append('|---:|---|---|---:|:---:|')
 sc=scoresfn('2026-12-25',ind)
 for x in sc[:10]: lines.append(f"| {x['rank']} | {x['code']} | {x['name']} | {x['score']} | {'✓' if x['trigger'] else '—'} |")
lines.append(''); lines.append('> 本清单是待执行/待复核的盘前研究输出，未计收益、未写正式订单，不能当作 12-28 日终结果。')
with open(f'{ROOT}/daily/2026-12-28-preopen.md','w',encoding='utf-8') as f: f.write('\n'.join(lines)+'\n')
print('wrote',len(daily),'daily reports + pending')
