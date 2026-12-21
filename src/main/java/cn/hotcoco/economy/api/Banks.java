package cn.hotcoco.economy.api;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 公会、商店等受信插件调用。银行余额和转账沿用 Economy 以及 Account.bank(id)。 */
public interface Banks {
    CompletableFuture<Void> create(String id, UUID owner);
    CompletableFuture<Boolean> close(String id);
    CompletableFuture<List<String>> list(int page);
    CompletableFuture<Boolean> isOwner(String id, UUID player);
    CompletableFuture<Boolean> isMember(String id, UUID player);
    CompletableFuture<Void> member(String id, UUID player, boolean present);
}
