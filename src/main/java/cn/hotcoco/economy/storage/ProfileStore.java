package cn.hotcoco.economy.storage;

import cn.hotcoco.economy.api.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** 资料只在查询、登录、换世界和修改时读取。聊天事件无需等待数据库。 */
final class ProfileStore implements Profiles {
    private final Tables sql;
    private volatile Consumer<Subject> listener = subject -> {};
    ProfileStore(Tables sql) { this.sql = sql; }
    void listen(Consumer<Subject> listener) { this.listener = listener; }

    private record Field(String subject, String world, String key, String value) {}

    @Override public CompletableFuture<List<String>> groups(String world) {
        String scopes = " WHERE scope_id IN ('',?) AND ";
        String scope = scope(world);
        return sql.database().query("SELECT subject_id AS grp FROM " + sql.profiles + scopes + "subject_id LIKE 'g:%'"
                + " UNION SELECT field_id AS grp FROM " + sql.profiles + scopes + "field_id LIKE 'g:%' ORDER BY grp",
                row -> row.getString(1).substring(2), scope, scope);
    }

    @Override public CompletableFuture<Profile> read(Subject who, String world) {
        String scope = scope(world);
        return sql.database().query("SELECT subject_id,scope_id,field_id,body FROM " + sql.profiles
                        + " WHERE scope_id IN ('',?) AND (subject_id=? OR subject_id IN (SELECT field_id FROM "
                        + sql.profiles + " WHERE subject_id=? AND scope_id IN ('',?) AND field_id LIKE 'g:%'))"
                        + " ORDER BY scope_id",
                row -> new Field(row.getString(1), row.getString(2), row.getString(3), row.getString(4)),
                scope, who.key(), who.key(), scope).thenApply(fields -> merge(who, fields));
    }

    private static Profile merge(Subject subject, List<Field> fields) {
        // 同一主体先全局再当前世界，各组先低后高，最后个人设置覆盖组。
        var weights = new HashMap<String, Integer>();
        var bySubject = new HashMap<String, List<Field>>();
        for (var field : fields) {
            if (field.key.startsWith("g:")) weights.put(field.key, Integer.parseInt(field.value));
            else bySubject.computeIfAbsent(field.subject, k -> new ArrayList<>()).add(field);
        }
        var groups = weights.keySet().stream().sorted(Comparator.<String>comparingInt(weights::get)
                .reversed().thenComparing(Comparator.naturalOrder())).toList();
        var order = new ArrayList<>(groups.reversed());
        order.add(subject.key());
        var permissions = new HashMap<String, Boolean>();
        var info = new HashMap<String, String>();
        for (String id : order) for (var field : bySubject.getOrDefault(id, List.of())) {
            String name = field.key.substring(2);
            if (field.key.startsWith("p:")) permissions.put(name, Boolean.parseBoolean(field.value));
            else info.put(name, field.value);
        }
        return new Profile(groups.stream().map(id -> id.substring(2)).toList(), permissions, info);
    }

    @Override public CompletableFuture<Void> permission(Subject who, String world, String node, Boolean allowed) {
        return write(who, world, "p:" + key(node).toLowerCase(Locale.ROOT), allowed);
    }

    @Override public CompletableFuture<Void> membership(UUID player, String world, String group, Integer priority) {
        return write(Subject.player(player), world, Subject.group(group).key(), priority);
    }

    @Override public CompletableFuture<Void> info(Subject who, String world, String key, String value) {
        return write(who, world, "i:" + key(key), value);
    }

    private CompletableFuture<Void> write(Subject who, String world, String field, Object value) {
        String scope = scope(world);
        CompletableFuture<Integer> changed;
        if (value == null) {
            changed = sql.database().update("DELETE FROM " + sql.profiles
                    + " WHERE subject_id=? AND scope_id=? AND field_id=?", who.key(), scope, field);
        } else {
            if (value.toString().length() > 1024) throw new IllegalArgumentException("资料值太长");
            String update = sql.mysql ? " ON DUPLICATE KEY UPDATE body=VALUES(body)"
                    : " ON CONFLICT(subject_id,scope_id,field_id) DO UPDATE SET body=excluded.body";
            changed = sql.database().update("INSERT INTO " + sql.profiles
                    + " (subject_id,scope_id,field_id,body) VALUES (?,?,?,?)" + update,
                    who.key(), scope, field, value.toString());
        }
        return changed.thenAccept(count -> listener.accept(who));
    }

    private static String key(String key) {
        if (!key.matches("[a-zA-Z0-9_.:*-]{1,158}")) throw new IllegalArgumentException("无效的资料或权限名");
        return key;
    }

    private static String scope(String world) {
        if (world == null) return "";
        if (world.length() > 128) throw new IllegalArgumentException("世界名过长");
        return world;
    }
}
