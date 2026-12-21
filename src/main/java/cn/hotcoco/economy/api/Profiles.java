package cn.hotcoco.economy.api;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** world 为空表示全局。写入 null 表示删除这条设置，恢复继承。 */
public interface Profiles {
    CompletableFuture<List<String>> groups(String world);
    CompletableFuture<Profile> read(Subject subject, String world);
    CompletableFuture<Void> permission(Subject subject, String world, String node, Boolean allowed);
    CompletableFuture<Void> membership(UUID player, String world, String group, Integer priority);
    CompletableFuture<Void> info(Subject subject, String world, String key, String value);
}
