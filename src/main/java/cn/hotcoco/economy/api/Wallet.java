package cn.hotcoco.economy.api;

import java.util.Map;

public record Wallet(Account account, String name, boolean accepts, boolean notices, Map<String, Long> balances) {
    public Wallet {
        balances = Map.copyOf(balances);
    }
}
