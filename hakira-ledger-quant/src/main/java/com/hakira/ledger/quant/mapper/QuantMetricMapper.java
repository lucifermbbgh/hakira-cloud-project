package com.hakira.ledger.quant.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface QuantMetricMapper {

    @Select("SELECT metric_code AS metricCode, metric_name AS metricName, category, unit, direction, formula, " +
            "window_days AS windowDays, description, version, status FROM quant_metric ORDER BY category, metric_code")
    List<Map<String, Object>> listMetrics();

    @Select("SELECT MAX(trade_date) FROM market_daily_bar")
    LocalDate latestTradeDate();

    @Select("<script>SELECT code, trade_date AS tradeDate, open, close, high, low, amount, volume, trade_status AS tradeStatus " +
            "FROM market_daily_bar WHERE code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach> " +
            "AND trade_date BETWEEN #{fromDate} AND #{toDate} ORDER BY code, trade_date</script>")
    List<Map<String, Object>> selectBars(@Param("codes") List<String> codes, @Param("fromDate") LocalDate fromDate,
                                        @Param("toDate") LocalDate toDate);

    @Select("<script>SELECT code, trade_date AS tradeDate, factor " +
            "FROM market_adjust_factor WHERE code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach> " +
            "ORDER BY code, trade_date</script>")
    List<Map<String, Object>> selectAdjustFactors(@Param("codes") List<String> codes);

    @Insert("INSERT INTO quant_metric_value(trade_date, code, metric_code, value) " +
            "VALUES(#{tradeDate}, #{code}, #{metricCode}, #{value}) " +
            "ON DUPLICATE KEY UPDATE value = VALUES(value), computed_at = CURRENT_TIMESTAMP")
    int upsertValue(@Param("tradeDate") LocalDate tradeDate, @Param("code") String code,
                    @Param("metricCode") String metricCode, @Param("value") BigDecimal value);

    @Delete("DELETE FROM quant_metric_value WHERE trade_date = #{tradeDate} AND code = #{code} " +
            "AND metric_code IN ('TREND_STRENGTH_HFQ','ROC20_HFQ','VOL20_HFQ','AMT20_HFQ','RSI14_HFQ')")
    int deleteHfqValues(@Param("tradeDate") LocalDate tradeDate, @Param("code") String code);

    @Select("SELECT metric_code AS metricCode, value FROM quant_metric_value " +
            "WHERE trade_date = #{tradeDate} AND code = #{code} ORDER BY metric_code")
    List<Map<String, Object>> listValuesForCode(@Param("tradeDate") LocalDate tradeDate, @Param("code") String code);

    @Select("SELECT trade_date AS tradeDate, metric_code AS metricCode, code, value, computed_at AS computedAt " +
            "FROM quant_metric_value WHERE metric_code = #{metricCode} AND code = #{code} " +
            "AND trade_date BETWEEN #{fromDate} AND #{toDate} ORDER BY trade_date")
    List<Map<String, Object>> listSeries(@Param("metricCode") String metricCode, @Param("code") String code,
                                         @Param("fromDate") LocalDate fromDate, @Param("toDate") LocalDate toDate);

    @Select("<script>SELECT code, metric_code AS metricCode, value FROM quant_metric_value " +
            "WHERE trade_date = #{tradeDate} AND code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></script>")
    List<Map<String, Object>> listValuesForCodes(@Param("tradeDate") LocalDate tradeDate,
                                                 @Param("codes") List<String> codes);
}
