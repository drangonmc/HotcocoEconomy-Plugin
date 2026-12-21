package cn.hotcoco.economy.api;

import java.util.Locale;
import java.util.UUID;

/** 玩家按 UUID 识别，公用银行按规范化的英文编号识别。 */
public record Account(String key) implements Comparable<Account> {
    public Account {
        if (key.startsWith("p:")) {
            if (!UUID.fromString(key.substring(2)).toString().equals(key.substring(2)))
                throw new IllegalArgumentException("玩家 UUID 格式有误");
        } else if (!key.matches("b:[a-z][a-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException("银行编号应以英文字母开头，长度为 1 到 32");
        }
    }

    public static Account player(UUID id) { return new Account("p:" + id); }
    public static Account bank(String id) { return new Account("b:" + id.toLowerCase(Locale.ROOT)); }
    public boolean isPlayer() { return key.startsWith("p:"); }

    public UUID playerId() {
        if (!isPlayer()) throw new IllegalStateException("银行没有玩家 UUID");
        return UUID.fromString(key.substring(2));
    }

    @Override public int compareTo(Account other) { return key.compareTo(other.key); }
}
