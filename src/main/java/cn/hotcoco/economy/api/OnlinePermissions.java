package cn.hotcoco.economy.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 仅针对当前在线会话。查询最终 Bukkit 权限，临时授权在离线时失效。 */
public interface OnlinePermissions {
    CompletableFuture<Boolean> has(UUID player, String node);
    CompletableFuture<Void> temporary(UUID player, String node, Boolean value);
}
