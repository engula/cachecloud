package com.sohu.cache.cloud.provider;

import com.fasterxml.jackson.core.type.TypeReference;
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
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 静态参考价格表（不调用实时计费 API）：按 (provider, region, instanceType) 提供按小时与按月估算（× 730）
 */
@Component
public class PriceTable {

    private static final Logger log = LoggerFactory.getLogger(PriceTable.class);
    public static final double HOURS_PER_MONTH = 730.0;

    private final CpaProperties properties;
    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<Map<String, Double>> pricesRef =
            new AtomicReference<Map<String, Double>>(Collections.<String, Double>emptyMap());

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
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Map<String, Map<String, Double>>> nested = objectMapper.readValue(
                    json, new TypeReference<Map<String, Map<String, Map<String, Double>>>>() {});
            Map<String, Double> flat = new HashMap<String, Double>();
            if (nested != null) {
                for (Map.Entry<String, Map<String, Map<String, Double>>> pEntry : nested.entrySet()) {
                    if (pEntry.getValue() == null) {
                        continue;
                    }
                    String provider = normalize(pEntry.getKey());
                    for (Map.Entry<String, Map<String, Double>> rEntry : pEntry.getValue().entrySet()) {
                        if (rEntry.getValue() == null) {
                            continue;
                        }
                        String region = normalize(rEntry.getKey());
                        for (Map.Entry<String, Double> tEntry : rEntry.getValue().entrySet()) {
                            if (tEntry.getValue() != null && tEntry.getValue() >= 0.0) {
                                flat.put(keyOf(provider, region, tEntry.getKey().trim()), tEntry.getValue());
                            }
                        }
                    }
                }
            }
            return Collections.unmodifiableMap(flat);
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "价格表 JSON 格式错误: " + ex.getMessage());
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
}
