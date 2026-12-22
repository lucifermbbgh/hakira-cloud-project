-- ============================================================
-- PHASE2-09 模拟盘策略组合（挂在现有模拟账户 SIM-001 上）
-- 说明：账簿为单账套（未按交易账户分账），模拟盘沿用 SIM-001 账户，由 PF-PAPER 组合做风控限额校验
-- 该组合只定义限额与成分参考（10 只 ETF 等权 0.095 = 0.95）；策略实际持仓由执行引擎决定
-- ============================================================

USE hakira_ledger;

INSERT IGNORE INTO portfolio(portfolio_id, name, account_id, status, description)
VALUES ('PF-PAPER', '策略模拟盘组合', 'SIM-001', 'ACTIVE',
        'PHASE2-09 模拟盘：ETF 动量轮动（10 只宽基/风格 ETF）；风控限额供委托前试算使用');

INSERT IGNORE INTO portfolio_item(portfolio_id, code, target_weight) VALUES
('PF-PAPER', '510300', 0.0950),
('PF-PAPER', '510050', 0.0950),
('PF-PAPER', '510500', 0.0950),
('PF-PAPER', '159915', 0.0950),
('PF-PAPER', '159919', 0.0950),
('PF-PAPER', '588000', 0.0950),
('PF-PAPER', '512880', 0.0950),
('PF-PAPER', '512690', 0.0950),
('PF-PAPER', '159949', 0.0950),
('PF-PAPER', '512100', 0.0950);

INSERT IGNORE INTO portfolio_risk_limit(portfolio_id, max_single_weight, max_total_position, max_order_amount, default_stop_loss_pct, default_take_profit_pct)
VALUES ('PF-PAPER', 0.5000, 1.0000, 150000.00, -0.0600, 0.2000);
