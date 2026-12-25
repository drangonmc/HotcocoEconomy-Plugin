package cn.hotcoco.economy.command;

import java.util.*;

/** 允许启用的快捷入口。只改写参数，不读取玩家资料，也不执行交易。 */
public enum Shortcut {
    MONEY(null), ECO(null),
    BALANCE(WalletAction.BALANCE), BAL(WalletAction.BALANCE),
    PAY(WalletAction.PAY), PAY_COCO(WalletAction.PAY),
    TOP(WalletAction.TOP), BALTOP(WalletAction.TOP),
    HISTORY(WalletAction.HISTORY), SETTINGS(WalletAction.SETTINGS),
    SET(WalletAction.SET), TAKE(WalletAction.TAKE), RECEIPT(WalletAction.RECEIPT);

    private final WalletAction action;
    private final String label;

    Shortcut(WalletAction action) {
        this.action = action;
        this.label = name().toLowerCase(Locale.ROOT);
    }

    public String label() { return label; }
    public WalletAction action() { return action; }

    public String[] forward(String... args) {
        if (action != null && args.length == 1 && args[0].equalsIgnoreCase("help"))
            return new String[]{WalletCommands.FEATURE, "help", action.key()};
        var result = new String[args.length + (action == null ? 1 : 2)];
        result[0] = WalletCommands.FEATURE;
        if (action != null) result[1] = action.key();
        System.arraycopy(args, 0, result, result.length - args.length, args.length);
        return result;
    }

    public static Set<Shortcut> read(Object raw) {
        if (raw == null) return EnumSet.allOf(Shortcut.class);
        if (!(raw instanceof List<?> list)) throw new IllegalArgumentException("shortcuts 应为命令名列表");
        var result = EnumSet.noneOf(Shortcut.class);
        for (Object entry : list) {
            if (!(entry instanceof String label)) throw new IllegalArgumentException("shortcuts 只能填写命令名");
            try {
                var shortcut = valueOf(label.toUpperCase(Locale.ROOT));
                if (!result.add(shortcut)) throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("shortcuts 中有不支持或重复的名称 " + label);
            }
        }
        return result;
    }
}
