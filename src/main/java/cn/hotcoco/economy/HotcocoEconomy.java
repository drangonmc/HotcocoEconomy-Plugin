package cn.hotcoco.economy;

import cn.hotcoco.api.HotcocoAPI;
import cn.hotcoco.api.command.HotcocoCommand;
import cn.hotcoco.api.command.Registration;
import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.command.*;
import cn.hotcoco.economy.config.Settings;
import cn.hotcoco.economy.storage.Ledger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

/** 只处理 Lophine 生命周期、指令入口和消息调度。 */
public final class HotcocoEconomy extends JavaPlugin implements Listener, HotcocoCommand {
    private Settings config;
    private Registration registration;
    private OnlinePlayers players;
    private Ledger ledger;
    private volatile WalletCommands commands;

    @Override public void onEnable() {
        try {
            saveDefaultConfig();
            config = Settings.read(Files.readString(getDataFolder().toPath().resolve("config.yml")));
            HotcocoAPI api = getServer().getServicesManager().load(HotcocoAPI.class);
            if (api == null || !getServer().getPluginManager().isPluginEnabled("HotcocoAPI"))
                throw new IllegalStateException("请先安装并启用 HotcocoAPI 0.2.0");
            var db = api.databases(this).sql();
            if (!db.enabled()) throw new IllegalStateException("HotcocoAPI 的默认数据库未启用");
            registration = api.commands().register(this, "economy", "钱包、转账和排行榜", "hotcocoeconomy.use", this);
            getServer().getPluginManager().registerEvents(this, this);
            Ledger.open(db, config).whenComplete((service, error) -> {
                if (!isEnabled()) return;
                getServer().getGlobalRegionScheduler().execute(this, () -> {
                    if (!isEnabled()) return;
                    if (error != null) { fail(error); return; }
                    try { publish(service); }
                    catch (RuntimeException failure) { fail(failure); }
                });
            });
        } catch (IOException | RuntimeException error) {
            fail(error);
        }
    }

    private void publish(Ledger service) {
        ledger = service;
        players = new OnlinePlayers(this, service);
        getServer().getPluginManager().registerEvents(players, this);
        for (Player player : getServer().getOnlinePlayers())
            player.getScheduler().run(this, task -> players.add(player), null);
        commands = new WalletCommands(ledger, config, players::online);
        var registry = getServer().getServicesManager();
        registry.register(OnlinePermissions.class, players, this, ServicePriority.Normal);
        registry.register(Economy.class, ledger, this, ServicePriority.Normal);
        getLogger().info("经济服务就绪，已启用 " + config.currencies().size() + " 个币种。输入 /money help 查看命令。");
    }

    private void fail(Throwable failure) {
        getLogger().log(Level.SEVERE, "钱包未能启动，请核对配置和 /hotcoco api status", cause(failure));
        getServer().getPluginManager().disablePlugin(this);
    }

    @EventHandler public void dependencyStopped(PluginDisableEvent event) {
        if (event.getPlugin().getName().equals("HotcocoAPI") && isEnabled())
            getServer().getPluginManager().disablePlugin(this);
    }

    @Override public void onDisable() {
        commands = null;
        if (registration != null) registration.close();
        getServer().getServicesManager().unregisterAll(this);
        if (ledger != null) ledger.close();
        if (players != null) players.close();
    }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        execute(sender, expand(cmd, args));
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        String prefix = args.length > 0 ? args[args.length - 1].toLowerCase(Locale.ROOT) : "";
        return suggest(sender, expand(cmd, args)).stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    private static List<String> expand(Command cmd, String[] args) {
        var result = new ArrayList<String>();
        if (cmd.getName().equals("pay")) result.add("pay");
        if (cmd.getName().equals("baltop")) result.add("top");
        Collections.addAll(result, args);
        return result;
    }

    private static Caller caller(CommandSender sender) {
        if (sender instanceof Player player)
            return new Caller(Account.player(player.getUniqueId()), player.getName(),
                    player.getWorld().getName(), player::hasPermission);
        return new Caller(null, sender.getName(), null, sender::hasPermission);
    }

    @Override public List<String> suggest(CommandSender sender, List<String> args) {
        var router = commands;
        if (router == null) return List.of();
        return router.suggest(caller(sender), args, args.size() == 2 ? players.names() : List.of());
    }

    @Override public void execute(CommandSender sender, List<String> args) {
        var router = commands;
        if (router == null) { send(sender, "正在准备钱包，请稍候"); return; }
        Caller who = caller(sender);
        if (who.player() != null && !players.ready(who.player().playerId())) {
            send(sender, "钱包尚未就绪，请稍后再试。持续失败请联系服主。");
            return;
        }
        router.run(who, args.toArray(String[]::new)).whenComplete((reply, error) -> {
            if (error != null) {
                Throwable reason = cause(error);
                if (reason instanceof IllegalArgumentException) send(sender, reason.getMessage());
                else {
                    getLogger().log(Level.WARNING, "处理钱包指令失败", reason);
                    send(sender, reason instanceof Unconfirmed ? reason.getMessage()
                            : "钱包暂时不可用，请管理员查看 /hotcoco api status");
                }
                return;
            }
            send(sender, reply.text());
            Account target = reply.target();
            if (!isEnabled() || target == null || target.equals(who.player()) || !players.online(target.playerId())) return;
            ledger.wantsNotices(target).thenAccept(enabled -> {
                if (!enabled) return;
                Player recipient = players.player(target.playerId());
                if (recipient != null) send(recipient, reply.notice());
            });
        });
    }

    private static Throwable cause(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        return error;
    }

    private void send(CommandSender target, String text) {
        if (!isEnabled()) return;
        Component message = Component.text("[" + config.prefix() + "] ", NamedTextColor.GOLD)
                .append(Component.text(text, NamedTextColor.WHITE));
        Runnable deliver = () -> ((Audience) target).sendMessage(message);
        if (target instanceof Player player) player.getScheduler().run(this, task -> deliver.run(), null);
        else getServer().getGlobalRegionScheduler().execute(this, deliver);
    }
}
