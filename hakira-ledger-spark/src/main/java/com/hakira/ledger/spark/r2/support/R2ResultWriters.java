package com.hakira.ledger.spark.r2.support;

import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.r2.engine.BacktestEngine;
import com.hakira.ledger.spark.r2.engine.FactorPanelEngine;
import com.hakira.ledger.spark.r2.engine.ValidationSummaryCalculator;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

/** R2 结果表批量写（调用方控制事务与状态迁移）。 */
public final class R2ResultWriters {
    private R2ResultWriters() {}

    public static void deletePanelValues(Connection c, String panelId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM quant_factor_panel_value WHERE panel_id=?")) {
            ps.setString(1, panelId); ps.executeUpdate();
        }
    }

    public static void insertPanelValues(Connection c, String panelId,
                                         List<FactorPanelEngine.PanelValue> values) throws SQLException {
        String sql = "INSERT INTO quant_factor_panel_value(panel_id,trade_date,code,value,value_status," +
                "reason_code,anomaly_flags_json) VALUES(?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int n = 0;
            for (FactorPanelEngine.PanelValue v : values) {
                ps.setString(1, panelId);
                ps.setString(2, v.tradeDate().toString());
                ps.setString(3, v.code());
                if (v.value() == null) ps.setNull(4, Types.DECIMAL); else ps.setBigDecimal(4, v.value());
                ps.setString(5, v.valueStatus());
                ps.setString(6, v.reasonCode());
                if (v.anomalyFlags() == null || v.anomalyFlags().isEmpty()) ps.setNull(7, Types.VARCHAR);
                else ps.setString(7, B3Json.write(v.anomalyFlags()));
                ps.addBatch();
                if (++n % 2000 == 0) ps.executeBatch();
            }
            if (n % 2000 != 0) ps.executeBatch();
        }
    }

    public static void deleteValidationResults(Connection c, String validationId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM quant_factor_validation_horizon WHERE validation_id=?")) {
            ps.setString(1, validationId); ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM quant_factor_validation_daily WHERE validation_id=?")) {
            ps.setString(1, validationId); ps.executeUpdate();
        }
    }

    public static void insertValidationHorizons(Connection c, String validationId,
                                                List<ValidationSummaryCalculator.HorizonResult> horizons)
            throws SQLException {
        String sql = "INSERT INTO quant_factor_validation_horizon(validation_id,horizon_days,n_dates,n_obs," +
                "n_dates_quantile,mean_ic,median_ic,std_ic,icir,positive_ic_ratio,mean_rank_ic," +
                "median_rank_ic,std_rank_ic,rank_icir,positive_rank_ic_ratio,mean_top_return," +
                "mean_bottom_return,mean_long_short_return,quantile_mean_returns_json,sample_status," +
                "reasons_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (ValidationSummaryCalculator.HorizonResult h : horizons) {
                int i = 1;
                ps.setString(i++, validationId);
                ps.setInt(i++, h.horizonDays());
                ps.setInt(i++, h.nDates());
                ps.setLong(i++, h.nObs());
                ps.setInt(i++, h.nDatesQuantile());
                setDec(ps, i++, h.meanIc()); setDec(ps, i++, h.medianIc()); setDec(ps, i++, h.stdIc());
                setDec(ps, i++, h.icir()); setDec(ps, i++, h.positiveIcRatio());
                setDec(ps, i++, h.meanRankIc()); setDec(ps, i++, h.medianRankIc()); setDec(ps, i++, h.stdRankIc());
                setDec(ps, i++, h.rankIcIr()); setDec(ps, i++, h.positiveRankIcRatio());
                setDec(ps, i++, h.meanTopReturn()); setDec(ps, i++, h.meanBottomReturn());
                setDec(ps, i++, h.meanLongShortReturn());
                ps.setString(i++, h.quantileMeanReturns() == null ? null : B3Json.write(h.quantileMeanReturns()));
                ps.setString(i++, h.sampleStatus());
                ps.setString(i++, h.reasons() == null ? null : B3Json.write(h.reasons()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public static void insertValidationDaily(Connection c, String validationId,
                                             List<ValidationSummaryCalculator.DailyResult> daily)
            throws SQLException {
        String sql = "INSERT INTO quant_factor_validation_daily(validation_id,signal_date,horizon_days," +
                "entry_date,exit_date,n,ic,rank_ic,reason_code,quantile_returns_json,top_return," +
                "bottom_return,long_short_return) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int n = 0;
            for (ValidationSummaryCalculator.DailyResult d : daily) {
                int i = 1;
                ps.setString(i++, validationId);
                ps.setString(i++, d.signalDate().toString());
                ps.setInt(i++, d.horizonDays());
                ps.setString(i++, d.entryDate() == null ? null : d.entryDate().toString());
                ps.setString(i++, d.exitDate() == null ? null : d.exitDate().toString());
                ps.setInt(i++, d.n());
                setDec(ps, i++, d.ic()); setDec(ps, i++, d.rankIc());
                ps.setString(i++, d.reasonCode());
                ps.setString(i++, d.quantileReturns() == null ? null : B3Json.write(d.quantileReturns()));
                setDec(ps, i++, d.topReturn()); setDec(ps, i++, d.bottomReturn());
                setDec(ps, i++, d.longShortReturn());
                ps.addBatch();
                if (++n % 2000 == 0) ps.executeBatch();
            }
            if (n % 2000 != 0) ps.executeBatch();
        }
    }

    public static void deleteBacktestResults(Connection c, String backtestId) throws SQLException {
        for (String table : List.of("quant_backtest_equity_daily", "quant_backtest_trade",
                "quant_backtest_position_daily")) {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + table + " WHERE backtest_id=?")) {
                ps.setString(1, backtestId); ps.executeUpdate();
            }
        }
    }

    public static void insertBacktestEquity(Connection c, String backtestId,
                                            List<BacktestEngine.EquityRow> rows) throws SQLException {
        String sql = "INSERT INTO quant_backtest_equity_daily(backtest_id,trade_date,equity,equity_index," +
                "cash,position_value,daily_return,benchmark_value,benchmark_index,benchmark_daily_return," +
                "drawdown,holdings_count,buy_amount,sell_amount,fees) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (BacktestEngine.EquityRow e : rows) {
                int i = 1;
                ps.setString(i++, backtestId);
                ps.setString(i++, e.tradeDate().toString());
                ps.setBigDecimal(i++, e.equity());
                ps.setBigDecimal(i++, e.equityIndex());
                ps.setBigDecimal(i++, e.cash());
                ps.setBigDecimal(i++, e.positionValue());
                setDec(ps, i++, e.dailyReturn());
                setDec(ps, i++, e.benchmarkValue());
                setDec(ps, i++, e.benchmarkIndex());
                setDec(ps, i++, e.benchmarkDailyReturn());
                ps.setBigDecimal(i++, e.drawdown());
                ps.setInt(i++, e.holdingsCount());
                ps.setBigDecimal(i++, e.buyAmount());
                ps.setBigDecimal(i++, e.sellAmount());
                ps.setBigDecimal(i++, e.fees());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public static void insertBacktestTrades(Connection c, String backtestId,
                                            List<BacktestEngine.TradeRow> trades) throws SQLException {
        String sql = "INSERT INTO quant_backtest_trade(backtest_id,trade_seq,signal_date,execution_date," +
                "code,side,trigger_code,requested_qty,filled_qty,expired_qty,price,amount,commission," +
                "stamp_duty,transfer_fee,status,reason_code,rank_no,target_weight,detail_json) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (BacktestEngine.TradeRow t : trades) {
                int i = 1;
                ps.setString(i++, backtestId);
                ps.setInt(i++, t.tradeSeq());
                ps.setString(i++, t.signalDate().toString());
                ps.setString(i++, t.executionDate().toString());
                ps.setString(i++, t.code());
                ps.setString(i++, t.side());
                ps.setString(i++, t.triggerCode());
                ps.setInt(i++, t.requestedQty());
                ps.setInt(i++, t.filledQty());
                ps.setInt(i++, t.expiredQty());
                setDec(ps, i++, t.price());
                setDec(ps, i++, t.amount());
                ps.setBigDecimal(i++, t.commission() == null ? BigDecimal.ZERO : t.commission());
                ps.setBigDecimal(i++, t.stampDuty() == null ? BigDecimal.ZERO : t.stampDuty());
                ps.setBigDecimal(i++, t.transferFee() == null ? BigDecimal.ZERO : t.transferFee());
                ps.setString(i++, t.status());
                ps.setString(i++, t.reasonCode());
                if (t.rankNo() == null) ps.setNull(i++, Types.INTEGER); else ps.setInt(i++, t.rankNo());
                setDec(ps, i++, t.targetWeight());
                ps.setString(i++, t.detail() == null ? null : B3Json.write(t.detail()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public static void insertBacktestPositions(Connection c, String backtestId,
                                               List<BacktestEngine.PositionRow> rows) throws SQLException {
        String sql = "INSERT INTO quant_backtest_position_daily(backtest_id,trade_date,code,qty,avg_cost," +
                "entry_date,valuation_price,price_date,market_value,weight) VALUES(?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int n = 0;
            for (BacktestEngine.PositionRow p : rows) {
                int i = 1;
                ps.setString(i++, backtestId);
                ps.setString(i++, p.tradeDate().toString());
                ps.setString(i++, p.code());
                ps.setInt(i++, p.qty());
                ps.setBigDecimal(i++, p.avgCost());
                ps.setString(i++, p.entryDate().toString());
                ps.setBigDecimal(i++, p.valuationPrice());
                ps.setString(i++, p.priceDate().toString());
                ps.setBigDecimal(i++, p.marketValue());
                setDec(ps, i++, p.weight());
                ps.addBatch();
                if (++n % 2000 == 0) ps.executeBatch();
            }
            if (n % 2000 != 0) ps.executeBatch();
        }
    }

    private static void setDec(PreparedStatement ps, int i, BigDecimal v) throws SQLException {
        if (v == null) ps.setNull(i, Types.DECIMAL);
        else ps.setBigDecimal(i, v);
    }
}
