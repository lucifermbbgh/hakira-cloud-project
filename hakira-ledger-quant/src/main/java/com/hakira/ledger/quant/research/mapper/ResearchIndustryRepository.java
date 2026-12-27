package com.hakira.ledger.quant.research.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-07 时点行业快照读仓储（只读；导入由 research-ops/industry-import 负责）。 */
@Repository
@RequiredArgsConstructor
public class ResearchIndustryRepository {
    private final JdbcTemplate jdbcTemplate;

    private static final String COLS = "snapshot_id, standard_code, standard_name, standard_version, as_of_date, " +
            "authority, is_official, is_poc, source_name, source_url, source_file_hash, license_ref, license_note, " +
            "captured_at, node_count, root_count, member_count, max_depth, checksum, checksum_version, status, note, created_by, created_at";
    private static final String ORDER = " ORDER BY as_of_date DESC, " +
            "FIELD(authority,'MANUAL_SEED','PUBLIC_POC','LICENSED_OFFICIAL') DESC, created_at DESC, snapshot_id DESC ";

    public List<Map<String, Object>> listSnapshots(String standardCode, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM quant_industry_snapshot WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (standardCode != null && !standardCode.isBlank()) { sql.append(" AND standard_code=?"); args.add(standardCode.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); args.add(status.trim()); }
        sql.append(ORDER).append("LIMIT ? OFFSET ?");
        args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countSnapshots(String standardCode, String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_industry_snapshot WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (standardCode != null && !standardCode.isBlank()) { sql.append(" AND standard_code=?"); args.add(standardCode.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); args.add(status.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public Map<String, Object> snapshotById(String snapshotId) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + COLS + " FROM quant_industry_snapshot WHERE snapshot_id=?", snapshotId);
        return l.isEmpty() ? null : l.get(0);
    }

    /** asOf 非空：as_of_date <= asOf 的最近生效快照；asOf 空：最新快照（解析顺序一致）。 */
    public Map<String, Object> resolveSnapshot(String standardCode, LocalDate asOf) {
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM quant_industry_snapshot WHERE standard_code=? AND status='PUBLISHED'");
        List<Object> args = new ArrayList<>(); args.add(standardCode);
        if (asOf != null) { sql.append(" AND as_of_date<=?"); args.add(java.sql.Date.valueOf(asOf)); }
        sql.append(ORDER).append("LIMIT 1");
        List<Map<String, Object>> l = jdbcTemplate.queryForList(sql.toString(), args.toArray());
        return l.isEmpty() ? null : l.get(0);
    }

    public List<Map<String, Object>> distinctSnapshotStandards() {
        return jdbcTemplate.queryForList("SELECT DISTINCT standard_code, standard_name, standard_version FROM quant_industry_snapshot WHERE status='PUBLISHED' ORDER BY standard_code");
    }

    public List<Map<String, Object>> legacyStandards() {
        return jdbcTemplate.queryForList("SELECT standard_code, standard_name, version AS standard_version FROM quant_industry_standard ORDER BY standard_code");
    }

    public List<Map<String, Object>> nodes(String snapshotId) {
        return jdbcTemplate.queryForList("SELECT industry_code, industry_name, level, parent_code FROM quant_industry_snapshot_node WHERE snapshot_id=? ORDER BY industry_code", snapshotId);
    }

    public List<Map<String, Object>> memberCounts(String snapshotId) {
        return jdbcTemplate.queryForList("SELECT industry_code, COUNT(*) AS cnt FROM quant_industry_snapshot_member WHERE snapshot_id=? GROUP BY industry_code", snapshotId);
    }

    public List<Map<String, Object>> members(String snapshotId, List<String> industryCodes) {
        if (industryCodes == null || industryCodes.isEmpty()) return List.of();
        StringBuilder sql = new StringBuilder("SELECT m.code, i.name, m.industry_code FROM quant_industry_snapshot_member m " +
                "LEFT JOIN market_instrument i ON i.code=m.code WHERE m.snapshot_id=? AND m.industry_code IN (");
        List<Object> args = new ArrayList<>(); args.add(snapshotId);
        for (int i = 0; i < industryCodes.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); args.add(industryCodes.get(i)); }
        sql.append(") ORDER BY m.code");
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countMembers(String snapshotId) {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM quant_industry_snapshot_member WHERE snapshot_id=?", Long.class, snapshotId);
        return n == null ? 0L : n;
    }
}