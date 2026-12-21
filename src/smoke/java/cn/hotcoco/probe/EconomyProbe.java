package cn.hotcoco.probe;

import cn.hotcoco.economy.api.*;
import org.bukkit.command.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** 只用于一次性测试服。和真实接入方一样，不引用任何实现类。 */
public final class EconomyProbe extends JavaPlugin {
    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        var api = getServer().getServicesManager().load(Economy.class);
        if (api == null || args.length != 1) throw new IllegalStateException("经济服务尚未就绪或缺少参数");
        if (args[0].equals("race") || args[0].equals("permissions")) {
            var check = args[0].equals("race") ? concurrentPayments(api) : permissions();
            check.whenComplete((done, err) -> {
                if (err == null) getLogger().info("PROBE PASS " + args[0]);
                else getLogger().log(Level.SEVERE, "PROBE FAIL", err);
            });
            return true;
        }
        var a = Account.player(UUID.fromString("68c97f88-e935-432a-ac45-471df327915d"));
        var b = Account.player(UUID.fromString("b5616c02-ca22-410d-b461-15b8129b1e50"));
        var order = new Order(UUID.fromString("864c3853-1b62-4037-848c-459ee86e985e"),
                Order.Kind.TRANSFER, a, b, "coin", 625, getName(), "买入");
        CompletableFuture<?> task = switch (args[0]) {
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
        task.thenCompose(done -> api.balance(a, "coin")).thenAccept(value -> check(value == 9375L))
                .thenCompose(done -> api.balance(b, "coin")).thenAccept(value -> check(value == 10625L))
                .thenCompose(done -> api.history(b, 1)).thenAccept(history -> check(history.size() == 1))
                .thenCompose(done -> api.banks().isMember("shop", b.playerId())).thenAccept(EconomyProbe::check)
                .thenCompose(done -> api.profiles().read(Subject.player(b.playerId()), "world"))
                .thenAccept(profile -> check(profile.prefix().equals("店主")))
                .whenComplete((done, err) -> {
                    if (err == null) getLogger().info("PROBE PASS " + args[0]);
                    else getLogger().log(Level.SEVERE, "PROBE FAIL", err);
                });
        return true;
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
