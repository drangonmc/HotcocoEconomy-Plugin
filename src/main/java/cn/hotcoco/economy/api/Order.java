package cn.hotcoco.economy.api;

import java.util.Objects;
import java.util.UUID;

/** account 是被操作的钱包。仅转账时填写 recipient。actor 和 reason 一并记入流水。 */
public record Order(UUID id, Kind kind, Account account, Account recipient, String currency,
                    long amount, String actor, String reason) {
    public enum Kind { DEPOSIT, WITHDRAW, SET, TRANSFER }

    public Order {
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(account);
        if ((kind == Kind.TRANSFER) != (recipient != null) || account.equals(recipient))
            throw new IllegalArgumentException("请检查转账双方，不能给自己转账");
        if (amount < 0 || (kind != Kind.SET && amount == 0))
            throw new IllegalArgumentException("金额必须大于零，只有设定余额可以填零");
        if (!currency.matches("[a-z][a-z0-9_-]{0,31}"))
            throw new IllegalArgumentException("请填写正确的币种编号");
        checkText(actor, 128);
        checkText(reason, 192);
    }

    private static void checkText(String value, int limit) {
        if (value.isBlank() || value.length() > limit || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("操作来源和原因应为单行文字，最长 " + limit + " 字符");
    }
}
