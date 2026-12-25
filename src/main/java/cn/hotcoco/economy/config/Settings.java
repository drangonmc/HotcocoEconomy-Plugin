package cn.hotcoco.economy.config;

import cn.hotcoco.economy.UserInputException;
import cn.hotcoco.economy.api.Currency;
import cn.hotcoco.economy.command.Shortcut;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.*;

/** 一次性校验整个文件，避免某一项填错时悄悄切换货币或额度。 */
public record Settings(Map<String, Currency> currencies, String primary, Map<String, String> worlds,
                       int pageSize, boolean offlinePay, String prefix, Set<Shortcut> shortcuts) {
    public Settings {
        currencies = Collections.unmodifiableMap(new LinkedHashMap<>(currencies));
        worlds = Map.copyOf(worlds);
        shortcuts = Set.copyOf(shortcuts);
        if (currencies.isEmpty() || currencies.size() > 64 || !currencies.containsKey(primary)
                || !currencies.keySet().containsAll(worlds.values()))
            throw new IllegalArgumentException("请定义 1 到 64 种货币，默认币和各世界指定的币种必须存在");
        if (pageSize < 1 || pageSize > 20) throw new IllegalArgumentException("page-size 应为 1 到 20");
    }

    public String defaultCurrency(String world) {
        return world == null ? primary : worlds.getOrDefault(world, primary);
    }

    public Currency currency(String id) {
        Currency unit = currencies.get(id.toLowerCase(Locale.ROOT));
        if (unit == null) throw new UserInputException("没有这个币种，请用 /hotcoco economy list 查看");
        return unit;
    }

    public static Settings read(String yaml) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        try {
            var root = section(new Yaml(new SafeConstructor(options)).load(yaml), "配置");
            checkKeys(root, "default-currency", "world-defaults", "page-size", "allow-offline-pay", "prefix", "currencies", "shortcuts");
            var units = new LinkedHashMap<String, Currency>();
            section(root.get("currencies"), "currencies").forEach((id, entry) ->
                    units.put(id, parseCurrency(id, section(entry, id))));
            var worlds = new HashMap<String, String>();
            section(root.get("world-defaults"), "world-defaults").forEach((name, id) -> worlds.put(name, id.toString()));
            return new Settings(units, text(root, "default-currency"), worlds, integer(root, "page-size"),
                    flag(root, "allow-offline-pay"), text(root, "prefix"), Shortcut.read(root.get("shortcuts")));
        } catch (YAMLException bad) {
            throw new IllegalArgumentException("config.yml 格式有误，请检查缩进和重复项 " + bad.getMessage(), bad);
        }
    }

    private static Currency parseCurrency(String id, Map<String, Object> entry) {
        checkKeys(entry, "name", "decimals", "initial", "maximum", "transferable",
                "min-payment", "max-payment", "ranked", "public-balance");
        int places = integer(entry, "decimals");
        return new Currency(id, text(entry, "name"), places,
                amount(entry, "initial", places), amount(entry, "maximum", places),
                flag(entry, "transferable"), amount(entry, "min-payment", places),
                amount(entry, "max-payment", places), flag(entry, "ranked"), flag(entry, "public-balance"));
    }

    private static long amount(Map<String, Object> map, String key, int places) {
        Object value = map.get(key);
        if (value instanceof Integer || value instanceof Long) return Currency.units(value.toString(), places);
        return Currency.units(text(map, key), places);
    }

    private static Map<String, Object> section(Object raw, String path) {
        if (!(raw instanceof Map<?, ?> items)) throw new IllegalArgumentException("缺少配置段 " + path);
        var result = new LinkedHashMap<String, Object>();
        items.forEach((key, value) -> {
            if (!(key instanceof String field) || value == null)
                throw new IllegalArgumentException(path + " 有空值或无效的配置名，必要时请加引号");
            result.put(field, value);
        });
        return result;
    }

    private static void checkKeys(Map<String, Object> map, String... keys) {
        var allowed = Set.of(keys);
        for (String key : map.keySet()) if (!allowed.contains(key))
            throw new IllegalArgumentException("不认识的配置项 " + key);
    }

    private static boolean flag(Map<String, Object> map, String key) {
        if (map.get(key) instanceof Boolean value) return value;
        throw new IllegalArgumentException(key + " 必须填写 true 或 false");
    }

    private static int integer(Map<String, Object> map, String key) {
        if (map.get(key) instanceof Integer value) return value;
        throw new IllegalArgumentException(key + " 必须填写整数");
    }

    private static String text(Map<String, Object> map, String key) {
        if (map.get(key) instanceof String value && !value.isBlank()) return value;
        throw new IllegalArgumentException(key + " 请用引号包住非空内容");
    }
}
