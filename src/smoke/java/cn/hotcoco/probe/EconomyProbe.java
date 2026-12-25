package cn.hotcoco.probe;

import cn.hotcoco.api.HotcocoAPI;
import cn.hotcoco.api.command.HelpTopic;
import cn.hotcoco.api.command.HotcocoCommand;
import cn.hotcoco.api.command.Registration;
import cn.hotcoco.economy.api.*;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** 只用于一次性测试服。和真实接入方一样，不引用任何实现类。 */
public final class EconomyProbe extends JavaPlugin implements HotcocoCommand {
    private static final List<String> ACTIONS = List.of("first", "restart", "race", "permissions", "commands", "disable");
    private static final String PERMISSION = "economyprobe.admin";
    private static final List<String> SHORTCUTS = List.of("money", "bal", "balance", "eco", "pay",
            "pay_coco", "baltop", "top", "settings", "history", "take", "set", "receipt");
    private Registration registration;

    @Override public void onEnable() {
        var api = getServer().getServicesManager().load(HotcocoAPI.class);
        if (api == null || !getServer().getPluginManager().isPluginEnabled("HotcocoAPI")
                || !getServer().getPluginManager().isPluginEnabled("HotcocoEconomy")) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        registration = api.commands().register(this, "economyprobe", "仅供测试服控制台验收", PERMISSION, this);
    }

    @Override public void onDisable() {
        if (registration != null) registration.close();
    }

    private boolean allowed(CommandSender sender) {
        return sender instanceof ConsoleCommandSender && sender.hasPermission(PERMISSION);
    }

    @Override public String helpTitle() { return "经济插件验收"; }

    @Override public List<HelpTopic> help() {
        return ACTIONS.stream().map(action -> HelpTopic.command(action, switch (action) {
            case "first" -> "在空库建立测试账目";
            case "restart" -> "核对重启后的余额";
            case "race" -> "检查并发扣款";
            case "permissions" -> "检查在线玩家权限";
            case "commands" -> "核对钱包命令和补全";
            case "disable" -> "停用经济插件并核对撤销";
            default -> throw new IllegalArgumentException(action);
        }).category("验收").permission(PERMISSION).when(ConsoleCommandSender.class::isInstance).build()).toList();
    }

    @Override public void execute(CommandSender sender, List<String> args) {
        if (!allowed(sender) || args.size() != 1 || !ACTIONS.contains(args.getFirst())) return;
        String action = args.getFirst();
        var api = getServer().getServicesManager().load(Economy.class);
        if (api == null) throw new IllegalStateException("经济服务尚未就绪");
        switch (action) {
            case "commands" -> verifyCommands();
            case "disable" -> {
                try { verifyDisabled(); }
                catch (AssertionError | LinkageError failure) {
                    getLogger().log(Level.SEVERE, "PROBE FAIL disable", failure);
                }
            }
            case "race" -> report(action, concurrentPayments(api));
            case "permissions" -> report(action, permissions());
            default -> report(action, purchase(api, action));
        }
    }

    private void report(String action, CompletableFuture<?> task) {
        task.whenComplete((done, err) -> {
            if (err == null) getLogger().info("PROBE PASS " + action);
            else getLogger().log(Level.SEVERE, "PROBE FAIL " + action, err);
        });
    }

    private PluginCommand root() {
        return Objects.requireNonNull(getServer().getPluginCommand("hotcoco"));
    }

    private List<String> complete(String... args) {
        return root().tabComplete(getServer().getConsoleSender(), "hotcoco", args);
    }

    private void verifyCommands() {
        check(root().getPlugin().getName().equals("HotcocoAPI"));
        check(complete("eco").stream().filter("economy"::equals).count() == 1);
        check(complete("Economy", "Gi").equals(List.of("give")));
        check(complete("economy", "pay", "").isEmpty());
        check(complete("economy", "top", "").equals(List.of("coin")));
        check(complete("economy", "set", "ShopBuyer", "1", "po").equals(List.of("point")));
        var map = getServer().getCommandMap();
        for (String name : SHORTCUTS) {
            var command = Objects.requireNonNull(map.getCommand(name), name);
            check(command == map.getCommand("hotcocoeconomy:" + name));
        }
        for (String reserved : List.of("help", "give", "list", "hotcoco", "economyprobe"))
            check(map.getCommand("hotcocoeconomy:" + reserved) == null);
        check(complete("economy", "help", "se").containsAll(List.of("search", "set")));
        var bridge = getServer().getServicesManager().load(HotcocoAPI.class);
        try (var unexpected = bridge.commands().register(this, "EcOnOmY", "重复注册检查", PERMISSION, this)) {
            throw new AssertionError("重名不应注册成功");
        } catch (IllegalArgumentException expected) {
            check(complete("economy", "gi").equals(List.of("give")));
        }
        getLogger().info("PROBE PASS commands root=HotcocoAPI shortcuts=13 duplicate=rejected tab=filtered");
    }

