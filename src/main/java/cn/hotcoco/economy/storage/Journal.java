package cn.hotcoco.economy.storage;

import cn.hotcoco.api.sql.SqlSession;
import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.api.Currency;
import cn.hotcoco.economy.api.Receipt.Status;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 流水占号、读取双方、结算和最终回执共享一次提交。 */
final class Journal {
    private final Tables sql;
    Journal(Tables sql) { this.sql = sql; }

    CompletableFuture<Optional<Receipt>> receipt(UUID id) {
        return sql.database().queryOne("SELECT * FROM " + sql.journal + " WHERE order_id=?",
                row -> read(row, false), id.toString());
    }

    CompletableFuture<Receipt> post(Order order, Currency coin) {
        return sql.database().transaction(tx -> {
            long now = System.currentTimeMillis();
            String id = order.id().toString();
            // 首条语句就是写入，避免 SQLite 先读再升级锁。并发重试在相同主键上排队。
            tx.update("INSERT INTO " + sql.journal + " (order_id,action_type,account_id,recipient,"
                            + "currency_id,amount,actor,reason,recorded) VALUES (?,?,?,?,?,?,?,?,?)"
                            + sql.keepExisting("order_id"),
                    id, order.kind().name(), order.account().key(),
                    order.recipient() == null ? null : order.recipient().key(),
                    coin.id(), order.amount(), order.actor(), order.reason(), now);
            var existing = tx.queryOne("SELECT * FROM " + sql.journal
                    + " WHERE order_id=? AND outcome IS NOT NULL" + sql.lock, row -> read(row, true), id);
            if (existing.isPresent()) {
                if (!existing.get().order().equals(order))
                    throw new IllegalArgumentException("这个流水号已用于不同的交易，请先核对原始流水");
                return existing.get();
            }

            Receipt result = settle(tx, order, coin, now);
            int saved = tx.update("UPDATE " + sql.journal
                            + " SET outcome=?,old_amount=?,new_amount=?,received_balance=? WHERE order_id=?",
                    result.status().name(), result.previous(), result.balance(), result.recipientBalance(), id);
            if (saved != 1) throw new SQLException("流水未保存");
            return result;
        });
    }

    private Receipt settle(SqlSession tx, Order order, Currency coin, long now) throws SQLException {
        Account from = order.account(), to = order.recipient();
        // MySQL 以相同顺序锁定两边，即使 A 付给 B 和 B 付给 A 同时发生。
        boolean reversed = to != null && from.compareTo(to) > 0;
        Position first = position(tx, reversed ? to : from, coin.id());
        Position second = to == null ? null : position(tx, reversed ? from : to, coin.id());
        Position source = reversed ? second : first;
        Position target = reversed ? first : second;
        if (source == null || (to != null && target == null))
            return new Receipt(order, Status.NOT_FOUND, 0, 0, 0, now, false);

        long before = source.balance();
        long other = target == null ? 0 : target.balance();
        Status status = validate(order, coin, before, target);
        if (status != Status.SUCCESS) return new Receipt(order, status, before, before, other, now, false);

        long after = switch (order.kind()) {
            case DEPOSIT -> before + order.amount();
            case SET -> order.amount();
            case WITHDRAW, TRANSFER -> before - order.amount();
        };
        if (before != after) write(tx, from, coin.id(), before, after);
        if (target != null) {
            write(tx, to, coin.id(), other, other + order.amount());
            other += order.amount();
        }
        return new Receipt(order, status, before, after, other, now, false);
    }

    private static Status validate(Order order, Currency coin, long balance, Position target) {
        long amount = order.amount();
        return switch (order.kind()) {
            case DEPOSIT -> amount > coin.maximum() - balance ? Status.OVER_LIMIT : Status.SUCCESS;
            case WITHDRAW -> amount > balance ? Status.INSUFFICIENT : Status.SUCCESS;
            case SET -> amount > coin.maximum() ? Status.OVER_LIMIT : Status.SUCCESS;
            case TRANSFER -> {
                if (order.account().isPlayer() && order.recipient().isPlayer()) {
                    if (!coin.transferable()) yield Status.DISABLED;
                    if (!target.accepts()) yield Status.DECLINED;
                    if (amount < coin.minimumPayment() || amount > coin.maximumPayment()) yield Status.OUT_OF_RANGE;
                }
                if (balance < amount) yield Status.INSUFFICIENT;
                if (amount > coin.maximum() - target.balance()) yield Status.OVER_LIMIT;
                yield Status.SUCCESS;
            }
        };
    }

    private record Position(long balance, boolean accepts) {}

    private Position position(SqlSession tx, Account account, String unit) throws SQLException {
        return tx.queryOne("SELECT f.amount,w.accepts FROM " + sql.wallets + " w JOIN " + sql.funds
                        + " f ON f.account_id=w.account_id WHERE w.account_id=? AND f.currency_id=?" + sql.lock,
                row -> new Position(row.getLong(1), row.getBoolean(2)), account.key(), unit).orElse(null);
    }

    private void write(SqlSession tx, Account account, String unit, long before, long after) throws SQLException {
        int changed = tx.update("UPDATE " + sql.funds
                + " SET amount=? WHERE account_id=? AND currency_id=? AND amount=?", after, account.key(), unit, before);
        if (changed != 1) throw new SQLException("账户余额已变化，撤回整笔交易");
    }

    static Receipt read(ResultSet row, boolean replayed) throws SQLException {
        String other = row.getString("recipient");
        var order = new Order(UUID.fromString(row.getString("order_id")), Order.Kind.valueOf(row.getString("action_type")),
                new Account(row.getString("account_id")), other == null ? null : new Account(other),
                row.getString("currency_id"), row.getLong("amount"), row.getString("actor"), row.getString("reason"));
        return new Receipt(order, Status.valueOf(row.getString("outcome")), row.getLong("old_amount"),
                row.getLong("new_amount"), row.getLong("received_balance"), row.getLong("recorded"), replayed);
    }
}
