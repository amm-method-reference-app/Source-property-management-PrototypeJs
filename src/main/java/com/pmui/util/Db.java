package com.pmui.util;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * JDBC access to the persistent HSQLDB file database. All statements are parameterized.
 * Inside {@link #tx(Unit)} every call shares one thread-bound connection (commit/rollback at the boundary).
 */
public final class Db {
    private static String url;
    private static BlockingQueue<Connection> pool;
    private static final ThreadLocal<Connection> CURRENT = new ThreadLocal<Connection>();

    private Db() {
    }

    /** Unit of work executed inside a transaction. */
    public interface Unit<T> {
        T run() throws Exception;
    }

    public static synchronized void init(String jdbcUrl, int poolSize) throws SQLException {
        try {
            Class.forName("org.hsqldb.jdbc.JDBCDriver");
        } catch (ClassNotFoundException e) {
            throw new SQLException("HSQLDB driver missing from classpath");
        }
        close();
        url = jdbcUrl;
        pool = new ArrayBlockingQueue<Connection>(poolSize);
        for (int i = 0; i < poolSize; i++) {
            Connection c = DriverManager.getConnection(jdbcUrl, "SA", "");
            c.setAutoCommit(true);
            pool.add(c);
        }
        Statement st = pool.peek().createStatement();
        try {
            st.execute("SET DATABASE TRANSACTION CONTROL MVCC");
        } finally {
            st.close();
        }
    }

    public static synchronized void close() {
        if (pool == null) {
            return;
        }
        try {
            Connection c = pool.peek();
            if (c != null) {
                Statement st = c.createStatement();
                st.execute("SHUTDOWN");
                st.close();
            }
        } catch (SQLException ignored) {
            // database may already be closed
        }
        for (Connection c : pool) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // ignore
            }
        }
        pool = null;
    }

    public static String url() {
        return url;
    }

    public static boolean isOpen() {
        return pool != null;
    }

    private static Connection borrow() throws SQLException {
        if (pool == null) {
            throw new SQLException("Database is not open");
        }
        try {
            Connection c = pool.poll(15, TimeUnit.SECONDS);
            if (c == null) {
                throw new SQLException("Database busy: no free connection");
            }
            return c;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted waiting for connection");
        }
    }

    /** Runs the unit in a transaction; a nested call joins the outer transaction. */
    public static <T> T tx(Unit<T> unit) throws Exception {
        if (CURRENT.get() != null) {
            return unit.run();
        }
        Connection c = borrow();
        try {
            c.setAutoCommit(false);
            CURRENT.set(c);
            T result = unit.run();
            c.commit();
            return result;
        } catch (Exception e) {
            try {
                c.rollback();
            } catch (SQLException ignored) {
                // connection may be broken
            }
            throw e;
        } catch (Error e) {
            try {
                c.rollback();
            } catch (SQLException ignored) {
                // ignore
            }
            throw e;
        } finally {
            CURRENT.remove();
            try {
                c.setAutoCommit(true);
            } catch (SQLException ignored) {
                // ignore
            }
            pool.add(c);
        }
    }

    public static boolean inTx() {
        return CURRENT.get() != null;
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            if (a == null) {
                ps.setObject(i + 1, null);
            } else if (a instanceof java.util.Date && !(a instanceof java.sql.Date) && !(a instanceof java.sql.Timestamp)) {
                ps.setTimestamp(i + 1, new java.sql.Timestamp(((java.util.Date) a).getTime()));
            } else {
                ps.setObject(i + 1, a);
            }
        }
    }

    private static SQLException wrap(String sql, SQLException e) {
        return new SQLException(e.getMessage() + " [SQL: " + sql + "]", e.getSQLState(), e.getErrorCode(), e);
    }

    public static List<Map<String, Object>> query(String sql, Object... args) throws SQLException {
        Connection c = CURRENT.get();
        boolean own = c == null;
        if (own) {
            c = borrow();
        }
        try {
            PreparedStatement ps = c.prepareStatement(sql);
            try {
                bind(ps, args);
                ResultSet rs = ps.executeQuery();
                try {
                    ResultSetMetaData md = rs.getMetaData();
                    int n = md.getColumnCount();
                    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<String, Object>();
                        for (int i = 1; i <= n; i++) {
                            row.put(md.getColumnLabel(i).toLowerCase(), rs.getObject(i));
                        }
                        rows.add(row);
                    }
                    return rows;
                } finally {
                    rs.close();
                }
            } finally {
                ps.close();
            }
        } catch (SQLException e) {
            throw wrap(sql, e);
        } finally {
            if (own) {
                pool.add(c);
            }
        }
    }

    public static Map<String, Object> queryOne(String sql, Object... args) throws SQLException {
        List<Map<String, Object>> rows = query(sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public static Object scalar(String sql, Object... args) throws SQLException {
        Map<String, Object> row = queryOne(sql, args);
        if (row == null) {
            return null;
        }
        return row.values().iterator().next();
    }

    public static long count(String sql, Object... args) throws SQLException {
        Object o = scalar(sql, args);
        return o == null ? 0L : ((Number) o).longValue();
    }

    public static BigDecimal money(String sql, Object... args) throws SQLException {
        Object o = scalar(sql, args);
        if (o == null) {
            return BigDecimal.ZERO.setScale(2);
        }
        return o instanceof BigDecimal ? (BigDecimal) o : new BigDecimal(o.toString());
    }

    public static int update(String sql, Object... args) throws SQLException {
        Connection c = CURRENT.get();
        boolean own = c == null;
        if (own) {
            c = borrow();
        }
        try {
            PreparedStatement ps = c.prepareStatement(sql);
            try {
                bind(ps, args);
                return ps.executeUpdate();
            } finally {
                ps.close();
            }
        } catch (SQLException e) {
            throw wrap(sql, e);
        } finally {
            if (own) {
                pool.add(c);
            }
        }
    }

    /** Inserts a row and returns the generated identity value (first generated column). */
    public static long insert(String sql, Object... args) throws SQLException {
        Connection c = CURRENT.get();
        boolean own = c == null;
        if (own) {
            c = borrow();
        }
        try {
            PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            try {
                bind(ps, args);
                ps.executeUpdate();
                ResultSet rs = ps.getGeneratedKeys();
                try {
                    return rs.next() ? rs.getLong(1) : -1L;
                } finally {
                    rs.close();
                }
            } finally {
                ps.close();
            }
        } catch (SQLException e) {
            throw wrap(sql, e);
        } finally {
            if (own) {
                pool.add(c);
            }
        }
    }

    public static long nextVal(String sequence) throws SQLException {
        return ((Number) scalar("VALUES NEXT VALUE FOR " + sequence)).longValue();
    }

    /** Executes raw DDL/SQL text (setup scripts only, never with user input). */
    public static void execScript(String sql) throws SQLException {
        Connection c = borrow();
        try {
            Statement st = c.createStatement();
            try {
                st.execute(sql);
            } finally {
                st.close();
            }
        } catch (SQLException e) {
            throw wrap(sql, e);
        } finally {
            pool.add(c);
        }
    }
}
