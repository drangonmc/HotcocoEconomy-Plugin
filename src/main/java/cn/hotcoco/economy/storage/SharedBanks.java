package cn.hotcoco.economy.storage;

import cn.hotcoco.economy.api.Account;
import cn.hotcoco.economy.api.Banks;
import cn.hotcoco.economy.config.Settings;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

record SharedBanks(Tables sql, Settings config) implements Banks {
    @Override public CompletableFuture<Void> create(String id, UUID owner) {
        String bank = Account.bank(id).key();
        return sql.database().transaction(tx -> {
            tx.update("INSERT INTO " + sql.wallets + " (account_id,label,owner_id) VALUES (?,?,?)",
                    bank, bank.substring(2), owner.toString());
            for (var currency : config.currencies().keySet())
                tx.update("INSERT INTO " + sql.funds + " (account_id,currency_id,personal,amount) VALUES (?,?,0,0)",
                        bank, currency);
            return null;
        });
    }

    @Override public CompletableFuture<Boolean> close(String id) {
        String bank = Account.bank(id).key();
        return sql.database().transaction(tx -> {
            if (tx.queryOne("SELECT 1 FROM " + sql.wallets + " WHERE account_id=?" + sql.lock,
                    row -> true, bank).isEmpty()) return false;
            // 包括配置中暂时停用的币种，任何一项有余额都不销户。
            if (!tx.query("SELECT amount FROM " + sql.funds + " WHERE account_id=?" + sql.lock,
                    row -> row.getLong(1), bank).stream().allMatch(value -> value == 0)) return false;
            tx.update("DELETE FROM " + sql.members + " WHERE bank_id=?", bank);
            tx.update("DELETE FROM " + sql.funds + " WHERE account_id=?", bank);
            return tx.update("DELETE FROM " + sql.wallets + " WHERE account_id=?", bank) == 1;
        });
    }

    @Override public CompletableFuture<List<String>> list(int page) {
        if (page < 1 || page > 10000) throw new IllegalArgumentException("页码应为 1 到 10000");
        return sql.database().query("SELECT label FROM " + sql.wallets
                        + " WHERE account_id LIKE 'b:%' ORDER BY account_id LIMIT ? OFFSET ?",
                row -> row.getString(1), config.pageSize(), (page - 1) * config.pageSize());
    }

    @Override public CompletableFuture<Boolean> isOwner(String id, UUID player) {
        return sql.database().queryOne("SELECT owner_id FROM " + sql.wallets + " WHERE account_id=?",
                row -> player.toString().equals(row.getString(1)), Account.bank(id).key())
                .thenApply(found -> found.orElse(false));
    }

    @Override public CompletableFuture<Boolean> isMember(String id, UUID player) {
        return sql.database().queryOne("SELECT 1 FROM " + sql.wallets + " w WHERE w.account_id=?"
                        + " AND (w.owner_id=? OR EXISTS (SELECT 1 FROM " + sql.members
                        + " m WHERE m.bank_id=w.account_id AND m.player_id=?))",
                row -> true, Account.bank(id).key(), player.toString(), player.toString())
                .thenApply(java.util.Optional::isPresent);
    }

    @Override public CompletableFuture<Void> member(String id, UUID player, boolean present) {
        String bank = Account.bank(id).key();
        return sql.database().transaction(tx -> {
            String owner = tx.queryOne("SELECT owner_id FROM " + sql.wallets + " WHERE account_id=?" + sql.lock,
                    row -> row.getString(1), bank).orElseThrow(() -> new IllegalArgumentException("银行不存在"));
            if (owner.equals(player.toString())) throw new IllegalArgumentException("银行所有者始终是成员");
            if (present) tx.update("INSERT INTO " + sql.members + " (bank_id,player_id) VALUES (?,?)"
                    + sql.keepExisting("player_id"), bank, player.toString());
            else tx.update("DELETE FROM " + sql.members + " WHERE bank_id=? AND player_id=?", bank, player.toString());
            return null;
        });
    }
}
