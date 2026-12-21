package cn.hotcoco.economy.api;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/** 除展示和输入之外，所有金额都是整数个最小单位。 */
public record Currency(String id, String name, int decimals, long initial, long maximum,
                       boolean transferable, long minimumPayment, long maximumPayment,
                       boolean ranked, boolean publicBalance) {
    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

    public Currency {
        if (!id.matches("[a-z][a-z0-9_-]{0,31}") || name.isBlank() || name.length() > 32)
            throw new IllegalArgumentException("请检查币种编号和显示名 " + id);
        if (decimals < 0 || decimals > 6 || maximum < 1 || initial < 0 || initial > maximum
                || minimumPayment < 1 || maximumPayment < minimumPayment || maximumPayment > maximum)
            throw new IllegalArgumentException(id + " 的小数位、初始金额或额度范围不正确");
    }

    public long parse(String text) {
        return units(text, decimals);
    }

    public static long units(String text, int decimals) {
        if (text == null || text.length() > 32 || !NUMBER.matcher(text).matches()
                || decimals < 0 || decimals > 6)
            throw new IllegalArgumentException("请输入非负数字，例如 10");
        var number = new BigDecimal(text);
        if (number.scale() > decimals)
            throw new IllegalArgumentException("这个币种最多支持 " + decimals + " 位小数");
        try {
            return number.movePointRight(decimals).longValueExact();
        } catch (ArithmeticException tooBig) {
            throw new IllegalArgumentException("金额过大");
        }
    }

    public String format(long units) {
        return BigDecimal.valueOf(units, decimals).toPlainString() + " " + name;
    }
}
