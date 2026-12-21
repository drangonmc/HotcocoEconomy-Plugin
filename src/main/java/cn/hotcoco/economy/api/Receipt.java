package cn.hotcoco.economy.api;

/** 拒绝时不修改资金。replayed 为 true 表示本次返回的是已有回执，不应再次发货。 */
public record Receipt(Order order, Status status, long previous, long balance, long recipientBalance,
                      long timestamp, boolean replayed) {
    public enum Status { SUCCESS, INSUFFICIENT, OVER_LIMIT, DISABLED, OUT_OF_RANGE, DECLINED, NOT_FOUND }
    public boolean success() { return status == Status.SUCCESS; }
}
