package cn.hotcoco.economy;

import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.storage.Ledger;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.logging.Level;

/** 只保存在线会话，不缓存钱包。每个会话的可变字段只在所属玩家的线程中访问。 */
final class OnlinePlayers implements Listener, OnlinePermissions {
    private final Map<UUID, Session> players = new ConcurrentHashMap<>();
    private final Plugin plugin;
    private final Ledger ledger;

    OnlinePlayers(Plugin plugin, Ledger ledger) {
        this.plugin = plugin;
        this.ledger = ledger;
        ledger.onProfileChange(who -> {
            if (who.isGroup()) players.values().forEach(this::refresh);
            else refresh(players.get(new Account(who.key()).playerId()));
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) { add(event.getPlayer()); }

    void add(Player player) {
        UUID id = player.getUniqueId();
        var session = new Session(player);
        if (players.putIfAbsent(id, session) != null) return;
        open(session, id);
        refresh(session);
    }

    private void open(Session session, UUID id) {
        session.ready = ledger.openPlayer(id, session.name);
        session.ready.whenComplete((done, error) -> {
            if (error != null) plugin.getLogger().log(Level.SEVERE, "无法开通钱包 " + id, error);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        var session = players.remove(event.getPlayer().getUniqueId());
        if (session != null) session.detach();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void changeWorld(PlayerChangedWorldEvent event) {
        var session = players.get(event.getPlayer().getUniqueId());
        if (session != null) {
            session.persisted = Map.of();
            session.apply();
            session.reload();
        }
    }

    boolean online(UUID id) { return players.containsKey(id); }
    boolean ready(UUID id) {
        Session session = players.get(id);
        if (session == null || session.ready == null) return false;
        // 登录时若遇到短暂断库，玩家下次主动执行命令时可重新开户。绝不自动重试扣款。
        if (session.ready.isCompletedExceptionally()) {
            open(session, id);
            refresh(session);
            return false;
        }
        return session.ready.state() == Future.State.SUCCESS;
    }

    List<String> names() { return players.values().stream().map(s -> s.name).sorted().toList(); }
    Player player(UUID id) {
        var session = players.get(id);
        return session == null ? null : session.player;
    }

    private void refresh(Session session) {
        if (session != null && plugin.isEnabled())
            session.player.getScheduler().run(plugin, task -> session.reload(), null);
    }

    @Override public CompletableFuture<Boolean> has(UUID id, String node) {
        return scheduled(id, session -> session.player.hasPermission(node));
    }

    @Override public CompletableFuture<Void> temporary(UUID id, String node, Boolean value) {
        return scheduled(id, session -> {
            String permission = node.toLowerCase(Locale.ROOT);
            if (value == null) session.temporary.remove(permission);
            else session.temporary.put(permission, value);
            session.apply();
            return null;
        });
    }

    private <T> CompletableFuture<T> scheduled(UUID id, Function<Session,T> operation) {
        var result = new CompletableFuture<T>();
        Runnable retired = () -> result.completeExceptionally(new IllegalStateException("玩家不在线"));
        Session session = players.get(id);
        if (session == null || !plugin.isEnabled() || session.player.getScheduler().run(plugin, task -> {
            if (players.get(id) != session) { retired.run(); return; }
            try { result.complete(operation.apply(session)); }
            catch (RuntimeException failure) { result.completeExceptionally(failure); }
        }, retired) == null) retired.run();
        return result;
    }

    void close() {
        ledger.onProfileChange(ignored -> {});
        players.values().forEach(Session::detach);
        players.clear();
    }

    private final class Session {
        private final Player player;
        private final String name;
        private final Map<String, Boolean> temporary = new HashMap<>();
        private Map<String, Boolean> persisted = Map.of();
        private PermissionAttachment attachment;
        private volatile CompletableFuture<Void> ready;
        private int version;

        Session(Player player) {
            this.player = player;
            this.name = player.getName();
        }

        void reload() {
            int request = ++version;
            UUID id = player.getUniqueId();
            String world = player.getWorld().getName();
            ledger.profiles().read(Subject.player(id), world).whenComplete((profile, error) -> {
                if (!plugin.isEnabled()) return;
                player.getScheduler().run(plugin, task -> {
                    if (players.get(id) != this || request != version || !player.getWorld().getName().equals(world)) return;
                    if (error != null) plugin.getLogger().log(Level.WARNING, "无法加载权限 " + id, error);
                    persisted = error == null ? profile.permissions() : Map.of();
                    apply();
                }, null);
            });
        }

        void apply() {
            detach();
            if (persisted.isEmpty() && temporary.isEmpty()) return;
            attachment = player.addAttachment(plugin);
            persisted.forEach(attachment::setPermission);
            temporary.forEach(attachment::setPermission);
        }

        void detach() {
            if (attachment != null) {
                attachment.remove();
                attachment = null;
            }
        }
    }
}
