package com.hakira.ledger.trade.mapper;

import com.hakira.ledger.trade.dto.market.MarketCalendarItem;
import com.hakira.ledger.trade.dto.market.MarketDailyBarItem;
import com.hakira.ledger.trade.dto.market.MarketDatasetItem;
import com.hakira.ledger.trade.dto.market.MarketFactorEvent;
import com.hakira.ledger.trade.dto.market.MarketIndexBarItem;
import com.hakira.ledger.trade.dto.market.MarketInstrumentItem;
import com.hakira.ledger.trade.dto.market.MarketMinuteBarItem;
import com.hakira.ledger.trade.dto.market.MarketJobItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * PHASE2-05 行情数据只读查询（MySQL）。返回类型为带 OpenAPI 描述的 DTO。
 */
@Mapper
public interface MarketDataMapper {

    @Select("""
            <script>
            SELECT code, name, market, board, asset_type AS assetType, list_date AS listDate,
                   delist_date AS delistDate, lot_size AS lotSize, tick_size AS tickSize,
                   price_limit_pct AS priceLimitPct, t_plus AS tPlus, status
            FROM market_instrument
            <where>
              <if test="market != null and market != ''">AND market = #{market}</if>
              <if test="assetType != null and assetType != ''">AND asset_type = #{assetType}</if>
              <if test="status != null and status != ''">AND status = #{status}</if>
              <if test="keyword != null and keyword != ''">AND (code LIKE CONCAT('%',#{keyword},'%') OR name LIKE CONCAT('%',#{keyword},'%'))</if>
            </where>
            ORDER BY market, code
            LIMIT #{offset}, #{size}
            </script>
            """)
    List<MarketInstrumentItem> instruments(@Param("market") String market,
                                           @Param("assetType") String assetType,
                                           @Param("status") String status,
                                           @Param("keyword") String keyword,
                                           @Param("offset") int offset,
                                           @Param("size") int size);

    @Select("""
            <script>
            SELECT COUNT(*) FROM market_instrument
            <where>
              <if test="market != null and market != ''">AND market = #{market}</if>
              <if test="assetType != null and assetType != ''">AND asset_type = #{assetType}</if>
              <if test="status != null and status != ''">AND status = #{status}</if>
              <if test="keyword != null and keyword != ''">AND (code LIKE CONCAT('%',#{keyword},'%') OR name LIKE CONCAT('%',#{keyword},'%'))</if>
            </where>
            </script>
            """)
    long instrumentCount(@Param("market") String market,
                         @Param("assetType") String assetType,
                         @Param("status") String status,
                         @Param("keyword") String keyword);

    @Select("SELECT trade_date AS tradeDate, prev_trade_date AS prevTradeDate, " +
            "next_trade_date AS nextTradeDate, is_open AS isOpen " +
            "FROM market_calendar WHERE trade_date BETWEEN #{start} AND #{end} ORDER BY trade_date")
    List<MarketCalendarItem> calendar(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("SELECT code, trade_date AS tradeDate, open, high, low, close, pre_close AS preClose, " +
            "volume, amount, turnover_rate AS turnoverRate, trade_status AS tradeStatus, batch_id AS batchId " +
            "FROM market_daily_bar WHERE code = #{code} AND trade_date BETWEEN #{start} AND #{end} ORDER BY trade_date")
    List<MarketDailyBarItem> dailyBars(@Param("code") String code,
                                       @Param("start") LocalDate start,
                                       @Param("end") LocalDate end);

    @Select("SELECT asset_type FROM market_instrument WHERE code = #{code}")
    String instrumentAssetType(@Param("code") String code);

    @Select("SELECT name FROM market_instrument WHERE code = #{code}")
    String instrumentName(@Param("code") String code);

    @Select("SELECT index_name FROM market_index WHERE index_code = #{code}")
    String indexName(@Param("code") String code);

    @Select("SELECT trade_date AS tradeDate, factor, cum_dividend AS cumDividend, reason " +
            "FROM market_adjust_factor WHERE code = #{code} ORDER BY trade_date")
    List<MarketFactorEvent> adjustFactors(@Param("code") String code);

    @Select("SELECT j.job_id AS jobId, j.job_type AS jobType, j.data_date AS dataDate, j.status AS status, " +
            "j.batch_id AS batchId, j.target_code AS targetCode, " +
            "CASE WHEN j.job_type = 'INDEX' THEN ix.index_name ELSE mi.name END AS targetName, " +
            "j.fetched_rows AS fetchedRows, j.inserted_rows AS insertedRows, " +
            "j.started_at AS startedAt, j.finished_at AS finishedAt, j.error_msg AS errorMsg " +
            "FROM market_collect_job j " +
            "LEFT JOIN market_instrument mi ON mi.code = j.target_code " +
            "LEFT JOIN market_index ix ON ix.index_code = j.target_code " +
            "ORDER BY j.job_id DESC LIMIT #{offset}, #{size}")
    List<MarketJobItem> jobs(@Param("offset") int offset, @Param("size") int size);

    @Select("SELECT COUNT(*) FROM market_collect_job")
    long jobCount();

    @Select("""
            <script>
            SELECT dataset_id AS datasetId, data_type AS dataType, date_from AS dateFrom,
                   date_to AS dateTo, row_count AS rowCount, quality_status AS qualityStatus,
                   batch_id AS batchId, created_at AS createdAt
            FROM market_dataset
            <where>
              <if test="dataType != null and dataType != ''">AND data_type = #{dataType}</if>
            </where>
            ORDER BY dataset_id DESC
            LIMIT #{size}
            </script>
            """)
    List<MarketDatasetItem> datasets(@Param("dataType") String dataType, @Param("size") int size);

    @Select("SELECT index_code AS indexCode, trade_date AS tradeDate, open, high, low, close, " +
            "volume, amount, batch_id AS batchId " +
            "FROM market_index_bar WHERE index_code = #{code} AND trade_date BETWEEN #{start} AND #{end} " +
            "ORDER BY trade_date")
    List<MarketIndexBarItem> indexBars(@Param("code") String code,
                                       @Param("start") LocalDate start,
                                       @Param("end") LocalDate end);

    @Select("SELECT code, trade_date AS tradeDate, bar_time AS barTime, interval_min AS intervalMin, " +
            "open, high, low, close, volume, amount, batch_id AS batchId " +
            "FROM market_minute_bar WHERE code = #{code} AND trade_date = #{tradeDate} " +
            "AND interval_min = #{interval} ORDER BY bar_time")
    List<MarketMinuteBarItem> minuteBars(@Param("code") String code,
                                         @Param("tradeDate") LocalDate tradeDate,
                                         @Param("interval") int interval);

    @Select("SELECT MAX(trade_date) FROM market_minute_bar WHERE code = #{code} AND interval_min = #{interval}")
    LocalDate latestMinuteDate(@Param("code") String code, @Param("interval") int interval);
}
