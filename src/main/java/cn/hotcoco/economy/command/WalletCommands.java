package cn.hotcoco.economy.command;

import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.api.Currency;
import cn.hotcoco.economy.config.Settings;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

public final class WalletCommands {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final List<String> ACTIONS = List.of("balance", "list", "pay", "top", "settings", "history",
            "help", "give", "take", "set", "receipt");
    private final Economy economy;
    private final Settings config;
    private final Payments payments;

    public WalletCommands(Economy economy, Settings config, Predicate<UUID> online) {
        this.economy = economy;
        this.config = config;
        this.payments = new Payments(economy, config, online);
    }

    private static boolean permitted(Caller caller, String action) {
        if (!caller.allowed("use")) return false;
        return switch (action) {
            case "give", "take", "set", "receipt" -> caller.allowed("admin." + action);
            case "pay", "settings", "history" -> caller.player() != null && caller.allowed(action);
            case "top" -> caller.allowed("top");
            default -> true;
        };
    }

    public CompletableFuture<Reply> run(Caller caller, String... args) {
        try {
            String action = args.length == 0 ? (caller.player() == null ? "help" : "balance")
                    : args[0].toLowerCase(Locale.ROOT);
            if (!permitted(caller, action)) return reply("没有权限或需要玩家身份");
            return switch (action) {
                case "help" -> reply(help(caller));
                case "list" -> reply(list(caller));
                case "balance" -> balance(caller, args);
                case "top" -> top(caller, args);
                case "history" -> history(caller, args);
                case "settings" -> settings(caller, args);
                case "pay", "give", "take", "set" -> payments.change(caller, action, args);
                case "receipt" -> receipt(args);
                default -> args.length == 1 ? balance(caller, new String[]{"balance", args[0]})
                        : reply("请用 /money help 查看命令");
            };
        } catch (IllegalArgumentException bad) {
            return reply(bad.getMessage());
        }
    }

    private CompletableFuture<Reply> balance(Caller caller, String[] args) {
        if (args.length > 3) return reply("用法 /money balance [玩家或 @s] [币种]");
        boolean self = args.length < 2 || args[1].equals("@s") || args[1].equalsIgnoreCase(caller.name());
        boolean admin = caller.allowed("admin.inspect");
        if (!self && !admin && !caller.allowed("others")) return reply("没有权限查看其他人的余额");
        Currency selected = args.length == 3 ? config.currency(args[2]) : null;
        var account = self ? CompletableFuture.completedFuture(caller.requirePlayer()) : payments.resolve(args[1]);
        return account.thenCompose(economy::wallet).thenApply(result -> {
            Wallet wallet = result.orElseThrow(() -> new IllegalArgumentException("钱包尚未开通"));
            var lines = new StringJoiner("\n");
            for (Currency coin : economy.currencies().values()) {
                if (selected != null && !coin.equals(selected)) continue;
                if (self || admin || coin.publicBalance())
                    lines.add(coin.id() + " · " + coin.format(wallet.balances().get(coin.id())));
            }
            if (args.length == 0) lines.add("/money help · 查看转账、排行和设置");
            return new Reply(wallet.name() + " 的钱包\n" + (lines.length() == 0 ? "余额未公开" : lines.toString()));
        });
    }

    private String list(Caller caller) {
        var text = new StringJoiner("\n");
        text.add("币种 · 当前默认 " + economy.defaultCurrency(caller.world()).id());
        for (Currency c : economy.currencies().values()) {
            String rule = c.transferable() ? "可转 " + c.format(c.minimumPayment()) + " 至 " + c.format(c.maximumPayment())
                    : "不可互转";
            text.add(c.id() + " · " + c.name() + " · " + rule + (c.ranked() ? " · 可排行" : ""));
        }
        return text.toString();
    }

    private CompletableFuture<Reply> top(Caller caller, String[] args) {
        if (args.length > 3) return reply("用法 /money top [币种] [页码]");
        boolean pageOnly = args.length == 2 && args[1].matches("[0-9]+");
        Currency coin = args.length < 2 || pageOnly ? economy.defaultCurrency(caller.world()) : config.currency(args[1]);
        int page = args.length == 3 || pageOnly ? page(args[args.length - 1]) : 1;
        return economy.top(coin.id(), page).thenApply(rows -> {
            var text = new StringJoiner("\n").add(coin.name() + " 排行榜 · 第 " + page + " 页");
            int n = (page - 1) * config.pageSize();
            for (var row : rows) text.add("#" + (++n) + "  " + row.name() + "  " + coin.format(row.amount()));
            if (rows.isEmpty()) text.add("这一页还没有玩家");
            return new Reply(text.toString());
        });
    }

    private CompletableFuture<Reply> settings(Caller caller, String[] args) {
        Account player = caller.requirePlayer();
        if (args.length == 1) return economy.wallet(player).thenApply(found -> {
            var wallet = found.orElseThrow(() -> new IllegalArgumentException("钱包尚未开通"));
            return new Reply("接收转账 " + state(wallet.accepts()) + " · 到账提醒 " + state(wallet.notices())
                    + "\n/money settings <receive|notify> <on|off>");
        });
        if (args.length != 3 || !Set.of("receive", "notify").contains(args[1]) || !Set.of("on", "off").contains(args[2]))
            return reply("用法 /money settings <receive|notify> <on|off>");
        boolean enabled = args[2].equals("on");
        boolean receive = args[1].equals("receive");
        return economy.preferences(player, receive ? enabled : null, receive ? null : enabled)
                .thenApply(done -> new Reply((receive ? "接收玩家转账" : "到账提醒") + "已" + state(enabled)));
    }

