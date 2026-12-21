package cn.hotcoco.economy.command;

import cn.hotcoco.economy.api.Account;

/** 消息和目标分开保存，实际发送由各自玩家的调度器完成。 */
public record Reply(String text, Account target, String notice) {
    public Reply(String text) { this(text, null, null); }
}
