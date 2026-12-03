package com.sohu.cache.cloud.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 静态参考价格表（不调用实时计费 API）：按 (provider, region, instanceType) 提供按小时与按月估算（× 730）
 *
 * <p>价格表文件结构：{@code {"currency": "USD", "providers": {"<厂商>": {"<区域>": {"<机型>": 小时价}}}}}。
 * 币种在文件里显式声明（全表同一币种），避免不同厂商的价位混成币种未定义的“月度预估”。</p>
 */
@Component
public class PriceTable {

    private static final Logger log = LoggerFactory.getLogger(PriceTable.class);
    public static final double HOURS_PER_MONTH = 730.0;
    /** 币种缺省值 */
    public static final String DEFAULT_CURRENCY = "USD";

    private final CpaProperties properties;
    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<Map<String, Double>> pricesRef =
            new AtomicReference<Map<String, Double>>(Collections.<String, Double>emptyMap());
    private final AtomicReference<String> currencyRef = new AtomicReference<String>(null);

    @Autowired
    public PriceTable(CpaProperties properties, ResourceLoader resourceLoader) {
        this.properties = properties;
        this.resourceLoader = resourceLoader;
    }

    public PriceTable() {
        this(new CpaProperties(), new DefaultResourceLoader());
    }

    @PostConstruct
    public void init() {
        try {
            int entries = reload();
            log.info("已加载静态价格表: file={}, entries={}", properties.getPriceTableFile(), entries);
        } catch (Exception ex) {
            log.warn("加载静态价格表失败，将以空价格表启动: file={}, reason={}",
                    properties.getPriceTableFile(), ex.getMessage());
        }
    }

    public int reload() {
        String location = properties.getPriceTableFile();
        if (location == null || location.trim().isEmpty()) {
            pricesRef.set(Collections.<String, Double>emptyMap());
            return 0;
        }
        Resource resource = resourceLoader.getResource(location.trim());
        if (!resource.exists()) {
            throw new CpaException(ErrorCode.NOT_FOUND, "价格表文件不存在: " + location);
        }
        try (InputStream in = resource.getInputStream()) {
            byte[] bytes = readAllBytes(in);
            Map<String, Double> parsed = parse(new String(bytes, StandardCharsets.UTF_8));
            pricesRef.set(parsed);
            return parsed.size();
        } catch (CpaException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "解析价格表失败: " + ex.getMessage());
        }
    }

    public Map<String, Double> parse(String json) {
        PriceTableContent content = parseContent(json);
        currencyRef.set(content.getCurrency());
        return content.getPrices();
    }

    /**
     * 解析价格表内容：根节点固定为 {"currency": ..., "providers": {厂商: {区域: {机型: 价格}}}}，
     * 非法条目（null、负数、非数值、层级错乱）只跳过并记录日志，不影响其余条目。
     */
    private PriceTableContent parseContent(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new PriceTableContent(Collections.<String, Double>emptyMap(), DEFAULT_CURRENCY);
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isObject()) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "价格表根节点必须是 JSON 对象");
            }
            JsonNode providersNode = root.path("providers");
            if (!providersNode.isObject()) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "价格表缺少 providers 节点");
            }
            String currency = DEFAULT_CURRENCY;
            JsonNode currencyNode = root.path("currency");
            if (currencyNode.isTextual() && !currencyNode.asText().trim().isEmpty()) {
                currency = currencyNode.asText().trim().toUpperCase(java.util.Locale.ROOT);
            }
            Map<String, Double> flat = new HashMap<String, Double>();
            Iterator<Map.Entry<String, JsonNode>> providerFields = providersNode.fields();
            while (providerFields.hasNext()) {
                Map.Entry<String, JsonNode> providerEntry = providerFields.next();
                if (!providerEntry.getValue().isObject()) {
                    log.warn("跳过价格表条目: 厂商节点不是对象, provider={}", providerEntry.getKey());
                    continue;
                }
                String provider = normalize(providerEntry.getKey());
                Iterator<Map.Entry<String, JsonNode>> regionFields = providerEntry.getValue().fields();
                while (regionFields.hasNext()) {
                    Map.Entry<String, JsonNode> regionEntry = regionFields.next();
                    if (!regionEntry.getValue().isObject()) {
                        log.warn("跳过价格表条目: 区域节点不是对象, provider={}, region={}",
                                providerEntry.getKey(), regionEntry.getKey());
                        continue;
                    }
                    String region = normalize(regionEntry.getKey());
                    Iterator<Map.Entry<String, JsonNode>> typeFields = regionEntry.getValue().fields();
                    while (typeFields.hasNext()) {
                        Map.Entry<String, JsonNode> typeEntry = typeFields.next();
                        JsonNode priceNode = typeEntry.getValue();
                        if (!priceNode.isNumber()) {
                            log.warn("跳过价格表条目: 价格不是数值, provider={}, region={}, type={}",
                                    providerEntry.getKey(), regionEntry.getKey(), typeEntry.getKey());
                            continue;
                        }
                        double price = priceNode.asDouble();
                        if (price < 0.0) {
                            log.warn("跳过价格表条目: 价格为负数, provider={}, region={}, type={}, price={}",
                                    providerEntry.getKey(), regionEntry.getKey(), typeEntry.getKey(), price);
                            continue;
                        }
                        flat.put(keyOf(provider, region, typeEntry.getKey().trim()), price);
                    }
                }
            }
            return new PriceTableContent(Collections.unmodifiableMap(flat), currency);
        } catch (CpaException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "解析价格表失败: " + ex.getMessage());
        }
    }

    public void loadFromJson(String json) {
        pricesRef.set(parse(json));
    }

    public Double hourlyPrice(String providerCode, String regionId, String instanceType) {
        if (providerCode == null || regionId == null || instanceType == null) {
            return null;
        }
        Map<String, Double> map = pricesRef.get();
        Double exact = map.get(keyOf(normalize(providerCode), normalize(regionId), instanceType.trim()));
        if (exact != null) {
            return exact;
        }
        return map.get(keyOf(normalize(providerCode), "*", instanceType.trim()));
    }

    public Double monthlyCost(String providerCode, String regionId, String instanceType) {
        Double hourly = hourlyPrice(providerCode, regionId, instanceType);
        return hourly == null ? null : round2(hourly * HOURS_PER_MONTH);
    }

    public Double projectedMonthlyCost(String providerCode, String regionId, String instanceType, int count) {
        Double monthly = monthlyCost(providerCode, regionId, instanceType);
        return monthly == null ? null : round2(monthly * Math.max(1, count));
    }

    public int entryCount() {
        return pricesRef.get().size();
    }

    public String currency() {
        return currencyRef.get();
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase();
    }

    private static String keyOf(String provider, String region, String type) {
        return provider + "|" + region + "|" + type;
    }

    private static byte[] readAllBytes(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /**
     * 价格表解析结果：扁平化价格 + 显式币种
     */
    private static final class PriceTableContent {
        private final Map<String, Double> prices;
        private final String currency;

        private PriceTableContent(Map<String, Double> prices, String currency) {
            this.prices = prices;
            this.currency = currency;
        }

        private Map<String, Double> getPrices() {
            return prices;
        }

        private String getCurrency() {
            return currency;
        }
    }
}
