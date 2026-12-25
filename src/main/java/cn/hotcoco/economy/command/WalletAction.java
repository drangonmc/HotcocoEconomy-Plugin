package cn.hotcoco.economy.command;

import cn.hotcoco.api.command.HelpTopic;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 每项业务只定义一次权限和身份，供帮助、补全、统一入口和短命令共用。 */
public enum WalletAction {
    BALANCE("use", false, "钱包", "查余额", "[玩家] [币种]",
            "省略玩家名或填 @s 查自己。查他人需权限，私有余额仅供本人和授权管理员查看。控制台须填写玩家名。", "Steve"),
    LIST("use", false, "钱包", "查看币种与转账限额", "",
            "列出当前默认币种、是否允许互转、每笔额度和是否参与排行。", ""),
    PAY("pay", true, "转账", "转账", "<玩家> <金额> [币种]",
            "请核对收款人、金额和币种后再发送。对方拒收或余额不足时不会扣款。", "Steve 10"),
    HISTORY("history", true, "钱包", "查看我的收支", "[页码]",
            "按时间查看成功的收支和流水号，页码从 1 开始。", "1"),
    TOP("top", false, "钱包", "财富榜", "[币种] [页码]",
            "仅列出开放排行的币种。省略币种时使用当前世界的默认币种。", "1"),
    SETTINGS("settings", true, "转账", "设置", "[项目] [开关]",
            "省略参数查看设置。项目选 receive 接收转账或 notify 到账提醒，开关选 on 开启或 off 关闭。", "receive on"),
    GIVE("admin.give", false, "管理", "发钱", "<玩家> <金额> [币种]",
            "为玩家增加余额，不扣除管理员的资金。金额必须大于零。", "Steve 10"),
    TAKE("admin.take", false, "管理", "扣钱", "<玩家> <金额> [币种]",
            "从指定钱包扣款。余额不足时整笔取消。", "Steve 5"),
    SET("admin.set", false, "管理", "设定", "<玩家> <金额> [币种]",
            "直接把余额改为指定金额。设为 0 将清空该币种，请仔细核对。", "Steve 100"),
    RECEIPT("admin.receipt", false, "管理", "查流水", "<流水号>",
            "核对操作人、金额、账户和最终结果。暂未查到时请先确认数据库状态，不要重复付款。",
            "00000000-0000-0000-0000-000000000001");

    public static final String USE = "hotcocoeconomy.use";
    private static final Map<String, WalletAction> ACTIONS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(WalletAction::key, Function.identity()));
    private static final List<HelpTopic> TOPICS = Arrays.stream(values()).map(action -> action.topic).toList();

    private final String key;
    private final boolean playerOnly;
    private final HelpTopic topic;

    WalletAction(String permission, boolean playerOnly, String category, String summary,
                 String arguments, String details, String example) {
        this.key = name().toLowerCase(Locale.ROOT);
        this.playerOnly = playerOnly;
        this.topic = HelpTopic.command(key, summary).category(category).arguments(arguments)
                .permission("hotcocoeconomy." + permission).when(sender -> !playerOnly || sender instanceof Player)
                .details(details).example(example).cooldown("无").build();
    }

    public static List<HelpTopic> topics() { return TOPICS; }
    public static WalletAction find(String name) { return ACTIONS.get(name.toLowerCase(Locale.ROOT)); }
    public String key() { return key; }
    public HelpTopic topic() { return topic; }

    public boolean allowed(Caller caller) {
        return caller.allowed("use") && (!playerOnly || caller.player() != null)
                && caller.permission().test(topic.permission());
    }
}
