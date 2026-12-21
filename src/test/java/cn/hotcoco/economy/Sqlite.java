package cn.hotcoco.economy;

import cn.hotcoco.api.sql.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** 用实际 SQLite 文件检验 SQL 和回滚。每次提交使用新连接，模拟前置的单写入队列。 */
final class Sqlite implements SqlDatabase {
    private final String url;
    private boolean fail;
    void failNextCommit() { fail = true; }

    Sqlite(Path file) { url = "jdbc:sqlite:" + file; }

    public Dialect dialect() { return Dialect.SQLITE; }
    public boolean enabled() { return true; }
    public String table(String name) { return "test_" + name; }

    public synchronized <T> CompletableFuture<T> transaction(Transaction<T> task) {
        try (var conn = DriverManager.getConnection(url)) {
            conn.setAutoCommit(false);
            try {
                T result = task.run(new Session(conn));
                if (fail) {
                    fail = false;
                    throw new SQLException("测试库在提交前中止写入");
                }
                conn.commit();
                return CompletableFuture.completedFuture(result);
            } catch (Throwable failure) {
                conn.rollback();
                return CompletableFuture.failedFuture(failure);
            }
        } catch (SQLException error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    public CompletableFuture<Integer> update(String sql, Object... args) {
        return transaction(tx -> tx.update(sql, args));
    }

    public <T> CompletableFuture<List<T>> query(String sql, RowMapper<T> read, Object... args) {
        return transaction(tx -> tx.query(sql, read, args));
    }

    public <T> CompletableFuture<Optional<T>> queryOne(String sql, RowMapper<T> read, Object... args) {
        return transaction(tx -> tx.queryOne(sql, read, args));
    }

    private record Session(Connection conn) implements SqlSession {
        private PreparedStatement bind(String sql, Object[] args) throws SQLException {
            var query = conn.prepareStatement(sql);
            for (int i = 0; i < args.length; i++) query.setObject(i + 1, args[i]);
            return query;
        }

        public int update(String sql, Object... args) throws SQLException {
            try (var statement = bind(sql, args)) { return statement.executeUpdate(); }
        }

        public <T> List<T> query(String sql, RowMapper<T> read, Object... args) throws SQLException {
            try (var statement = bind(sql, args); var rows = statement.executeQuery()) {
                var result = new ArrayList<T>();
                while (rows.next()) result.add(read.read(rows));
                return List.copyOf(result);
            }
        }

        public <T> Optional<T> queryOne(String sql, RowMapper<T> read, Object... args) throws SQLException {
            var rows = query(sql, read, args);
            if (rows.size() > 1) throw new SQLException("匹配超过一条记录");
            return rows.stream().findFirst();
        }
    }
}
