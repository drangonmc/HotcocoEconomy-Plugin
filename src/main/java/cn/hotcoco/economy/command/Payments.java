package cn.hotcoco.economy.command;

import cn.hotcoco.economy.UserInputException;
import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.api.Currency;
import cn.hotcoco.economy.config.Settings;

import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;

record Payments(Economy economy, Settings settings, Predicate<UUID> online) {
    CompletableFuture<Reply> change(Caller caller, String action, String[] args) {
        if (args.length < 3 || args.length > 4)
            throw new UserInputException("用法 " + WalletCommands.ROOT + " " + action + " <玩家> <金额> [币种]");
        Order.Kind kind = switch (action) {
            case "pay" -> Order.Kind.TRANSFER;
            case "give" -> Order.Kind.DEPOSIT;
            case "take" -> Order.Kind.WITHDRAW;
            case "set" -> Order.Kind.SET;
            default -> throw new NoSuchElementException(action);
        };
        boolean transfer = kind == Order.Kind.TRANSFER;
        if (transfer) caller.requirePlayer();
        Currency coin = args.length == 4 ? settings.currency(args[3]) : economy.defaultCurrency(caller.world());
        long amount;
        try { amount = coin.parse(args[2]); }
        catch (IllegalArgumentException invalid) { throw new UserInputException(invalid.getMessage()); }
        if (amount == 0 && kind != Order.Kind.SET)
            throw new UserInputException("请填写大于零的金额");
        if (transfer && !coin.transferable())
            throw new UserInputException("这个币种不允许玩家互转");
        if (transfer && (amount < coin.minimumPayment() || amount > coin.maximumPayment()))
            throw new UserInputException("每笔可转 " + coin.format(coin.minimumPayment()) + " 至 "
                    + coin.format(coin.maximumPayment()));
        return resolve(args[1]).thenCompose(target -> {
            if (transfer && target.equals(caller.player())) throw new UserInputException("不能给自己转账");
            if (transfer && !settings.offlinePay() && !online.test(target.playerId()))
                throw new UserInputException("服主已关闭离线转账");
            String actor = caller.player() == null ? "console/" + caller.name()
                    : caller.name() + "/" + caller.player().playerId();
            var order = new Order(UUID.randomUUID(), kind, transfer ? caller.player() : target,
                    transfer ? target : null, coin.id(), amount, actor, WalletCommands.ROOT + " " + action);
            return economy.post(order).handle((receipt, error) -> {
                if (error != null) throw new CompletionException(new Unconfirmed(order.id(), error));
                return display(receipt, caller.name(), args[1], target, coin);
            });
        });
    }

    CompletableFuture<Account> resolve(String input) {
        return economy.findPlayer(input).thenApply(found -> found.orElseThrow(() ->
                new UserInputException("未找到这个玩家，请确认对方已进过服，或改用完整 UUID")));
    }

    private static Reply display(Receipt receipt, String sender, String name, Account target, Currency coin) {
        if (!receipt.success()) return new Reply(switch (receipt.status()) {
            case INSUFFICIENT -> "余额不足，没有扣款";
            case OVER_LIMIT -> "超过钱包上限 " + coin.format(coin.maximum()) + "，余额未变";
            case DISABLED -> "这个币种不允许玩家互转";
            case DECLINED -> "对方已关闭收款";
            case OUT_OF_RANGE -> "超过单笔转账范围";
            case NOT_FOUND -> "账户尚未开通";
            case SUCCESS -> throw new IllegalStateException();
        });
        Order order = receipt.order();
        String amount = coin.format(order.amount());
        String remaining = coin.format(receipt.balance());
        String id = "\n流水号 " + order.id();
        if (order.kind() == Order.Kind.TRANSFER)
            return new Reply("已转给 " + name + " " + amount + "，余额 " + remaining + id,
                    target, "收到 " + sender + " 转来的 " + amount + "，余额 " + coin.format(receipt.recipientBalance()));
        String change = switch (order.kind()) {
            case DEPOSIT -> "发放 " + amount;
            case WITHDRAW -> "扣除 " + amount;
            case SET -> "设定余额";
            default -> throw new IllegalStateException();
        };
        String result = change + "，" + coin.format(receipt.previous()) + " → " + remaining;
        return new Reply(name + " · " + result + id, target, "管理员" + result);
    }
}
