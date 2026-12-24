package cn.hotcoco.economy.command;

import cn.hotcoco.economy.UserInputException;
import cn.hotcoco.economy.api.Account;
import java.util.function.Predicate;

/** 权限在收到命令时读取。进入异步操作后只使用快照。 */
public record Caller(Account player, String name, String world, Predicate<String> permission) {
    public boolean allowed(String suffix) { return permission.test("hotcocoeconomy." + suffix); }

    public boolean canInspect() { return allowed("admin.inspect"); }
    public boolean canViewOthers() { return allowed("others") || canInspect(); }

    public boolean isSelf(String target) {
        return player != null && (target.equals("@s") || target.equalsIgnoreCase(name)
                || target.equalsIgnoreCase(player.playerId().toString()));
    }

    public Account requirePlayer() {
        if (player == null) throw new UserInputException("此命令需要在游戏内使用");
        return player;
    }
}
