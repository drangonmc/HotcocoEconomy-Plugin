package cn.hotcoco.economy;

import cn.hotcoco.economy.api.Account;
import cn.hotcoco.economy.command.WalletAction;
import cn.hotcoco.economy.command.Shortcut;
import cn.hotcoco.economy.command.Caller;
import cn.hotcoco.economy.command.WalletCommands;
import cn.hotcoco.economy.config.Settings;
import cn.hotcoco.economy.storage.Ledger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CommandContractTest {
    private static final String ROOT = "/hotcoco economy";
    private static final List<String> NAMES = List.of("Alice", "Bob");
    private final Account alice = Account.player(UUID.randomUUID());
    private final Account bob = Account.player(UUID.randomUUID());
    private final Caller op = new Caller(alice, "Alice", "world", node -> true);
    private Ledger ledger;
    private WalletCommands commands;

    @BeforeEach void prepare(@TempDir Path folder) throws Exception {
        Settings settings = Settings.read(SettingsTest.defaults());
        ledger = Ledger.open(new Sqlite(folder.resolve("test.db")), settings).join();
        ledger.openPlayer(alice.playerId(), "Alice").join();
        ledger.openPlayer(bob.playerId(), "Bob").join();
        commands = new WalletCommands(ledger, settings, id -> true);
    }

    private Caller player(String... grants) {
        Set<String> permissions = Set.of(grants);
        return new Caller(alice, "Alice", "world",
                node -> permissions.contains(node.substring("hotcocoeconomy.".length())));
    }

    private String run(Caller who, String... args) { return commands.run(who, args).join().text(); }
    private List<String> tab(Caller who, String... args) { return commands.suggest(who, List.of(args), () -> NAMES); }

    @Test void onlyTheApiOwnsTheRootInBothPluginDescriptors() throws IOException {
        for (String module : List.of("main", "smoke")) {
            var descriptor = Path.of("src", module, "resources", "plugin.yml");
            Map<String,Object> plugin = new Yaml().load(Files.readString(descriptor));
            assertFalse(plugin.containsKey("commands"), module);
            assertTrue(((List<?>) plugin.get("depend")).contains("HotcocoAPI"));
            assertEquals(true, plugin.get("folia-supported"));
            assertEquals("26.3", plugin.get("api-version"));
        }
    }

    @Test void allHelpAndUsageHintsUseTheSameRoot() {
        assertEquals(Set.of("balance", "list", "pay", "top", "settings", "history", "give", "take", "set", "receipt"),
                WalletAction.topics().stream().map(topic -> topic.name()).collect(java.util.stream.Collectors.toSet()));
        for (var topic : WalletAction.topics()) {
            assertFalse(topic.summary().isBlank());
            assertFalse(topic.details().isBlank());
            assertFalse(topic.permission().isBlank());
            if (!topic.name().equals("list")) assertFalse(topic.arguments().isBlank());
        }
        for (String action : List.of("pay", "give", "take", "set", "receipt"))
            assertTrue(run(op, action).contains(ROOT + " " + action));
        assertTrue(run(op, "settings").contains(ROOT + " settings"));
        assertTrue(run(op, "top", "missing").contains(ROOT + " list"));
        assertTrue(run(op, "unknown", "extra").contains(ROOT + " help"));
        assertTrue(run(op, "history", "1", "2").contains(ROOT + " history"));
        assertTrue(run(op, "balance", "Bob", "coin", "extra").contains(ROOT + " balance"));
    }

    @Test void partialGrantsAgreeAcrossHelpExecutionAndTab() {
        var limited = player("use", "admin.give");
        var blocked = player("admin.give", "pay");
        assertTrue(tab(blocked, "").isEmpty());
        assertTrue(run(blocked, "give", "Bob", "1").contains("没有权限"));
        assertTrue(tab(limited, "give", "").contains("Bob"));
        assertTrue(WalletAction.GIVE.allowed(limited));
        for (String action : List.of("set", "take", "receipt", "pay", "history", "top", "settings")) {
            assertFalse(tab(limited, "").contains(action));
            assertTrue(tab(limited, action, "").isEmpty());
            assertFalse(WalletAction.find(action).allowed(limited));
            assertTrue(run(limited, action, "Bob", "8").contains("没有权限"));
        }
        assertEquals(10000, ledger.balance(bob, "coin").join());
        assertTrue(run(limited, "GIVE", "Bob", "1").contains("101.00"));
    }

    @Test void suggestionsDoNotReadStorageOrLoadNamesForForbiddenActions() {
        ledger.close();
        var viewer = player("use", "others", "top");
        assertEquals(List.of("coin"), tab(viewer, "top", ""));
        assertEquals(List.of("coin"), tab(viewer, "balance", "Bob", ""));
        assertTrue(commands.suggest(viewer, List.of("give", ""),
                () -> fail("没有权限时不应收集在线玩家")).isEmpty());
    }

    @Test void newAndHistoricalReceiptsDisplayOnePathAndKeepTheirOriginalReason() {
        run(op, "give", "Bob", "5");
        var issued = ledger.history(bob, 1).join().getFirst().receipt().order();
        assertEquals(ROOT + " give", issued.reason());
        assertTrue(run(op, "receipt", issued.id().toString()).contains(ROOT + " give"));
        UUID legacy = UUID.randomUUID();
        var old = new cn.hotcoco.economy.api.Order(legacy, cn.hotcoco.economy.api.Order.Kind.TRANSFER,
                alice, bob, "coin", 5, "Alice", "/" + "pay");
        ledger.post(old).join();
        assertTrue(run(op, "receipt", legacy.toString()).contains(ROOT + " pay"));
        assertEquals(old, ledger.receipt(legacy).join().orElseThrow().order());
        assertTrue(ledger.post(old).join().replayed());
    }

    @Test void noOtherPlayerOrPrivateCurrencyLeaksThroughCompletion() {
        var selfOnly = player("use");
        assertEquals(List.of("@s"), tab(selfOnly, "balance", ""));
        assertTrue(tab(selfOnly, "balance", "Bob", "").isEmpty());
        assertTrue(run(selfOnly, "Bob").contains("没有权限"));
        assertFalse(run(selfOnly, "balance", "@s", "coin", "extra").contains("玩家或"));
        var viewer = player("use", "others", "pay", "top", "settings");
        assertEquals(List.of("coin"), tab(viewer, "balance", "Bob", ""));
        assertEquals(List.of("coin", "point"), tab(viewer, "balance", "@s", ""));
        assertEquals(List.of("coin", "point"), tab(op, "balance", "Bob", ""));
        assertEquals(List.of("Bob"), tab(viewer, "pay", ""));
        assertEquals(List.of("coin"), tab(viewer, "pay", "Bob", "1", ""));
        assertEquals(List.of("coin"), tab(viewer, "top", ""));
        assertTrue(tab(viewer, "settings", "typo", "").isEmpty());
        assertTrue(tab(viewer, "pay", "Alice", "1", "").isEmpty());
    }

    @Test void approvedShortcutsForwardArgumentsWithoutParsingAmountsOrRewritingNames() {
        assertArrayEquals(new String[]{"economy", "pay", "Bob", "1.05", "coin"},
                Shortcut.PAY.forward("Bob", "1.05", "coin"));
        assertArrayEquals(Shortcut.PAY.forward("Bob", "10"), Shortcut.PAY_COCO.forward("Bob", "10"));
        assertArrayEquals(new String[]{"economy", "help", "pay"}, Shortcut.PAY.forward("help"));
        assertArrayEquals(new String[]{"economy", "pay", "Help", "1"}, Shortcut.PAY.forward("Help", "1"));
        assertArrayEquals(new String[]{"economy", "help", "search", "转账"},
                Shortcut.MONEY.forward("help", "search", "转账"));
        assertArrayEquals(new String[]{"economy", "set", "Bob", "0"}, Shortcut.SET.forward("Bob", "0"));
        assertArrayEquals(new String[]{"economy", "history", ""}, Shortcut.HISTORY.forward(""));
        assertFalse(Shortcut.SET.action().allowed(player("use", "pay")));
        assertFalse(Shortcut.PAY.action().allowed(player("pay")));
        assertTrue(Shortcut.PAY.action().allowed(player("use", "pay")));
        assertTrue(Shortcut.SET.action().allowed(op));
    }

    @Test void allShortcutNamesAreDistinctAndDoNotIncludeServerCommands() {
        var names = java.util.Arrays.stream(Shortcut.values()).map(Shortcut::label).toList();
        assertEquals(13, Set.copyOf(names).size());
        assertTrue(java.util.Collections.disjoint(names, Set.of("hotcoco", "help", "give", "list")));
        for (var entry : Shortcut.values()) {
            String[] forwarded = entry.forward();
            assertEquals("economy", forwarded[0]);
            if (entry.action() != null) assertEquals(entry.action(), WalletAction.find(forwarded[1]));
        }
    }

    @Test void oldConfigsGetShortcutsAndAnEmptySelectionDisablesOnlyShortcuts() throws Exception {
        String yaml = SettingsTest.defaults().replaceAll("(?m)^shortcuts:.*$", "");
        assertEquals(13, Settings.read(yaml).shortcuts().size());
        assertTrue(Settings.read(yaml + "\nshortcuts: []").shortcuts().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Settings.read(yaml + "\nshortcuts: [null]"));
        assertEquals(Set.of(Shortcut.PAY, Shortcut.SET),
                Settings.read(yaml + "\nshortcuts: [pay, set]").shortcuts());
        for (String name : List.of("hotcoco", "help", "give", "list", "notapproved"))
            assertThrows(IllegalArgumentException.class, () -> Settings.read(yaml + "\nshortcuts: [" + name + "]"));
    }
}
