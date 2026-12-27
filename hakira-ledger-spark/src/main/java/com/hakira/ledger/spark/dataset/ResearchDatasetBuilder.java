package com.hakira.ledger.spark.dataset;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Time;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PHASE3-07 DatasetVersion 构建：日历守卫、三组件流式 checksum、逐日覆盖、7 条质量规则、
 * 版本复用/新建、manifest/覆盖/质量/血缘落库（详设 v1.2 §4）。
 * 读取使用排序 JDBC 流（fetchSize=Integer.MIN_VALUE）逐行更新 MessageDigest：内存不随行数增长，
 * 且排序与行格式不依赖 Spark 分区合并（确定性可复算）。
 */
public final class ResearchDatasetBuilder {
    private ResearchDatasetBuilder() {}

    public record GuardFailure(String errorCode, String message) {}

    public record Outcome(String datasetVersionId, boolean reused, String qualityStatus) {}

    private record ExistingPublished(String datasetVersionId, String checksum, String checksumVersion,
                                     String engineVersion, String qualityStatus) {}

    private static final String CALENDAR_SQL =
            "SELECT trade_date, prev_trade_date, next_trade_date, is_open FROM market_calendar " +
            "WHERE trade_date BETWEEN ? AND ? ORDER BY trade_date ASC";
    private static final String DAILY_SQL =
            "SELECT b.code, b.trade_date, b.open, b.high, b.low, b.close, b.pre_close, b.volume, b.amount, " +
            "b.turnover_rate, b.trade_status FROM market_daily_bar b " +
            "JOIN market_instrument i ON i.code=b.code AND i.asset_type='STOCK' " +
            "WHERE b.trade_date BETWEEN ? AND ? ORDER BY b.code ASC, b.trade_date ASC";
    private static final String INDEX_SQL =
            "SELECT index_code, trade_date, open, high, low, close, volume, amount FROM market_index_bar " +
            "WHERE trade_date BETWEEN ? AND ? ORDER BY index_code ASC, trade_date ASC";