    private void verifyDisabled() {
        var manager = getServer().getPluginManager();
        // 停用后服务提供方的类加载器已卸载，先保存两个服务类型再核对注销结果。
        var wallets = Economy.class;
        var permissions = OnlinePermissions.class;
        var services = getServer().getServicesManager();
        check(services.load(wallets) != null && services.load(permissions) != null);
        manager.disablePlugin(Objects.requireNonNull(manager.getPlugin("HotcocoEconomy")));
        check(!complete("").contains("economy"));
        check(complete("economy", "").isEmpty());
        check(complete("api", "sta").equals(List.of("status")));
        for (String name : SHORTCUTS) {
            check(getServer().getCommandMap().getCommand(name) == null);
            check(getServer().getCommandMap().getCommand("hotcocoeconomy:" + name) == null);
        }
        check(services.load(wallets) == null);
        check(services.load(permissions) == null);
        getLogger().info("PROBE PASS disable economy=removed api=available");
    }

    private CompletableFuture<Void> purchase(Economy api, String action) {
        var a = Account.player(UUID.fromString("68c97f88-e935-432a-ac45-471df327915d"));
        var b = Account.player(UUID.fromString("b5616c02-ca22-410d-b461-15b8129b1e50"));
        var order = new Order(UUID.fromString("864c3853-1b62-4037-848c-459ee86e985e"),
                Order.Kind.TRANSFER, a, b, "coin", 625, getName(), "买入");
        CompletableFuture<?> task = switch (action) {
            case "first" -> api.openPlayer(a.playerId(), "ShopBuyer")
                    .thenCompose(done -> api.openPlayer(b.playerId(), "ShopSeller"))
                    .thenCompose(done -> {
                        var payments = new CompletableFuture<?>[16];
                        for (int i = 0; i < payments.length; i++)
                            payments[i] = api.post(order).thenAccept(r -> check(r.success()));
                        return CompletableFuture.allOf(payments);
                    })
                    .thenCompose(done -> api.banks().create("shop", a.playerId()))
                    .thenCompose(done -> api.banks().member("shop", b.playerId(), true))
                    .thenCompose(done -> api.profiles().info(Subject.group("merchant"), "", "prefix", "店主"))
                    .thenCompose(done -> api.profiles().membership(b.playerId(), "", "merchant", 1));
            case "restart" -> api.post(order).thenAccept(r -> check(r.replayed()));
            default -> throw new IllegalArgumentException();
        };
        return task.thenCompose(done -> api.balance(a, "coin")).thenAccept(value -> check(value == 9375L))
                .thenCompose(done -> api.balance(b, "coin")).thenAccept(value -> check(value == 10625L))
                .thenCompose(done -> api.history(b, 1)).thenAccept(history -> check(history.size() == 1))
                .thenCompose(done -> api.banks().isMember("shop", b.playerId())).thenAccept(EconomyProbe::check)
                .thenCompose(done -> api.profiles().read(Subject.player(b.playerId()), "world"))
                .thenAccept(profile -> check(profile.prefix().equals("店主")));
    }

    private CompletableFuture<Void> concurrentPayments(Economy api) {
        var payer = Account.player(UUID.randomUUID());
        var target = Account.player(UUID.randomUUID());
        return api.openPlayer(payer.playerId(), "Race" + payer.key().substring(2, 10))
                .thenCompose(done -> api.openPlayer(target.playerId(), "Race" + target.key().substring(2, 10)))
                .thenCompose(done -> {
                    var attempts = new java.util.ArrayList<CompletableFuture<Receipt>>();
                    for (int n = 0; n < 32; n++) {
                        attempts.add(api.post(new Order(UUID.randomUUID(), Order.Kind.TRANSFER,
                                payer, target, "coin", 1000L, getName(), "并发支付")));
                    }
                    return CompletableFuture.allOf(attempts.toArray(CompletableFuture[]::new)).thenRun(() -> {
                        long paid = attempts.stream().filter(p -> p.resultNow().success()).count();
                        long declined = attempts.stream().filter(p -> p.resultNow().status() == Receipt.Status.INSUFFICIENT).count();
                        check(paid == 10 && declined == 22);
                        getLogger().info("RACE paid=" + paid + " declined=" + declined);
                    });
                })
                .thenCompose(done -> api.balance(payer, "coin")).thenAccept(value -> check(value == 0L))
                .thenCompose(done -> api.balance(target, "coin")).thenAccept(value -> check(value == 20000L));
    }

    private CompletableFuture<Void> permissions() {
        var online = getServer().getServicesManager().load(OnlinePermissions.class);
        var player = getServer().getPlayerExact("CocoaAlice");
        var id = player.getUniqueId();
        String node = "hotcocoeconomy.pay";
        return online.has(id, node).thenAccept(EconomyProbe::check)
                .thenCompose(done -> online.temporary(id, node, false))
                .thenCompose(done -> online.has(id, node)).thenAccept(allowed -> check(!allowed))
                .thenCompose(done -> online.temporary(id, node, null))
                .thenCompose(done -> online.has(id, node)).thenAccept(EconomyProbe::check);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("经济服务返回结果有误");
    }
}