    private CompletableFuture<Reply> history(Caller caller, String[] args) {
        if (args.length > 2) return reply("用法 /money history [页码]");
        int page = args.length == 2 ? page(args[1]) : 1;
        Account player = caller.requirePlayer();
        return economy.history(player, page).thenApply(rows -> {
            var text = new StringJoiner("\n").add("收支明细 · 第 " + page + " 页");
            for (var entry : rows) {
                Receipt row = entry.receipt();
                Order order = row.order();
                boolean incoming = player.equals(order.recipient());
                long delta = incoming ? order.amount() : row.balance() - row.previous();
                String detail = order.kind() == Order.Kind.TRANSFER
                        ? (incoming ? "来自 " : "转给 ") + entry.counterparty() : label(order.kind());
                text.add(TIME.format(Instant.ofEpochMilli(row.timestamp())) + "  " + (delta > 0 ? "+" : "")
                        + amount(order.currency(), delta) + "  " + detail + "  " + order.id());
            }
            return new Reply(rows.isEmpty() ? "本页还没有收支记录" : text.toString());
        });
    }

    private CompletableFuture<Reply> receipt(String[] args) {
        if (args.length != 2) return reply("用法 /money receipt <完整流水号>");
        UUID id;
        try { id = UUID.fromString(args[1]); }
        catch (IllegalArgumentException bad) { return reply("请复制完整的流水号"); }
        return economy.receipt(id).thenApply(found -> {
            if (found.isEmpty()) return new Reply("暂未查到流水，请稍后再核对");
            Receipt row = found.get();
            Order order = row.order();
            return new Reply(TIME.format(Instant.ofEpochMilli(row.timestamp())) + " · "
                    + (row.success() ? "已入账" : "已拒绝") + " · " + order.actor() + " · " + order.reason()
                    + "\n" + label(order.kind()) + " " + amount(order.currency(), order.amount())
                    + "\n" + order.account().key() + (order.recipient() == null ? "" : " → " + order.recipient().key())
                    + "\n操作账户 " + amount(order.currency(), row.previous()) + " → " + amount(order.currency(), row.balance()));
        });
    }

    private String amount(String currency, long value) {
        Currency unit = economy.currencies().get(currency);
        return unit == null ? value + " 最小单位 (" + currency + ")" : unit.format(value);
    }

    private static String label(Order.Kind kind) {
        return switch (kind) {
            case TRANSFER -> "转账";
            case DEPOSIT -> "发放";
            case WITHDRAW -> "扣除";
            case SET -> "设定";
        };
    }

    private static int page(String text) {
        try { return Integer.parseInt(text); }
        catch (NumberFormatException wrong) { throw new IllegalArgumentException("页码应为整数"); }
    }

    private static String state(boolean value) { return value ? "开启" : "关闭"; }
    private static CompletableFuture<Reply> reply(String text) { return CompletableFuture.completedFuture(new Reply(text)); }

    private String help(Caller caller) {
        var text = new StringJoiner("\n").add("/money balance [玩家或 @s] [币种] · 查余额")
                .add("/money list · 币种和转账额度");
        if (permitted(caller, "pay")) text.add("/pay <玩家> <金额> [币种] · 转账");
        if (permitted(caller, "top")) text.add("/money top [币种] [页码] · 排行榜");
        if (permitted(caller, "settings")) text.add("/money settings · 收款和通知设置");
        if (permitted(caller, "history")) text.add("/money history [页码] · 我的收支");
        for (String action : List.of("give", "take", "set"))
            if (permitted(caller, action)) text.add("/money " + action + " <玩家> <金额> [币种] · "
                    + switch (action) { case "give" -> "发钱"; case "take" -> "扣钱"; default -> "设定余额"; });
        if (permitted(caller, "receipt")) text.add("/money receipt <流水号> · 核对交易");
        return text.toString();
    }

    public List<String> suggest(Caller caller, List<String> args, Collection<String> names) {
        if (args.size() <= 1) return ACTIONS.stream().filter(a -> permitted(caller, a)).toList();
        String action = args.getFirst().toLowerCase(Locale.ROOT);
        if (!permitted(caller, action)) return List.of();
        if (action.equals("settings")) return switch (args.size()) {
            case 2 -> List.of("receive", "notify");
            case 3 -> List.of("on", "off");
            default -> List.of();
        };
        if (action.equals("top") && args.size() == 2)
            return economy.currencies().values().stream().filter(Currency::ranked).map(Currency::id).toList();
        if (Set.of("balance", "pay", "give", "take", "set").contains(action)) {
            if (args.size() == 2) return action.equals("balance") && !caller.allowed("others")
                    && !caller.allowed("admin.inspect") ? List.of("@s") : List.copyOf(names);
            if (args.size() == (action.equals("balance") ? 3 : 4))
                return economy.currencies().values().stream().filter(c -> !action.equals("pay") || c.transferable())
                        .map(Currency::id).toList();
        }
        return List.of();
    }
}
