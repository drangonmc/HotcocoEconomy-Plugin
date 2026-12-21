package cn.hotcoco.economy.api;

import java.util.Locale;
import java.util.UUID;

public record Subject(String key) {
    public Subject {
        if (key.startsWith("p:")) new Account(key);
        else if (!key.matches("g:[a-z][a-z0-9_-]{0,31}"))
            throw new IllegalArgumentException("权限组名应以英文字母开头，长度为 1 到 32");
    }
    public static Subject player(UUID player) { return new Subject(Account.player(player).key()); }
    public static Subject group(String group) { return new Subject("g:" + group.toLowerCase(Locale.ROOT)); }
    public boolean isGroup() { return key.startsWith("g:"); }
}
