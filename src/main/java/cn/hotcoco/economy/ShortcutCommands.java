package cn.hotcoco.economy;

import cn.hotcoco.economy.command.Shortcut;
import cn.hotcoco.economy.command.WalletAction;
import cn.hotcoco.economy.command.WalletCommands;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/** 快捷入口始终用原发送者调用前置拥有的命令，不拼接指令字符串，也不借用控制台权限。 */
final class ShortcutCommands implements AutoCloseable {
    private static final String NAMESPACE = "hotcocoeconomy";
    private final Plugin plugin;
    private final CommandMap map;
    private final PluginCommand root;
    private final List<Forwarder> registered = new ArrayList<>();

    ShortcutCommands(Plugin plugin) {
        this.plugin = plugin;
        map = plugin.getServer().getCommandMap();
        root = plugin.getServer().getPluginCommand("hotcoco");
        if (root == null || !root.getPlugin().getName().equals("HotcocoAPI"))
            throw new IllegalStateException("找不到 HotcocoAPI 提供的 /hotcoco，请检查指令冲突");
    }

    void register(Set<Shortcut> enabled) {
        for (Shortcut shortcut : Shortcut.values()) {
            if (!enabled.contains(shortcut)) continue;
            String name = shortcut.label();
            if (map.getCommand(name) != null || map.getCommand(NAMESPACE + ":" + name) != null) {
                plugin.getLogger().warning("已保留现有 /" + name + "，请改用 " + target(shortcut));
                continue;
            }
            var command = new Forwarder(shortcut);
            try {
                if (map.register(NAMESPACE, command)) registered.add(command);
                else {
                    detach(command);
                    plugin.getLogger().warning("短命令已被占用，请改用 " + target(shortcut));
                }
            } catch (RuntimeException problem) {
                detach(command);
                plugin.getLogger().log(Level.WARNING, "无法启用 /" + name + "，请改用 " + target(shortcut), problem);
            }
        }
        plugin.getLogger().info("已启用 " + registered.size() + " 个钱包短命令。");
    }

    private static String target(Shortcut shortcut) {
        return WalletCommands.ROOT + (shortcut.action() == null ? "" : " " + shortcut.action().key());
    }

    void showHelp(CommandSender sender) {
        root.execute(sender, "hotcoco", new String[]{WalletCommands.FEATURE, "help"});
    }

    private void detach(Forwarder command) {
        // 不移除其他插件后来接管的同名入口。裸命令和 Bukkit 自动添加的限定名都需要清理。
        var known = map.getKnownCommands();
        known.remove(command.getName(), command);
        known.remove(NAMESPACE + ":" + command.getName(), command);
        command.unregister(map);
    }

    @Override public void close() {
        registered.forEach(this::detach);
        registered.clear();
    }

    private final class Forwarder extends Command implements PluginIdentifiableCommand {
        private final Shortcut shortcut;

        Forwarder(Shortcut shortcut) {
            super(shortcut.label(), "钱包快捷入口 · " + target(shortcut), target(shortcut), List.of());
            this.shortcut = shortcut;
            setPermission(shortcut.action() == null ? WalletAction.USE : shortcut.action().topic().permission());
        }

        @Override public Plugin getPlugin() { return plugin; }

        @Override public boolean testPermissionSilent(CommandSender sender) {
            return plugin.isEnabled() && root.getPlugin().isEnabled()
                    && sender.hasPermission(WalletAction.USE)
                    && (shortcut.action() == null || shortcut.action().topic().visibleTo(sender));
        }

        @Override public boolean execute(CommandSender sender, String label, String[] args) {
            if (testPermission(sender)) root.execute(sender, "hotcoco", shortcut.forward(args));
            return true;
        }

        @Override public List<String> tabComplete(CommandSender sender, String label, String[] args) {
            if (!testPermissionSilent(sender)) return List.of();
            return root.tabComplete(sender, "hotcoco", shortcut.forward(args));
        }
    }
}
