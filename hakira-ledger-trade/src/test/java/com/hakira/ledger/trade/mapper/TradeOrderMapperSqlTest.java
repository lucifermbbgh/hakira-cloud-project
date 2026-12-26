package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-01：用注解 SQL 文本固定 NEXT_OPEN 的选取/过期边界（避免只能靠人工 SQL Review）。 */
class TradeOrderMapperSqlTest {

    private static String selectSql(String method, Class<?>... params) throws Exception {
        Select select = TradeOrderMapper.class.getMethod(method, params).getAnnotation(Select.class);
        return String.join(" ", select.value());
    }

    private static String updateSql(String method, Class<?>... params) throws Exception {
        Update update = TradeOrderMapper.class.getMethod(method, params).getAnnotation(Update.class);
        return String.join(" ", update.value());
    }

    @Test
    void selectOpenOrdersKeepsNextOpenToExecutionDayAndLegacyToLte() throws Exception {
        String sql = selectSql("selectOpenOrders", LocalDate.class, String.class);
        assertTrue(sql.contains("execution_policy = 'NEXT_OPEN' AND trade_date = #{tradeDate}"), sql);
        assertTrue(sql.contains("execution_policy IS NULL AND trade_date &lt;= #{tradeDate}"), sql);
    }

    @Test
    void expirySqlsSeparateNextOpenFromLegacyDay() throws Exception {
        String dayExpire = updateSql("expireDayOrders", LocalDate.class, String.class, String.class);
        assertTrue(dayExpire.contains("execution_policy IS NULL"), dayExpire);
        String nextExpire = updateSql("expireNextOpenOrders", LocalDate.class, String.class, String.class);
        assertTrue(nextExpire.contains("execution_policy = 'NEXT_OPEN'"), nextExpire);
        for (String sql : new String[]{dayExpire, nextExpire}) {
            assertTrue(sql.contains("trade_date &lt;= #{tradeDate}"), sql);
            assertTrue(sql.contains("<if test=\"accountId != null and accountId != ''\">AND account_id = #{accountId}</if>"), sql);
        }
        String nextSelect = selectSql("selectNextOpenOrdersToExpire", LocalDate.class, String.class);
        assertTrue(nextSelect.contains("execution_policy = 'NEXT_OPEN'"), nextSelect);
        String daySelect = selectSql("selectDayOrdersToExpire", LocalDate.class, String.class);
        assertTrue(daySelect.contains("execution_policy IS NULL"), daySelect);
    }

    @Test
    void insertOrderColumnsAndMaxMinQueriesCarryNewFields() throws Exception {
        Insert insert = TradeOrderMapper.class.getMethod("insertNewOrder", String.class, String.class, String.class,
                String.class, String.class, BigDecimal.class, int.class, LocalDate.class, String.class, String.class,
                String.class, String.class, String.class, String.class, LocalDate.class).getAnnotation(Insert.class);
        String sql = String.join(" ", insert.value());
        assertTrue(sql.contains("execution_policy, signal_date"), sql);
        assertTrue(sql.contains("#{executionPolicy}, #{signalDate}"), sql);
        assertTrue(TradeOrderMapper.ORDER_COLUMNS.contains("execution_policy AS executionPolicy"));
        assertTrue(TradeOrderMapper.ORDER_COLUMNS.contains("signal_date AS signalDate"));
        String next = selectSql("selectNextTradingDate", LocalDate.class);
        assertTrue(next.contains("trade_date > #{signalDate} AND is_open = 1"), next);
        String sum = selectSql("sumFillQtyOnDate", String.class, LocalDate.class);
        assertTrue(sum.contains("SUM(qty)") && sum.contains("order_id = #{orderId}")
                && sum.contains("trade_date = #{tradeDate}"), sum);
    }
}
