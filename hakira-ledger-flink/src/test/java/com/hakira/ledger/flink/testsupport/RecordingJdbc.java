package com.hakira.ledger.flink.testsupport;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * 测试用 JDBC 驱动（无 Docker/MySQL）：记录每次 executeUpdate/executeQuery 的 SQL 与绑定参数，
 * 并允许用例按 SQL 编排返回或抛错。仅用于单元测试，不进入生产包。
 */
public final class RecordingJdbc implements Driver {
    private static final String PREFIX = "jdbc:hakira-recording:";
    private static final Map<String, State> STATES = new ConcurrentHashMap<>();
    private static boolean registered;

    private RecordingJdbc() {}

    public static State install() {
        synchronized (RecordingJdbc.class) {
            if (!registered) {
                try {
                    DriverManager.registerDriver(new RecordingJdbc());
                } catch (SQLException e) {
                    throw new IllegalStateException("cannot register recording jdbc driver", e);
                }
                registered = true;
            }
        }
        State st = new State(PREFIX + UUID.randomUUID());
        STATES.put(st.url, st);
        return st;
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        State st = url == null ? null : STATES.get(url);
        return st == null ? null : st.newConnection();
    }

    @Override
    public boolean acceptsURL(String url) {
        return url != null && url.startsWith(PREFIX);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
        return new DriverPropertyInfo[0];
    }

    @Override public int getMajorVersion() { return 1; }
    @Override public int getMinorVersion() { return 0; }
    @Override public boolean jdbcCompliant() { return false; }
    @Override public Logger getParentLogger() { return Logger.getGlobal(); }

    /** 一次测试内的假数据库：记录调用并按 handler 返回。 */
    public static final class State implements AutoCloseable {
        public final String url;
        private final List<Call> calls = new ArrayList<>();
        private volatile Handler handler = call -> Reply.update(1);
        public volatile int commitCount = 0;
        public volatile int rollbackCount = 0;

        State(String url) { this.url = url; }

        public void respond(Handler handler) { this.handler = handler; }

        public List<Call> calls() { return new ArrayList<>(calls); }

        public List<Call> callsContaining(String fragment) {
            List<Call> out = new ArrayList<>();
            for (Call c : calls) if (c.sql.contains(fragment)) out.add(c);
            return out;
        }

        public int countContaining(String fragment) { return callsContaining(fragment).size(); }

        public Call onlyCallContaining(String fragment) {
            List<Call> matches = callsContaining(fragment);
            if (matches.size() != 1) {
                throw new AssertionError("expected exactly 1 call containing [" + fragment + "] but got "
                        + matches.size() + " calls: " + calls);
            }
            return matches.get(0);
        }

        Call execute(String sql, List<Object> bound, boolean query) {
            Call c = new Call(sql, new ArrayList<>(bound), query);
            calls.add(c);
            return c;
        }

        private Connection newConnection() {
            return (Connection) Proxy.newProxyInstance(RecordingJdbc.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, new ConnectionHandler(this));
        }

        @Override
        public void close() { STATES.remove(url); }
    }

    @FunctionalInterface
    public interface Handler { Reply handle(Call call) throws SQLException; }

    /** 一次执行的 SQL 快照 + 绑定参数（List 下标 0 对应 JDBC 参数 1）。 */
    public static final class Call {
        public final String sql;
        public final List<Object> args;
        public final boolean query;

        Call(String sql, List<Object> args, boolean query) {
            this.sql = sql;
            this.args = args;
            this.query = query;
        }

        public Object arg(int oneBased) { return args.get(oneBased - 1); }

        public String oneLineSql() { return sql.replaceAll("\\s+", " ").trim(); }

        @Override
        public String toString() {
            return (query ? "QUERY " : "UPDATE ") + oneLineSql() + " args=" + args;
        }
    }

    /** handler 的返回值：更新行数或查询结果行（每行按列下标顺序）。 */
    public static final class Reply {
        final int updateCount;
        final List<List<Object>> rows;

        private Reply(int updateCount, List<List<Object>> rows) {
            this.updateCount = updateCount;
            this.rows = rows;
        }

        public static Reply update(int count) { return new Reply(count, List.of()); }

        public static Reply rows(Object[]... rows) {
            List<List<Object>> out = new ArrayList<>();
            for (Object[] r : rows) out.add(new ArrayList<>(Arrays.asList(r)));
            return new Reply(0, out);
        }
    }

