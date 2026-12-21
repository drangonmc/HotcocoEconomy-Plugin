package cn.hotcoco.economy.api;

import java.util.List;
import java.util.Map;
import java.util.Locale;

/** 当前世界的有效组、显式授权和聊天资料。组按优先级从高到低排列。 */
public record Profile(List<String> groups, Map<String, Boolean> permissions, Map<String, String> info) {
    public Profile {
        groups = List.copyOf(groups);
        permissions = Map.copyOf(permissions);
        info = Map.copyOf(info);
    }
    public String primaryGroup() { return groups.isEmpty() ? "" : groups.getFirst(); }
    public boolean allows(String node) { return permissions.getOrDefault(node.toLowerCase(Locale.ROOT), false); }
    public String prefix() { return info.getOrDefault("prefix", ""); }
    public String suffix() { return info.getOrDefault("suffix", ""); }

    public int integer(String key, int fallback) {
        try { return Integer.parseInt(info.getOrDefault(key, "")); }
        catch (NumberFormatException bad) { return fallback; }
    }
    public double decimal(String key, double fallback) {
        try { return Double.parseDouble(info.getOrDefault(key, "")); }
        catch (NumberFormatException bad) { return fallback; }
    }
    public boolean flag(String key, boolean fallback) {
        return switch (info.getOrDefault(key, "").toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> fallback;
        };
    }
}
