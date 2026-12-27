package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.Supplier;

/** PHASE3-08 R2 自然键命名锁（专用连接 GET_LOCK）+ 事务模板：锁持有跨越事务提交，防“不同 requestId 同自然键”双 INSERT。 */
@Component
@RequiredArgsConstructor
public class R2WriteGuard {
    private final DataSource dataSource;
    private final PlatformTransactionManager transactionManager;

    /** 锁名：hakira:r2:mk:<kind>:<sha256(key) 前 16 hex>（≤64）。 */
    public static String lockName(String kind, String key) {
        return "hakira:r2:mk:" + kind + ":" + ResearchSupport.sha256Hex(key == null ? "" : key).substring(0, 16);
    }

    /** 持自然键锁执行事务（拿不到锁 2s 后 → CONCURRENT_CREATE_RETRY；异常回滚）。 */
    public <T> T withNaturalKeyLock(String kind, String key, Supplier<T> action) {
        String name = lockName(kind, key);
        try (Connection conn = dataSource.getConnection()) {
            boolean locked = false;
            try (PreparedStatement ps = conn.prepareStatement("SELECT GET_LOCK(?, 2)")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getInt(1) == 1) locked = true;
                }
            }
            if (!locked) throw ResearchSupport.bad("CONCURRENT_CREATE_RETRY", "命名锁超时: " + name);
            try {
                return inTransaction(action);
            } finally {
                try (PreparedStatement rel = conn.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                    rel.setString(1, name);
                    try (ResultSet ignored = rel.executeQuery()) { /* release */ }
                } catch (Exception ignore) { /* release best effort */ }
            }
        } catch (SQLException e) {
            throw ResearchSupport.bad("LOCK_FAILED", e.getMessage());
        }
    }

    public <T> T inTransaction(Supplier<T> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        return template.execute(status -> action.get());
    }
}