    private static final class ConnectionHandler implements InvocationHandler {
        private final State state;

        ConnectionHandler(State state) { this.state = state; }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            switch (name) {
                case "prepareStatement":
                    return newPreparedStatement(state, (String) args[0]);
                case "getAutoCommit": return true;
                case "isClosed": return false;
                case "isValid": return true;
                case "unwrap": return proxy;
                case "isWrapperFor": return false;
                case "toString": return "RecordingConnection(" + state.url + ")";
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "commit": state.commitCount++; return null;
                case "rollback": state.rollbackCount++; return null;
                case "setAutoCommit":
                case "close":
                case "setReadOnly":
                case "setTransactionIsolation":
                case "clearWarnings":
                case "abort":
                    return null;
                default:
                    return defaultReturn(method.getReturnType());
            }
        }
    }

    private static Object newPreparedStatement(State state, String sql) {
        List<Object> bound = new ArrayList<>();
        InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            if (name.startsWith("set") && args != null && args.length == 2 && args[0] instanceof Integer) {
                int idx = (Integer) args[0];
                while (bound.size() < idx) bound.add(null);
                bound.set(idx - 1, "setNull".equals(name) ? null : args[1]);
                return null;
            }
            switch (name) {
                case "executeUpdate": {
                    Call call = state.execute(sql, bound, false);
                    return state.handler.handle(call).updateCount;
                }
                case "executeQuery": {
                    Call call = state.execute(sql, bound, true);
                    Reply reply = state.handler.handle(call);
                    return newResultSet(reply.rows);
                }
                case "execute": {
                    Call call = state.execute(sql, bound, false);
                    return state.handler.handle(call).updateCount > 0;
                }
                case "clearParameters": bound.clear(); return null;
                case "close": return null;
                case "isClosed": return false;
                case "getUpdateCount": return -1;
                case "getMoreResults": return false;
                case "toString": return "RecordingPreparedStatement(" + sql + ")";
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                default: return defaultReturn(method.getReturnType());
            }
        };
        return Proxy.newProxyInstance(RecordingJdbc.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, handler);
    }

    private static ResultSet newResultSet(List<List<Object>> rows) {
        int[] cursor = {-1};
        InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            switch (name) {
                case "next":
                    cursor[0]++;
                    return cursor[0] < rows.size();
                case "close": return null;
                case "isClosed": return false;
                case "wasNull": return false;
                case "getRow": return cursor[0] + 1;
                case "getString": {
                    Object v = valueAt(rows, cursor, args);
                    return v == null ? null : String.valueOf(v);
                }
                case "getInt": {
                    Object v = valueAt(rows, cursor, args);
                    return v == null ? 0 : ((Number) v).intValue();
                }
                case "getLong": {
                    Object v = valueAt(rows, cursor, args);
                    return v == null ? 0L : ((Number) v).longValue();
                }
                case "getBigDecimal": {
                    Object v = valueAt(rows, cursor, args);
                    if (v == null) return null;
                    if (v instanceof BigDecimal) return v;
                    if (v instanceof Number) return new BigDecimal(v.toString());
                    return new BigDecimal(String.valueOf(v).trim());
                }
                case "getBoolean": {
                    Object v = valueAt(rows, cursor, args);
                    if (v == null) return false;
                    return v instanceof Boolean ? (Boolean) v : ((Number) v).intValue() != 0;
                }
                case "getObject": return valueAt(rows, cursor, args);
                case "toString": return "RecordingResultSet(" + rows + ")";
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                default: return defaultReturn(method.getReturnType());
            }
        };
        return (ResultSet) Proxy.newProxyInstance(RecordingJdbc.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, handler);
    }

    private static Object valueAt(List<List<Object>> rows, int[] cursor, Object[] args) {
        if (cursor[0] < 0 || cursor[0] >= rows.size()) {
            throw new IllegalStateException("ResultSet is not positioned on a row");
        }
        List<Object> row = rows.get(cursor[0]);
        Object key = args == null || args.length == 0 ? null : args[0];
        if (key instanceof Integer) {
            int i = (Integer) key;
            return i >= 1 && i <= row.size() ? row.get(i - 1) : null;
        }
        throw new UnsupportedOperationException("Recording ResultSet supports column indexes only: " + key);
    }

    private static Object defaultReturn(Class<?> type) {
        if (type == void.class || !type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        return null;
    }
}
