package cn.hotcoco.economy.storage;

import cn.hotcoco.api.sql.SqlDatabase;
import cn.hotcoco.economy.UserInputException;
import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.api.Currency;
import cn.hotcoco.economy.config.Settings;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class Ledger implements Economy, AutoCloseable {
    private final Tables sql;
    private final Settings config;
    private final Journal journal;
    private final Banks banks;
    private final ProfileStore profiles;

    private Ledger(SqlDatabase db, Settings config) {
        this.sql = new Tables(db);
        this.config = config;
        this.journal = new Journal(sql);
        this.banks = new SharedBanks(sql, config);
        this.profiles = new ProfileStore(sql);
    }

    public static CompletableFuture<Ledger> open(SqlDatabase db, Settings config) {
        var ledger = new Ledger(db, config);
        return ledger.sql.initialize(config).thenApply(done -> ledger);
    }

    @Override public void close() {
        sql.close();
        profiles.listen(ignored -> {});
    }

    @Override public Banks banks() { return banks; }
    @Override public Profiles profiles() { return profiles; }

    public void onProfileChange(java.util.function.Consumer<Subject> listener) {
        profiles.listen(listener);
    }
    @Override public Map<String, Currency> currencies() { return config.currencies(); }

    @Override public Currency defaultCurrency(String world) {
        return config.currency(config.defaultCurrency(world));
    }

    @Override public CompletableFuture<Receipt> post(Order order) {
        return journal.post(order, config.currency(order.currency()));
    }

    @Override public CompletableFuture<Optional<Receipt>> receipt(UUID orderId) {
        return journal.receipt(orderId);
    }

    @Override public CompletableFuture<Void> openPlayer(UUID id, String name) {
        if (name.isBlank() || name.length() > 64 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("玩家名无效");
        String account = Account.player(id).key();
        return sql.database().transaction(tx -> {
            String rename = sql.mysql
                    ? " ON DUPLICATE KEY UPDATE label=VALUES(label),lookup_key=VALUES(lookup_key)"
                    : " ON CONFLICT(account_id) DO UPDATE SET label=excluded.label,lookup_key=excluded.lookup_key";
            tx.update("INSERT INTO " + sql.wallets + " (account_id,label,lookup_key) VALUES (?,?,?)" + rename,
                    account, name, name.toLowerCase(Locale.ROOT));
            var values = new ArrayList<Object>();
            for (var coin : currencies().values()) {
                values.add(account);
                values.add(coin.id());
                values.add(coin.initial());
            }
            // 登录只补尚未开通的币种，不覆盖旧余额。
            tx.update("INSERT INTO " + sql.funds + " (account_id,currency_id,personal,amount) VALUES "
                    + String.join(",", Collections.nCopies(currencies().size(), "(?,?,1,?)"))
                    + sql.keepExisting("amount"), values.toArray());
            return null;
        });
    }

    @Override public CompletableFuture<Optional<Account>> findPlayer(String nameOrUuid) {
        if (nameOrUuid.length() == 36) {
            Account id;
            try { id = Account.player(UUID.fromString(nameOrUuid)); }
            catch (IllegalArgumentException invalid) { throw new UserInputException("请输入玩家名或完整 UUID"); }
            return sql.database().queryOne("SELECT account_id FROM " + sql.wallets + " WHERE account_id=?",
                    row -> id, id.key());
        }
        return sql.database().query("SELECT account_id FROM " + sql.wallets + " WHERE lookup_key=? LIMIT 2",
                row -> new Account(row.getString(1)), nameOrUuid.toLowerCase(Locale.ROOT)).thenApply(matches -> {
            if (matches.size() > 1) throw new UserInputException("有重名记录，请使用完整 UUID");
            return matches.stream().findFirst();
        });
    }

    @Override public CompletableFuture<Long> balance(Account account, String currency) {
        Currency coin = config.currency(currency);
        return sql.database().queryOne("SELECT amount FROM " + sql.funds + " WHERE account_id=? AND currency_id=?",
                row -> row.getLong(1), account.key(), coin.id()).thenApply(result ->
                result.orElseThrow(() -> new IllegalArgumentException("账户不存在")));
    }

    public CompletableFuture<Boolean> wantsNotices(Account player) {
        return sql.database().queryOne("SELECT notices FROM " + sql.wallets + " WHERE account_id=?",
                row -> row.getBoolean(1), player.key()).thenApply(result -> result.orElse(false));
    }

    @Override public CompletableFuture<Optional<Wallet>> wallet(Account account) {
        return sql.database().query("SELECT w.label,w.accepts,w.notices,f.currency_id,f.amount FROM " + sql.wallets
                        + " w LEFT JOIN " + sql.funds + " f ON f.account_id=w.account_id WHERE w.account_id=?",
                row -> new Line(row.getString(1), row.getBoolean(2), row.getBoolean(3),
                        row.getString(4), row.getLong(5)), account.key()).thenApply(rows -> {
            if (rows.isEmpty()) return Optional.empty();
            var first = rows.getFirst();
            var amounts = new HashMap<String, Long>();
            for (var row : rows) if (row.currency() != null && currencies().containsKey(row.currency()))
                amounts.put(row.currency(), row.amount());
            return Optional.of(new Wallet(account, first.name(), first.accepts(), first.notices(), amounts));
        });
    }

    @Override public CompletableFuture<Void> preferences(Account player, Boolean accepts, Boolean notices) {
        if (!player.isPlayer()) throw new IllegalArgumentException("只有玩家能设置收款");
        return sql.database().update("UPDATE " + sql.wallets
                + " SET accepts=COALESCE(?,accepts), notices=COALESCE(?,notices) WHERE account_id=?",
                accepts, notices, player.key()).thenApply(count -> {
            if (count == 0) throw new UserInputException("找不到钱包");
            return null;
        });
    }

    @Override public CompletableFuture<List<Standing>> top(String currency, int page) {
        Currency coin = config.currency(currency);
        if (!coin.ranked()) throw new UserInputException("服主没有开放这个币种的排行榜");
        return sql.database().query("SELECT f.account_id,w.label,f.amount FROM " + sql.funds
                + " f JOIN " + sql.wallets + " w ON w.account_id=f.account_id"
                + " WHERE f.currency_id=? AND f.personal=1 ORDER BY f.amount DESC,f.account_id LIMIT ? OFFSET ?",
                row -> new Standing(new Account(row.getString(1)), row.getString(2), row.getLong(3)),
                coin.id(), config.pageSize(), offset(page));
    }

    @Override public CompletableFuture<List<Entry>> history(Account account, int page) {
        int offset = offset(page);
        int limit = offset + config.pageSize();
        String query = "SELECT * FROM " + sql.journal + " WHERE outcome='SUCCESS' AND ";
        String sort = " ORDER BY recorded DESC, order_id LIMIT ?";
        // 分别使用收款和付款索引，只合并当前页及之前的候选记录。
        String slice = "SELECT * FROM (" + query + "account_id=?" + sort + ") outgoing"
                + " UNION ALL SELECT * FROM (" + query + "recipient=?" + sort + ") incoming"
                + sort + " OFFSET ?";
        return sql.database().query("SELECT j.*, w.label FROM (" + slice + ") j LEFT JOIN " + sql.wallets
                + " w ON w.account_id=CASE WHEN j.account_id=? THEN j.recipient ELSE j.account_id END"
                + " ORDER BY j.recorded DESC, j.order_id", row -> {
            var receipt = Journal.read(row, false);
            String name = row.getString("label");
            return new Entry(receipt, name == null ? "已注销账户" : name);
        }, account.key(), limit, account.key(), limit, config.pageSize(), offset, account.key());
    }

    private int offset(int page) {
        if (page < 1 || page > 10000) throw new UserInputException("页码应为 1 到 10000");
        return (page - 1) * config.pageSize();
    }

    private record Line(String name, boolean accepts, boolean notices, String currency, long amount) {}
}
