package cn.hotcoco.economy.storage;

import cn.hotcoco.api.sql.*;
import cn.hotcoco.economy.config.Settings;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** SQL 方言差异集中在这里。所有表名均由前置分配。 */
final class Tables {
    private final SqlDatabase db;
    private volatile boolean closed;
    final String wallets, funds, units, journal, members, profiles;
    final boolean mysql;
    final String lock;

    SqlDatabase database() {
        if (closed) throw new IllegalStateException("经济服务已经关闭，请重新取得服务");
        return db;
    }

    void close() { closed = true; }

    Tables(SqlDatabase db) {
        this.db = db;
        wallets = db.table("wallets");
        funds = db.table("funds");
        units = db.table("units");
        journal = db.table("journal");
        members = db.table("members");
        profiles = db.table("profiles");
        mysql = db.dialect() == SqlDatabase.Dialect.MYSQL;
        lock = mysql ? " FOR UPDATE" : "";
    }

    String keepExisting(String column) {
        return mysql ? " ON DUPLICATE KEY UPDATE " + column + "=" + column : " ON CONFLICT DO NOTHING";
    }

    private void table(List<String> ddl, String table, String columns, String... indexes) {
        StringBuilder query = new StringBuilder("CREATE TABLE IF NOT EXISTS ").append(table)
                .append(" (").append(columns);
        if (mysql) for (int i = 0; i < indexes.length; i++)
            query.append(", INDEX idx").append(i).append(" (").append(indexes[i]).append(")");
        query.append(")");
        if (mysql) query.append(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");
        ddl.add(query.toString());
        if (!mysql) for (int i = 0; i < indexes.length; i++)
            ddl.add("CREATE INDEX IF NOT EXISTS " + table + "_idx" + i + " ON " + table + " (" + indexes[i] + ")");
    }

    CompletableFuture<Void> initialize(Settings config) {
        var ddl = new ArrayList<String>();
        table(ddl, units, "currency_id VARCHAR(32) PRIMARY KEY, places INT NOT NULL, active INT NOT NULL DEFAULT 0");
        table(ddl, wallets, "account_id VARCHAR(38) PRIMARY KEY, label VARCHAR(64) NOT NULL,"
                + " lookup_key VARCHAR(128), accepts INT NOT NULL DEFAULT 1, notices INT NOT NULL DEFAULT 1,"
                + " owner_id VARCHAR(36)", "lookup_key");
        table(ddl, funds, "account_id VARCHAR(38) NOT NULL, currency_id VARCHAR(32) NOT NULL,"
                + " personal INT NOT NULL, amount BIGINT NOT NULL CHECK (amount >= 0),"
                + " PRIMARY KEY(account_id,currency_id)", "currency_id, personal, amount DESC, account_id");
        table(ddl, profiles, "subject_id VARCHAR(38) NOT NULL, scope_id VARCHAR(128) NOT NULL,"
                + " field_id VARCHAR(160) NOT NULL, body VARCHAR(1024) NOT NULL,"
                + " PRIMARY KEY(subject_id,scope_id,field_id)");
        table(ddl, members, "bank_id VARCHAR(38) NOT NULL, player_id VARCHAR(36) NOT NULL,"
                + " PRIMARY KEY(bank_id,player_id)");
        table(ddl, journal, "order_id VARCHAR(36) PRIMARY KEY, action_type VARCHAR(16) NOT NULL,"
                + " account_id VARCHAR(38) NOT NULL, recipient VARCHAR(38), currency_id VARCHAR(32) NOT NULL,"
                + " amount BIGINT NOT NULL, actor VARCHAR(128) NOT NULL, reason VARCHAR(192) NOT NULL,"
                + " recorded BIGINT NOT NULL, outcome VARCHAR(32), old_amount BIGINT,"
                + " new_amount BIGINT, received_balance BIGINT",
                "account_id, outcome, recorded DESC, order_id", "recipient, outcome, recorded DESC, order_id");
        CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
        for (String sql : ddl) chain = chain.thenCompose(ignored -> db.update(sql));
        return chain.thenCompose(ignored -> checkCurrencies(config));
    }

    private CompletableFuture<Void> checkCurrencies(Settings config) {
        return db.transaction(tx -> {
            var previous = new HashSet<>(tx.query("SELECT currency_id FROM " + units + " WHERE active=1",
                    row -> row.getString(1)));
            for (var c : config.currencies().values()) {
                tx.update("INSERT INTO " + units + " (currency_id,places) VALUES (?,?)" + keepExisting("places"),
                        c.id(), c.decimals());
                int stored = tx.queryOne("SELECT places FROM " + units + " WHERE currency_id=?" + lock,
                        row -> row.getInt(1), c.id()).orElseThrow();
                if (stored != c.decimals()) throw new IllegalArgumentException(
                        c.id() + " 已使用 " + stored + " 位小数。请恢复原值，防止余额倍增或缩水");
                if (!previous.remove(c.id())) {
                    // 仅新增或恢复币种时一次性补齐离线钱包。既有余额原样保留。
                    tx.update("INSERT INTO " + funds + " (account_id,currency_id,personal,amount)"
                            + " SELECT account_id,?,CASE WHEN owner_id IS NULL THEN 1 ELSE 0 END,"
                            + " CASE WHEN owner_id IS NULL THEN ? ELSE 0 END FROM " + wallets
                            + " WHERE 1=1" + keepExisting("amount"), c.id(), c.initial());
                    tx.update("UPDATE " + units + " SET active=1 WHERE currency_id=?", c.id());
                }
                for (int kind = 0; kind <= 1; kind++) {
                    if (tx.queryOne("SELECT 1 FROM " + funds
                            + " WHERE currency_id=? AND personal=? AND amount>? LIMIT 1",
                            row -> true, c.id(), kind, c.maximum()).isPresent())
                        throw new IllegalArgumentException(c.id() + " 的余额上限低于现有存款，请调高");
                }
            }
            for (String id : previous)
                tx.update("UPDATE " + units + " SET active=0 WHERE currency_id=?", id);
            return null;
        });
    }
}
