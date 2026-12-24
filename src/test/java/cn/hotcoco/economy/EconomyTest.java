package cn.hotcoco.economy;

import cn.hotcoco.economy.api.*;
import cn.hotcoco.economy.config.Settings;
import cn.hotcoco.economy.storage.Ledger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class EconomyTest {
    @TempDir Path dir;
    Sqlite db;
    Economy economy;
    final Account a = Account.player(UUID.randomUUID());
    final Account b = Account.player(UUID.randomUUID());

    @BeforeEach void start() throws Exception {
        db = new Sqlite(dir.resolve("economy.db"));
        economy = Ledger.open(db, Settings.read(SettingsTest.defaults())).join();
        economy.openPlayer(a.playerId(), "Alice").join();
        economy.openPlayer(b.playerId(), "Bob").join();
    }

    @Test void reopeningAndRenamingKeepTheSameWallet() throws Exception {
        economy.openPlayer(a.playerId(), "Alicia").join();
        var restart = Ledger.open(db, Settings.read(SettingsTest.defaults())).join();
        assertEquals(a, restart.findPlayer("ALICIA").join().orElseThrow());
        assertTrue(restart.findPlayer("Alice").join().isEmpty());
        assertEquals(10000L, restart.balance(a, "coin").join());
        assertEquals(0L, restart.balance(a, "point").join());
    }

    @Test void onePaymentHasOneDurableReceiptEvenAfterRestart() throws Exception {
        var order = new Order(UUID.randomUUID(), Order.Kind.TRANSFER, a, b, "coin", 1205, "shop", "委托 #42");
        var first = economy.post(order).join();
        assertEquals(Receipt.Status.SUCCESS, first.status());
        assertEquals(8795, first.balance());
        assertEquals(11205, first.recipientBalance());
        var restart = Ledger.open(db, Settings.read(SettingsTest.defaults())).join();
        var replay = restart.post(order).join();
        assertTrue(replay.replayed());
        assertEquals(first, restart.receipt(order.id()).join().orElseThrow());
        assertEquals(8795L, restart.balance(a, "coin").join());
        assertEquals(11205L, restart.balance(b, "coin").join());
        var conflict = new Order(order.id(), Order.Kind.TRANSFER, a, b, "coin", 1206, "shop", "委托 #42");
        assertThrows(CompletionException.class, () -> restart.post(conflict).join());
    }

    @Test void twoPayersCannotOverdrawAndTheRecipientCanOptOut() {
        economy.preferences(b, false, true).join();
        assertEquals(Receipt.Status.DECLINED, pay(50).status());
        economy.preferences(b, true, false).join();
        assertFalse(economy.wallet(b).join().orElseThrow().notices());
        var first = CompletableFuture.supplyAsync(() -> pay(7000));
        var second = CompletableFuture.supplyAsync(() -> pay(7000));
        var results = java.util.Set.of(first.join().status(), second.join().status());
        assertEquals(java.util.Set.of(Receipt.Status.SUCCESS, Receipt.Status.INSUFFICIENT), results);
        assertEquals(3000L, economy.balance(a, "coin").join());
        assertEquals(17000L, economy.balance(b, "coin").join());
        assertEquals(b, economy.top("coin", 1).join().getFirst().account());
        assertEquals(1, economy.history(b, 1).join().size());
    }

    private Receipt pay(long amount) {
        return economy.post(new Order(UUID.randomUUID(), Order.Kind.TRANSFER, a, b, "coin", amount, "Alice", "付款")).join();
    }

    @Test void newAndRestoredCurrenciesReachOfflinePlayersWithoutResettingSavings() throws Exception {
        String original = SettingsTest.defaults();
        String extra = original + original.substring(original.indexOf("  point:"))
                .replace("point:", "medal:").replace("initial: '0'", "initial: '3'");
        var added = Ledger.open(db, Settings.read(extra)).join();
        assertEquals(3L, added.balance(a, "medal").join());
        added.post(new Order(UUID.randomUUID(), Order.Kind.DEPOSIT, a, null, "medal", 2, "event", "奖励")).join();
        Ledger.open(db, Settings.read(original)).join();
        assertEquals(5L, Ledger.open(db, Settings.read(extra)).join().balance(a, "medal").join());
    }

    @Test void sharedBankKeepsMembersAndCannotBeDeletedWithFunds() {
        var bank = Account.bank("market");
        var banks = economy.banks();
        banks.create("market", a.playerId()).join();
        assertTrue(banks.isOwner("market", a.playerId()).join());
        banks.member("market", b.playerId(), true).join();
        assertTrue(banks.isMember("market", b.playerId()).join());
        assertEquals(java.util.List.of("market"), banks.list(1).join());
        assertEquals(0L, economy.balance(bank, "coin").join());
        var deposit = new Order(UUID.randomUUID(), Order.Kind.TRANSFER, a, bank, "coin", 350, "shop", "购买");
        assertTrue(economy.post(deposit).join().success());
        assertFalse(banks.close("market").join());
        assertEquals(350L, economy.balance(bank, "coin").join());
        assertTrue(economy.post(new Order(UUID.randomUUID(), Order.Kind.TRANSFER, bank, b, "coin", 350, "shop", "结算")).join().success());
        assertTrue(banks.close("market").join());
        assertTrue(economy.wallet(bank).join().isEmpty());
        assertFalse(banks.isMember("market", b.playerId()).join());
    }

    @Test void worldPermissionsAndChatFieldsFollowThePlayersPrimaryGroup() throws Exception {
        var profiles = economy.profiles();
        var group = Subject.group("builder");
        var alice = Subject.player(a.playerId());
        profiles.permission(group, "", "plots.create", true).join();
        profiles.info(group, "", "prefix", "工匠").join();
        profiles.info(group, "", "level", "10").join();
        profiles.membership(a.playerId(), "", "builder", 20).join();
        profiles.permission(alice, "arena", "plots.create", false).join();
        profiles.info(alice, "arena", "suffix", "★").join();
        var view = Ledger.open(db, Settings.read(SettingsTest.defaults())).join().profiles();
        assertEquals(java.util.List.of("builder"), view.groups("").join());
        assertTrue(view.read(alice, "world").join().allows("plots.create"));
        var arena = view.read(alice, "arena").join();
        assertFalse(arena.allows("plots.create"));
        assertEquals("builder", arena.primaryGroup());
        assertEquals("工匠", arena.prefix());
        assertEquals("★", arena.suffix());
        assertEquals(10, arena.integer("level", 0));
        view.membership(a.playerId(), "", "builder", null).join();
        assertEquals("", view.read(alice, "world").join().prefix());
    }

    @Test void playersCanPayButOnlyOpsCanSetBalances() throws Exception {
        var commands = new cn.hotcoco.economy.command.WalletCommands(economy, Settings.read(SettingsTest.defaults()), id -> true);
        var player = new cn.hotcoco.economy.command.Caller(a, "Alice", "world",
                node -> !node.startsWith("hotcocoeconomy.admin"));
        var op = new cn.hotcoco.economy.command.Caller(null, "Console", null, node -> true);
        assertFalse(commands.suggest(player, java.util.List.of(""), java.util.List::of).contains("give"));
        assertTrue(commands.run(player, "give", "Bob", "50").join().text().contains("没有权限"));
        assertTrue(commands.run(player, "balance", "Bob", "point").join().text().contains("未公开"));
        assertTrue(commands.run(player, "pay", "Bob", "12.34").join().text().contains("87.66"));
        assertTrue(commands.run(player, "top").join().text().contains("112.34"));
        assertTrue(commands.run(op, "take", "Bob", "120").join().text().contains("余额不足"));
        assertTrue(commands.run(op, "set", "Bob", "0").join().text().contains("0.00"));
        assertTrue(commands.run(op, "give", "Bob", "20", "point").join().text().contains("20 积分"));
        assertTrue(commands.run(player, "pay", "Bob", "1", "point").join().text().contains("不允许"));
        assertTrue(commands.run(player, "settings", "receive", "off").join().text().contains("关闭"));
        assertFalse(economy.wallet(a).join().orElseThrow().accepts());
        assertEquals(0L, economy.balance(b,"coin").join());
    }

    @Test void fullRecipientWalletAndNumericOverflowNeverConsumeMoney() {
        var limit = economy.currencies().get("coin").maximum();
        var full = new Order(UUID.randomUUID(), Order.Kind.SET, b, null, "coin", limit, "op", "满额");
        assertTrue(economy.post(full).join().success());
        assertEquals(Receipt.Status.OVER_LIMIT, pay(1).status());
        var overflow = new Order(UUID.randomUUID(), Order.Kind.DEPOSIT, a, null, "coin", Long.MAX_VALUE, "op", "大额");
        assertEquals(Receipt.Status.OVER_LIMIT, economy.post(overflow).join().status());
        assertEquals(10000L, economy.balance(a, "coin").join());
        assertEquals(limit, economy.balance(b, "coin").join());
        assertThrows(IllegalArgumentException.class, () -> pay(-1));
        assertThrows(IllegalArgumentException.class, () -> pay(0));
        assertThrows(IllegalArgumentException.class, () -> new Order(UUID.randomUUID(), Order.Kind.TRANSFER, a, a, "coin", 1, "op", "自己"));
    }

    @Test void changedScaleOrLowerLimitCannotSilentlyChangeStoredCoins() throws Exception {
        String yaml = SettingsTest.defaults();
        assertThrows(CompletionException.class, () -> Ledger.open(db, Settings.read(yaml.replace("decimals: 2", "decimals: 3"))).join());
        String lower = yaml.replace("1000000000.00", "20.00").replace("1000000.00", "20.00").replace("100.00", "10.00");
        assertThrows(CompletionException.class, () -> Ledger.open(db, Settings.read(lower)).join());
        assertEquals(10000L, Ledger.open(db, Settings.read(yaml)).join().balance(a, "coin").join());
    }

    @Test void ambiguousNamesNeedUuidAndDoNotResolveToTheFirstAccount() {
        economy.openPlayer(b.playerId(), "alice").join();
        assertThrows(CompletionException.class, () -> economy.findPlayer("Alice").join());
        assertEquals(a, economy.findPlayer(a.playerId().toString()).join().orElseThrow());
    }

    @Test void aDatabaseFailureBeforeCommitRollsBackBothWalletsAndReceipt() {
        var order = new Order(UUID.randomUUID(), Order.Kind.TRANSFER, a, b, "coin", 325, "shop", "回滚验证");
        db.failNextCommit();
        assertThrows(CompletionException.class, () -> economy.post(order).join());
        assertEquals(10000L, economy.balance(a, "coin").join());
        assertEquals(10000L, economy.balance(b, "coin").join());
        assertTrue(economy.receipt(order.id()).join().isEmpty());
        assertTrue(economy.post(order).join().success());
        assertEquals(9675L, economy.balance(a, "coin").join());
    }

    @Test void aDisabledServiceWillNotTakeNewOrders() {
        Ledger ledger = (Ledger) economy;
        var staleBanks = economy.banks();
        var staleProfiles = economy.profiles();
        ledger.close();
        assertThrows(IllegalStateException.class, () -> pay(1));
        assertThrows(IllegalStateException.class, () -> staleBanks.create("stale", a.playerId()));
        assertThrows(IllegalStateException.class, () -> staleProfiles.permission(Subject.player(a.playerId()), "", "test", true));
    }

    @Test void playerHistoryIdentifiesTheOtherPartyAndNewcomersCanFindHelp() throws Exception {
        var commands = new cn.hotcoco.economy.command.WalletCommands(economy, Settings.read(SettingsTest.defaults()), id -> true);
        var alice = new cn.hotcoco.economy.command.Caller(a, "Alice", "world", node -> true);
        var bob = new cn.hotcoco.economy.command.Caller(b, "Bob", "world", node -> true);
        assertTrue(commands.run(alice).join().text().contains("/hotcoco economy help"));
        commands.run(alice, "pay", "Bob", "2.50").join();
        assertTrue(commands.run(alice, "history").join().text().contains("转给 Bob"));
        assertTrue(commands.run(bob, "history").join().text().contains("来自 Alice"));
    }
}
