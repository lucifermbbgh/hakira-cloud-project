package com.hakira.ledger.flink.testsupport;

import java.nio.file.Files;
import java.nio.file.Path;

/** 读取根目录迁移 SQL（仅用于 schema 契约静态断言，不连接数据库）。 */
public final class SchemaSql {
    private SchemaSql() {}

    public static String realtimeAlert() {
        Path[] candidates = {
                Path.of("..", "file", "phase41_realtime_alert.sql"),
                Path.of("file", "phase41_realtime_alert.sql"),
                Path.of("..", "..", "file", "phase41_realtime_alert.sql")
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                try {
                    return Files.readString(p);
                } catch (Exception e) {
                    throw new IllegalStateException("cannot read " + p, e);
                }
            }
        }
        throw new IllegalStateException("phase41_realtime_alert.sql not found from " + Path.of("").toAbsolutePath());
    }

    public static String streamPlatform() {
        Path[] candidates = {
                Path.of("..", "file", "phase40_data_stream_platform.sql"),
                Path.of("file", "phase40_data_stream_platform.sql"),
                Path.of("..", "..", "file", "phase40_data_stream_platform.sql")
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                try {
                    return Files.readString(p);
                } catch (Exception e) {
                    throw new IllegalStateException("cannot read " + p, e);
                }
            }
        }
        throw new IllegalStateException("phase40_data_stream_platform.sql not found from " + Path.of("").toAbsolutePath());
    }
}