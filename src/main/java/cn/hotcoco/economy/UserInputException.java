package cn.hotcoco.economy;

/** 仅用于可以原样展示给玩家的输入提示。外部服务抛出的异常只写入控制台。 */
public final class UserInputException extends IllegalArgumentException {
    public UserInputException(String message) { super(message); }
}
