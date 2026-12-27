package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Lock;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.dataset.ResearchDatasetBuildOptions;
import com.hakira.ledger.spark.dataset.ResearchDatasetBuilder;
import com.hakira.ledger.spark.dataset.ResearchDatasetComputation;
import com.hakira.ledger.spark.dataset.ResearchDatasetConstants;
import com.hakira.ledger.spark.dataset.ResearchDatasetDb;
import com.hakira.ledger.spark.dataset.ResearchDatasetRunLedger;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PHASE3-07 DatasetVersion 构建 one-shot 作业。
 * 用法：--asOf yyyy-MM-dd [--from yyyy-MM-dd] [--triggeredBy who]。
 * 退出码：0 成功/复用；1 质量或作业失败；2 参数错；3 同 asOf 命名锁冲突。
 */
public class ResearchDatasetBuildJob {
    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("INVALID_ARGUMENT: " + e.getMessage());
            code = 2;
        } catch (Throwable t) {
            System.err.println("DATASET_BUILD failed: " + t);
            t.printStackTrace(System.err);
            code = 1;
        }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        ResearchDatasetBuildOptions o = ResearchDatasetBuildOptions.parse(args);
        B3Db.Settings db = B3Db.fromEnv();
        LocalDate asOf = o.asOf();
        long startedAt = System.currentTimeMillis();
        try (B3Lock lock = new B3Lock(db, ResearchDatasetConstants.lockName(asOf))) {
            if (!lock.acquire()) {
                System.out.println("LOCK_BUSY " + lock.name());
                return 3;
            }
            LocalDateTime asOfTime = B3Time.now();
            ResearchDatasetRunLedger.AttemptContext ctx =
                    ResearchDatasetRunLedger.begin(db, asOf, asOfTime, o.triggeredBy());
            boolean terminal = false;
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("research dataset lock owner lost");
                LocalDate today = B3Time.today();

                ResearchDatasetBuilder.GuardFailure guard;
                try (Connection c = ResearchDatasetDb.connect(db)) {
                    guard = ResearchDatasetBuilder.checkGuards(c, o, today);
                }
                if (guard != null) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("engineVersion", ResearchDatasetConstants.ENGINE_VERSION);
                    m.put("asOf", B3Time.iso(asOfTime));
                    m.put("reason", guard.errorCode());
                    finishAttempt(db, ctx, ResearchDatasetConstants.STATUS_FAILED, guard.errorCode(),
                            guard.message(), null, asOfTime, B3Json.write(m));
                    terminal = true;
                    System.out.println("DATASET_BUILD_FAILED tradeDate=" + asOf + " attemptId="
                            + ctx.attemptId() + " ERROR_CODE=" + guard.errorCode()
                            + " message=" + oneLine(guard.message()));
                    return 1;
                }

                ResearchDatasetComputation comp =
                        ResearchDatasetBuilder.compute(db, o, asOfTime, today);
                long durationMs = System.currentTimeMillis() - startedAt;
                ResearchDatasetBuilder.Outcome outcome;
                try (Connection c = ResearchDatasetDb.connect(db)) {
                    c.setAutoCommit(false);
                    try {
                        if (!lock.verifyOwner()) {
                            throw new IllegalStateException("research dataset lock owner lost before write");
                        }
                        outcome = ResearchDatasetBuilder.write(c, ctx, o, comp, asOfTime, durationMs);
                        c.commit();
                    } catch (SQLException | RuntimeException e) {
                        try { c.rollback(); } catch (SQLException ignored) {}
                        throw e;
                    }
                }
                terminal = true;
                if (!outcome.reused() && "FAIL".equals(outcome.qualityStatus())) {
                    System.out.println("DATASET_BUILD_FAILED datasetVersionId=" + outcome.datasetVersionId()
                            + " reused=false qualityStatus=" + outcome.qualityStatus()
                            + " ERROR_CODE=" + ResearchDatasetConstants.ERROR_QUALITY_GATE_FAILED
                            + " attemptId=" + ctx.attemptId());
                    return 1;
                }
                System.out.println("DATASET_BUILD_OK datasetVersionId=" + outcome.datasetVersionId()
                        + " reused=" + outcome.reused() + " qualityStatus=" + outcome.qualityStatus()
                        + " checksum=" + comp.checksum() + " rowCount=" + comp.rowCount()
                        + " attemptId=" + ctx.attemptId());
                return 0;
            } catch (Throwable t) {
                if (!terminal) {
                    ResearchDatasetRunLedger.markFailed(db, ctx,
                            ResearchDatasetConstants.ERROR_SPARK_JOB_FAILED, String.valueOf(t));
                }
                System.err.println("DATASET_BUILD_FAILED tradeDate=" + asOf + " attemptId="
                        + ctx.attemptId() + " ERROR_CODE=" + ResearchDatasetConstants.ERROR_SPARK_JOB_FAILED
                        + ": " + t);
                t.printStackTrace(System.err);
                return 1;
            }
        }
    }

    private static void finishAttempt(B3Db.Settings db, ResearchDatasetRunLedger.AttemptContext ctx,
                                      String status, String errorCode, String errorMsg,
                                      String datasetVersionId, LocalDateTime cutoff,
                                      String metricsJson) throws SQLException {
        try (Connection c = ResearchDatasetDb.connect(db)) {
            c.setAutoCommit(false);
            try {
                ResearchDatasetRunLedger.finish(c, ctx, status, errorCode, errorMsg,
                        datasetVersionId, cutoff, metricsJson);
                c.commit();
            } catch (SQLException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        return s.replace('\n', ' ').replace('\r', ' ');
    }
}