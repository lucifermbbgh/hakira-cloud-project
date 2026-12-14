package com.hakira.common.context;

/**
 * 当前操作人上下文（由各服务的 X-User-Name 过滤器写入，审计日志读取）
 *
 * @author hakiraKafka
 */
public final class UserContext {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(String user) {
        CURRENT.set(user);
    }

    public static String get() {
        return CURRENT.get();
    }

    public static String getOrDefault(String defaultValue) {
        String user = CURRENT.get();
        return (user == null || user.isEmpty()) ? defaultValue : user;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
