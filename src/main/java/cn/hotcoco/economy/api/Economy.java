package cn.hotcoco.economy.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 由 HotcocoEconomy 在数据库就绪后注册。所有金额以最小单位计，禁止在游戏线程等待。 */
public interface Economy {
    Banks banks();
    Profiles profiles();
    Map<String, Currency> currencies();
    Currency defaultCurrency(String world);
    CompletableFuture<Void> openPlayer(UUID id, String currentName);
    CompletableFuture<Optional<Account>> findPlayer(String nameOrUuid);
    CompletableFuture<Optional<Wallet>> wallet(Account account);

    /** 传 null 保持对应设置不变。 */
    CompletableFuture<Void> preferences(Account player, Boolean accepts, Boolean notices);
    record Standing(Account account, String name, long amount) {}
    CompletableFuture<List<Standing>> top(String currency, int page);
    /** 对方名称取自当前钱包，历史身份始终以流水中的账户编号为准。 */
    record Entry(Receipt receipt, String counterparty) {}
    CompletableFuture<List<Entry>> history(Account account, int page);

    /** 同一业务必须始终携带同一流水号及相同内容，重复提交只返回首次结果。 */
    CompletableFuture<Receipt> post(Order order);
    CompletableFuture<Optional<Receipt>> receipt(UUID orderId);

    CompletableFuture<Long> balance(Account account, String currency);

    default CompletableFuture<Boolean> has(Account account, String currency, long amount) {
        if (amount < 0) throw new IllegalArgumentException("金额不能为负数");
        return balance(account, currency).thenApply(value -> value >= amount);
    }
}