    /** 计算前日历/未来日守卫（失败 → attempt FAILED，不写 dataset 版本）。 */
    public static GuardFailure checkGuards(Connection c, ResearchDatasetBuildOptions o, LocalDate today)
            throws SQLException {
        if (o.asOf().isAfter(today)) {
            return new GuardFailure(ResearchDatasetConstants.ERROR_TRADE_DATE_IN_FUTURE,
                    "asOf=" + o.asOf() + " is after today=" + today);
        }
        long count = 0;
        LocalDate min = null;
        LocalDate max = null;
        Integer asOfIsOpen = null;
        Integer fromIsOpen = null;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*), MIN(trade_date), MAX(trade_date), " +
                "MAX(CASE WHEN trade_date=? THEN is_open END), " +
                "MAX(CASE WHEN trade_date=? THEN is_open END) FROM market_calendar")) {
            ps.setString(1, o.asOf().toString());
            ps.setString(2, o.from().toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    count = rs.getLong(1);
                    Date dmin = rs.getDate(2);
                    Date dmax = rs.getDate(3);
                    min = dmin == null ? null : dmin.toLocalDate();
                    max = dmax == null ? null : dmax.toLocalDate();
                    int v = rs.getInt(4);
                    asOfIsOpen = rs.wasNull() ? null : v;
                    v = rs.getInt(5);
                    fromIsOpen = rs.wasNull() ? null : v;
                }
            }
        }
        if (count == 0) {
            return new GuardFailure(ResearchDatasetConstants.ERROR_CALENDAR_NOT_COVERED,
                    "market_calendar has no coverage rows");
        }
        if (min == null || o.asOf().isBefore(min) || o.asOf().isAfter(max)) {
            return new GuardFailure(ResearchDatasetConstants.ERROR_CALENDAR_NOT_COVERED,
                    "asOf=" + o.asOf() + " outside market_calendar coverage [" + min + ", " + max + "]");
        }
        if (asOfIsOpen == null || asOfIsOpen != 1) {
            return new GuardFailure(ResearchDatasetConstants.ERROR_AS_OF_NOT_TRADING_DAY,
                    "is_open<>1 for asOf=" + o.asOf());
        }
        if (o.from().isBefore(min) || o.from().isAfter(max) || fromIsOpen == null || fromIsOpen != 1) {
            return new GuardFailure(ResearchDatasetConstants.ERROR_CALENDAR_NOT_COVERED,
                    "from=" + o.from() + " is not an open day / outside market_calendar coverage");
        }
        return null;
    }

    /** 只读计算：读三张行情表（排序流）并产出 manifest/checksum/coverage/quality。 */
    public static ResearchDatasetComputation compute(B3Db.Settings db, ResearchDatasetBuildOptions o,
                                                     LocalDateTime asOfTime, LocalDate buildDay) throws Exception {
        LocalDate from = o.from();
        LocalDate to = o.asOf();

        try (Connection c = ResearchDatasetDb.connect(db)) {
            c.setAutoCommit(true);

            int referenceCodeCount = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*) FROM market_instrument WHERE asset_type='STOCK'");
                 ResultSet rs = ps.executeQuery()) {
                if (rs.next()) referenceCodeCount = rs.getInt(1);
            }

            // --- MARKET_CALENDAR ---
            ResearchDatasetChecksum.ComponentHasher calendarHasher =
                    ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_CALENDAR, from, to);
            List<ResearchDatasetRows.CalendarRow> calendarRows = new ArrayList<>();
            Set<LocalDate> openDaysSet = new HashSet<>();
            List<LocalDate> openDays = new ArrayList<>();
            try (PreparedStatement ps = streaming(c, CALENDAR_SQL)) {
                ps.setString(1, from.toString());
                ps.setString(2, to.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ResearchDatasetRows.CalendarRow r = new ResearchDatasetRows.CalendarRow(
                                localDate(rs.getDate(1)), localDate(rs.getDate(2)), localDate(rs.getDate(3)),
                                nullableInt(rs, 4));
                        calendarRows.add(r);
                        calendarHasher.addCalendar(r);
                        if (r.isOpen() != null && r.isOpen() == 1 && r.tradeDate() != null) {
                            openDaysSet.add(r.tradeDate());
                            openDays.add(r.tradeDate());
                        }
                    }
                }
            }

            // --- MARKET_DAILY_BAR (STOCK) ---
            ResearchDatasetChecksum.ComponentHasher dailyHasher =
                    ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_DAILY_BAR, from, to);
            Map<LocalDate, Long> dailyRowCounts = new HashMap<>();
            Map<LocalDate, Integer> dailyInvalidCounts = new HashMap<>();
            Map<LocalDate, BitSet> dayCodeBits = new HashMap<>();
            Map<String, Integer> codeIndex = new HashMap<>();
            long dailyRowCount = 0;
            long barDatesNotOpen = 0;
            long invalidFieldCount = 0;
            try (PreparedStatement ps = streaming(c, DAILY_SQL)) {
                ps.setString(1, from.toString());
                ps.setString(2, to.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ResearchDatasetRows.DailyBarRow r = new ResearchDatasetRows.DailyBarRow(
                                rs.getString(1), localDate(rs.getDate(2)), rs.getBigDecimal(3),
                                rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                                rs.getBigDecimal(7), nullableLong(rs, 8), rs.getBigDecimal(9),
                                rs.getBigDecimal(10), rs.getString(11));
                        dailyHasher.addDailyBar(r);
                        dailyRowCount++;
                        LocalDate d = r.tradeDate();
                        dailyRowCounts.merge(d, 1L, Long::sum);
                        if (!openDaysSet.contains(d)) barDatesNotOpen++;
                        if (!ResearchDatasetQualityRules.isValidField(r)) {
                            invalidFieldCount++;
                            dailyInvalidCounts.merge(d, 1, Integer::sum);
                        }
                        if (r.code() != null) {
                            Integer idx = codeIndex.get(r.code());
                            if (idx == null) {
                                idx = codeIndex.size();
                                codeIndex.put(r.code(), idx);
                            }
                            dayCodeBits.computeIfAbsent(d, k -> new BitSet()).set(idx);
                        }
                    }
                }
            }
            Map<LocalDate, Integer> dailyCodeCounts = new HashMap<>();
            for (Map.Entry<LocalDate, BitSet> e : dayCodeBits.entrySet()) {
                dailyCodeCounts.put(e.getKey(), e.getValue().cardinality());
            }

            // --- MARKET_INDEX_BAR ---
            ResearchDatasetChecksum.ComponentHasher indexHasher =
                    ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_INDEX_BAR, from, to);
            Map<String, ResearchDatasetCoverage.IndexCoverage> indexCoverage = new HashMap<>();
            long indexRowCount = 0;
            try (PreparedStatement ps = streaming(c, INDEX_SQL)) {
                ps.setString(1, from.toString());
                ps.setString(2, to.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ResearchDatasetRows.IndexBarRow r = new ResearchDatasetRows.IndexBarRow(
                                rs.getString(1), localDate(rs.getDate(2)), rs.getBigDecimal(3),
                                rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                                nullableLong(rs, 7), rs.getBigDecimal(8));
                        indexHasher.addIndexBar(r);
                        indexRowCount++;
                        ResearchDatasetCoverage.IndexCoverage old = indexCoverage.get(r.indexCode());
                        if (old == null) {
                            indexCoverage.put(r.indexCode(), new ResearchDatasetCoverage.IndexCoverage(
                                    r.indexCode(), 1, r.tradeDate(), r.tradeDate()));
                        } else {
                            indexCoverage.put(r.indexCode(), new ResearchDatasetCoverage.IndexCoverage(
                                    r.indexCode(), old.rowCount() + 1, old.firstDate(), r.tradeDate()));
                        }
                    }
                }
            }

            List<ResearchDatasetChecksum.ComponentHash> hashes = List.of(
                    new ResearchDatasetChecksum.ComponentHash(ResearchDatasetConstants.TYPE_DAILY_BAR,
                            dailyRowCount, dailyHasher.hex()),
                    new ResearchDatasetChecksum.ComponentHash(ResearchDatasetConstants.TYPE_CALENDAR,
                            calendarRows.size(), calendarHasher.hex()),
                    new ResearchDatasetChecksum.ComponentHash(ResearchDatasetConstants.TYPE_INDEX_BAR,
                            indexRowCount, indexHasher.hex()));

            ResearchDatasetCoverage.Result coverage = ResearchDatasetCoverage.compute(openDays,
                    dailyRowCounts, dailyCodeCounts, dailyInvalidCounts, referenceCodeCount, indexCoverage);

            // 将要写入的 manifest 形状（质量状态稍后填充）；RESEARCH_COMPONENT_COUNT_MATCH 对拍于此。
            Map<String, ResearchDatasetComputation.ComponentManifest> preliminary = new LinkedHashMap<>();
            for (ResearchDatasetChecksum.ComponentHash h : hashes) {
                Long distinct = switch (h.componentType()) {
                    case ResearchDatasetConstants.TYPE_DAILY_BAR -> (long) codeIndex.size();
                    case ResearchDatasetConstants.TYPE_INDEX_BAR -> (long) indexCoverage.size();
                    default -> null;
                };
                preliminary.put(h.componentType(), new ResearchDatasetComputation.ComponentManifest(
                        h.componentType(), h.rowCount(), distinct, h.checksum(), "PASS"));
            }
            int componentMismatches = 0;
            for (ResearchDatasetChecksum.ComponentHash h : hashes) {
                ResearchDatasetComputation.ComponentManifest m = preliminary.get(h.componentType());
                if (m == null || m.rowCount() != h.rowCount()
                        || !java.util.Objects.equals(m.checksum(), h.checksum())) componentMismatches++;
            }
            if (preliminary.size() != 3) componentMismatches++;
            Integer asOfIsOpen = openDaysSet.contains(to) ? 1 : 0;
            ResearchDatasetQualityRules.Facts facts = new ResearchDatasetQualityRules.Facts(
                    to, from, to, buildDay, asOfIsOpen, calendarRows.size(), openDays.size(),
                    dailyRowCount, barDatesNotOpen, invalidFieldCount, coverage.daysWithoutStockBar(),
                    coverage.warnDayCount(), componentMismatches);
            List<ResearchDatasetQualityRules.RuleResult> rules = ResearchDatasetQualityRules.evaluate(facts);
            String overall = ResearchDatasetQualityRules.overall(rules);

            List<ResearchDatasetComputation.ComponentManifest> manifest = new ArrayList<>();
            for (ResearchDatasetChecksum.ComponentHash h : hashes) {
                ResearchDatasetComputation.ComponentManifest m = preliminary.get(h.componentType());
                manifest.add(new ResearchDatasetComputation.ComponentManifest(h.componentType(),
                        m.rowCount(), m.distinctCodeCount(), m.checksum(),
                        ResearchDatasetQualityRules.componentQuality(h.componentType(), rules)));
            }

            long totalRows = dailyRowCount + calendarRows.size() + indexRowCount;
            String checksum = ResearchDatasetChecksum.overallChecksum(to, from, to, hashes);

            Map<String, Object> sourceRefs = new LinkedHashMap<>();
            sourceRefs.put("datasetCode", ResearchDatasetConstants.DATASET_CODE);
            sourceRefs.put("scope", ResearchDatasetConstants.DATASET_SCOPE);
            sourceRefs.put("asOfDate", to.toString());
            sourceRefs.put("dateFrom", from.toString());
            sourceRefs.put("dateTo", to.toString());
            sourceRefs.put("checksumVersion", ResearchDatasetConstants.CHECKSUM_VERSION);
            sourceRefs.put("componentTypes", List.of(ResearchDatasetConstants.TYPE_DAILY_BAR,
                    ResearchDatasetConstants.TYPE_CALENDAR, ResearchDatasetConstants.TYPE_INDEX_BAR));
            sourceRefs.put("sourceBasis", ResearchDatasetConstants.SOURCE_BASIS);
            sourceRefs.put("sourceNote", ResearchDatasetConstants.SOURCE_NOTE);
            sourceRefs.put("tables", List.of("market_daily_bar", "market_calendar", "market_index_bar"));
            Map<String, Object> filters = new LinkedHashMap<>();
            filters.put("assetType", "STOCK");
            sourceRefs.put("filters", filters);
            sourceRefs.put("engineVersion", ResearchDatasetConstants.ENGINE_VERSION);

            return new ResearchDatasetComputation(manifest, totalRows, checksum, rules, overall,
                    coverage.days(), coverage.summary(), sourceRefs);
        }
    }

    /**
     * 在调用方事务内写结果：先按复用条件判定；reuse 时零写入（只 finish attempt/run header）；
     * 否则分配 version_no、写 dataset_version/component/coverage/quality/lineage 并写终态。
     */
    public static Outcome write(Connection c, ResearchDatasetRunLedger.AttemptContext ctx,
                                ResearchDatasetBuildOptions o, ResearchDatasetComputation comp,
                                LocalDateTime asOfTime, long durationMs) throws SQLException {
        ExistingPublished existing = loadExistingPublished(c, o);
        boolean reuse = existing != null
                && comp.checksum().equals(existing.checksum())
                && ResearchDatasetConstants.CHECKSUM_VERSION.equals(existing.checksumVersion())
                && ResearchDatasetConstants.ENGINE_VERSION.equals(existing.engineVersion());
        if (reuse) {
            String metrics = metricsJson(o, comp, true, existing.datasetVersionId(),
                    existing.qualityStatus(), existing.datasetVersionId(), asOfTime, durationMs);
            ResearchDatasetRunLedger.finish(c, ctx, ResearchDatasetConstants.STATUS_SUCCESS,
                    null, null, existing.datasetVersionId(), asOfTime, metrics);
            return new Outcome(existing.datasetVersionId(), true, existing.qualityStatus());
        }

        int nextVersion = 1;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(MAX(version_no),0)+1 FROM quant_dataset_version WHERE dataset_code=? AND as_of_date=?")) {
            ps.setString(1, ResearchDatasetConstants.DATASET_CODE);
            ps.setString(2, o.asOf().toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) nextVersion = rs.getInt(1);
            }
        }
        String datasetVersionId = ResearchDatasetConstants.datasetVersionId(o.asOf(), nextVersion);
        String supersedes = existing == null ? null : existing.datasetVersionId();
        boolean failed = ResearchDatasetQualityRules.FAIL.equals(comp.qualityStatus());
        String datasetStatus = failed ? "FAILED" : "PUBLISHED";
        String runId = ctx.runId();

        insertDatasetVersion(c, datasetVersionId, o, comp, asOfTime, nextVersion, datasetStatus,
                supersedes, runId);
        insertComponents(c, datasetVersionId, o, comp);
        insertCoverage(c, datasetVersionId, comp);
        upsertQuality(c, datasetVersionId, o.asOf(), asOfTime, runId, comp);
        insertLineage(c, datasetVersionId, o, runId);

        String attemptStatus = failed ? ResearchDatasetConstants.STATUS_FAILED
                : ResearchDatasetConstants.STATUS_SUCCESS;
        String errorCode = failed ? ResearchDatasetConstants.ERROR_QUALITY_GATE_FAILED : null;
        String errorMsg = failed ? "quality overall FAIL (see data_quality_result)" : null;
        String metrics = metricsJson(o, comp, false, datasetVersionId, comp.qualityStatus(),
                null, asOfTime, durationMs);
        ResearchDatasetRunLedger.finish(c, ctx, attemptStatus, errorCode, errorMsg,
                datasetVersionId, asOfTime, metrics);
        return new Outcome(datasetVersionId, false, comp.qualityStatus());
    }

    private static ExistingPublished loadExistingPublished(Connection c, ResearchDatasetBuildOptions o)
            throws SQLException {
        String sql = "SELECT dataset_version_id, checksum, checksum_version, engine_version, quality_status " +
                "FROM quant_dataset_version WHERE dataset_code=? AND as_of_date=? AND date_from=? AND date_to=? " +
                "AND status='PUBLISHED' ORDER BY created_at DESC, dataset_version_id DESC LIMIT 1";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ResearchDatasetConstants.DATASET_CODE);
            ps.setString(2, o.asOf().toString());
            ps.setString(3, o.from().toString());
            ps.setString(4, o.asOf().toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new ExistingPublished(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5));
            }
        }
    }

    private static void insertDatasetVersion(Connection c, String datasetVersionId,
                                             ResearchDatasetBuildOptions o,
                                             ResearchDatasetComputation comp, LocalDateTime asOfTime,
                                             int versionNo, String status, String supersedes,
                                             String runId) throws SQLException {
        String sql = "INSERT INTO quant_dataset_version(dataset_version_id,dataset_code,version_no,scope," +
                "as_of_date,as_of_time,date_from,date_to,row_count,checksum,checksum_version,quality_status," +
                "status,source,source_refs_json,coverage_summary_json,supersedes_dataset_version_id,run_id," +
                "engine_version,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, datasetVersionId);
            ps.setString(2, ResearchDatasetConstants.DATASET_CODE);
            ps.setInt(3, versionNo);
            ps.setString(4, ResearchDatasetConstants.DATASET_SCOPE);
            ps.setString(5, o.asOf().toString());
            ps.setString(6, B3Time.db(asOfTime));
            ps.setString(7, o.from().toString());
            ps.setString(8, o.asOf().toString());
            ps.setLong(9, comp.rowCount());
            ps.setString(10, comp.checksum());
            ps.setString(11, ResearchDatasetConstants.CHECKSUM_VERSION);
            ps.setString(12, comp.qualityStatus());
            ps.setString(13, status);
            ps.setString(14, ResearchDatasetConstants.SOURCE);
            ps.setString(15, B3Json.write(comp.sourceRefs()));
            ps.setString(16, B3Json.write(comp.coverageSummary()));
            ps.setString(17, supersedes);
            ps.setString(18, runId);
            ps.setString(19, ResearchDatasetConstants.ENGINE_VERSION);
            ps.setString(20, o.triggeredBy());
            ps.executeUpdate();
        }
    }

    private static void insertComponents(Connection c, String datasetVersionId,
                                         ResearchDatasetBuildOptions o,
                                         ResearchDatasetComputation comp) throws SQLException {
        String sql = "INSERT INTO quant_dataset_component(dataset_version_id,component_type,source_table," +
                "date_from,date_to,row_count,distinct_code_count,checksum,checksum_version,quality_status," +
                "detail_json) VALUES(?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (ResearchDatasetComputation.ComponentManifest m : comp.components()) {
                ps.setString(1, datasetVersionId);
                ps.setString(2, m.componentType());
                ps.setString(3, ResearchDatasetConstants.sourceTable(m.componentType()));
                ps.setString(4, o.from().toString());
                ps.setString(5, o.asOf().toString());
                ps.setLong(6, m.rowCount());
                if (m.distinctCodeCount() == null) ps.setNull(7, Types.BIGINT);
                else ps.setLong(7, m.distinctCodeCount());
                ps.setString(8, m.checksum());
                ps.setString(9, ResearchDatasetConstants.COMPONENT_CHECKSUM_VERSION);
                ps.setString(10, m.qualityStatus());
                ps.setNull(11, Types.VARCHAR);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void insertCoverage(Connection c, String datasetVersionId,
                                       ResearchDatasetComputation comp) throws SQLException {
        if (comp.coverage().isEmpty()) return;
        String sql = "INSERT INTO quant_dataset_coverage_daily(dataset_version_id,coverage_key,trade_date," +
                "row_count,code_count,reference_code_count,coverage_ratio,invalid_row_count,status,detail_json) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (ResearchDatasetCoverage.DailyCoverage d : comp.coverage()) {
                ps.setString(1, datasetVersionId);
                ps.setString(2, ResearchDatasetConstants.COVERAGE_KEY);
                ps.setString(3, d.tradeDate().toString());
                ps.setLong(4, d.rowCount());
                ps.setInt(5, d.codeCount());
                if (d.referenceCodeCount() == null) ps.setNull(6, Types.INTEGER);
                else ps.setInt(6, d.referenceCodeCount());
                if (d.coverageRatio() == null) ps.setNull(7, Types.DECIMAL);
                else ps.setBigDecimal(7, d.coverageRatio());
                ps.setInt(8, d.invalidRowCount());
                ps.setString(9, d.status());
                ps.setString(10, B3Json.write(d.detail()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void upsertQuality(Connection c, String datasetVersionId, LocalDate asOf,
                                      LocalDateTime asOfTime, String runId,
                                      ResearchDatasetComputation comp) throws SQLException {
        String sql = "INSERT INTO data_quality_result(scope,dataset,target_date,rule_code,severity,status," +
                "checked_count,failed_count,detail,run_id,as_of) VALUES('BATCH',?,?,?,?,?,?,?,?,?,?) " +
                "ON DUPLICATE KEY UPDATE severity=VALUES(severity),status=VALUES(status)," +
                "checked_count=VALUES(checked_count),failed_count=VALUES(failed_count),detail=VALUES(detail)," +
                "as_of=VALUES(as_of)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (ResearchDatasetQualityRules.RuleResult r : comp.rules()) {
                ps.setString(1, datasetVersionId);
                ps.setString(2, asOf.toString());
                ps.setString(3, r.ruleCode());
                ps.setString(4, r.severity());
                ps.setString(5, r.status());
                ps.setLong(6, r.checkedCount());
                ps.setLong(7, r.failedCount());
                ps.setString(8, ResearchDatasetRunLedger.trunc(r.detail(), 1000));
                ps.setString(9, runId);
                ps.setString(10, B3Time.db(asOfTime));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void insertLineage(Connection c, String datasetVersionId,
                                      ResearchDatasetBuildOptions o, String runId) throws SQLException {
        String sql = "INSERT IGNORE INTO data_lineage(target_type,target_id,source_type,source_id," +
                "relation,job_code,run_id) VALUES(?,?,?,?,?,?,?)";
        String range = o.from() + ".." + o.asOf();
        String[] sourceTypes = {ResearchDatasetConstants.TYPE_DAILY_BAR,
                ResearchDatasetConstants.TYPE_CALENDAR, ResearchDatasetConstants.TYPE_INDEX_BAR};
        String job = ResearchDatasetConstants.JOB_CODE;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            addLineage(ps, datasetVersionId, "RUN", runId, "DERIVED_FROM", job, runId);
            for (String st : sourceTypes) {
                addLineage(ps, datasetVersionId, st, range, "AGGREGATES", job, runId);
            }
            ps.executeBatch();
        }
    }

    private static void addLineage(PreparedStatement ps, String datasetVersionId, String sourceType,
                                   String sourceId, String relation, String jobCode, String runId)
            throws SQLException {
        ps.setString(1, "DATASET_VERSION");
        ps.setString(2, datasetVersionId);
        ps.setString(3, sourceType);
        ps.setString(4, sourceId);
        ps.setString(5, relation);
        ps.setString(6, jobCode);
        ps.setString(7, runId);
        ps.addBatch();
    }

    static String metricsJson(ResearchDatasetBuildOptions o, ResearchDatasetComputation comp,
                              boolean reused, String datasetVersionId, String qualityStatus,
                              String reusedFromId, LocalDateTime asOfTime, long durationMs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("datasetVersionId", datasetVersionId);
        m.put("checksum", comp.checksum());
        m.put("checksumVersion", ResearchDatasetConstants.CHECKSUM_VERSION);
        m.put("rowCount", comp.rowCount());
        m.put("componentCount", comp.components().size());
        List<Map<String, Object>> components = new ArrayList<>();
        for (ResearchDatasetComputation.ComponentManifest c : comp.components()) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("type", c.componentType());
            cm.put("rowCount", c.rowCount());
            cm.put("checksum", c.checksum());
            cm.put("distinctCodeCount", c.distinctCodeCount());
            cm.put("qualityStatus", c.qualityStatus());
            components.add(cm);
        }
        m.put("components", components);
        Map<String, Object> coverage = new LinkedHashMap<>();
        coverage.put("tradeDayCount", number(comp.coverageSummary().get("tradeDayCount")));
        coverage.put("daysWithoutStockBar", number(comp.coverageSummary().get("daysWithoutStockBar")));
        coverage.put("warnDayCount", number(comp.coverageSummary().get("warnDayCount")));
        m.put("coverage", coverage);
        Map<String, Object> quality = new LinkedHashMap<>();
        quality.put("overall", comp.qualityStatus());
        List<Map<String, Object>> rules = new ArrayList<>();
        for (ResearchDatasetQualityRules.RuleResult r : comp.rules()) {
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("ruleCode", r.ruleCode());
            rm.put("severity", r.severity());
            rm.put("status", r.status());
            rm.put("checkedCount", r.checkedCount());
            rm.put("failedCount", r.failedCount());
            rules.add(rm);
        }
        quality.put("rules", rules);
        m.put("quality", quality);
        m.put("reused", reused);
        m.put("qualityStatus", qualityStatus);
        if (reused && reusedFromId != null) m.put("reusedFromDatasetVersionId", reusedFromId);
        m.put("engineVersion", ResearchDatasetConstants.ENGINE_VERSION);
        m.put("asOf", B3Time.iso(asOfTime));
        m.put("dateFrom", o.from().toString());
        m.put("dateTo", o.asOf().toString());
        m.put("durationMs", durationMs);
        return B3Json.write(m);
    }

    private static Object number(Object v) {
        return v == null ? 0 : v;
    }

    private static PreparedStatement streaming(Connection c, String sql) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
        ps.setFetchSize(Integer.MIN_VALUE);
        return ps;
    }

    private static LocalDate localDate(Date d) {
        return d == null ? null : d.toLocalDate();
    }

    private static Integer nullableInt(ResultSet rs, int col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Long nullableLong(ResultSet rs, int col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }
}