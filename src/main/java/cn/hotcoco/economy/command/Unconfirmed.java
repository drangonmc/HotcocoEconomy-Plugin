package cn.hotcoco.economy.command;

import java.util.UUID;

/** 网络或数据库报错时，不能把未确认的提交当成失败重试。 */
public final class Unconfirmed extends RuntimeException {
    Unconfirmed(UUID id, Throwable cause) {
        super("交易结果待核对，请勿重复提交。请管理员查询 " + WalletCommands.ROOT + " receipt " + id, cause);
    }
}
