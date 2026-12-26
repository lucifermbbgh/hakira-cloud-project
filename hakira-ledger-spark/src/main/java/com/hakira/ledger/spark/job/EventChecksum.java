package com.hakira.ledger.spark.job;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.List;

/** B0 日终 checksum：按 event_id 升序，event_id|raw_payload_hash 以换行连接，SHA-256 hex。 */
public final class EventChecksum {
    private EventChecksum() {}

    public static String compute(List<String[]> rows) {
        if (rows == null || rows.isEmpty()) return sha256Hex(new byte[0]);
        rows.sort(Comparator.comparing(a -> a[0] == null ? "" : a[0]));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) sb.append((char) 10);
            String[] r = rows.get(i);
            sb.append(r[0]).append("|").append(r[1]);
        }
        return sha256Hex(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data == null ? new byte[0] : data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
