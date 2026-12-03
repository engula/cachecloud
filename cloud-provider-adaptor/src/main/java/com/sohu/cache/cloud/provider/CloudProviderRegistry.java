package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 云厂商实现注册表，收集全部 CloudProvider Bean 并按 code 分发
 *
 * <p>约定：code 大小写不敏感；同一 code 只能注册一个实现，重复注册在构造期直接失败（避免静默覆盖导致派发到错误的 provider）。</p>
 */
@Component
public class CloudProviderRegistry {

    private final Map<String, CloudProvider> providers;

    public CloudProviderRegistry(List<CloudProvider> providerList) {
        Map<String, CloudProvider> map = new LinkedHashMap<String, CloudProvider>();
        if (providerList != null) {
            for (CloudProvider provider : providerList) {
                if (provider == null || provider.code() == null || provider.code().trim().isEmpty()) {
                    continue;
                }
                String code = normalize(provider.code());
                CloudProvider existing = map.get(code);
                if (existing != null) {
                    throw new IllegalStateException("云厂商编码重复注册: " + code + "（"
                            + existing.getClass().getName() + " 与 " + provider.getClass().getName() + "）");
                }
                map.put(code, provider);
            }
        }
        this.providers = Collections.unmodifiableMap(map);
    }

    public CloudProvider get(String code) {
        if (code == null || code.trim().isEmpty()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "云厂商编码不能为空");
        }
        CloudProvider provider = providers.get(normalize(code));
        if (provider == null) {
            // 未注册/未启用的 provider 属于服务端配置缺口，而不是客户端参数错误
            throw new CpaException(ErrorCode.NOT_FOUND, "当前部署未注册或未启用该云厂商: " + code);
        }
        return provider;
    }

    public boolean supports(String code) {
        return code != null && !code.trim().isEmpty() && providers.containsKey(normalize(code));
    }

    public Set<String> codes() {
        return providers.keySet();
    }

    public List<CloudProvider> listAll() {
        return new ArrayList<CloudProvider>(providers.values());
    }

    private static String normalize(String code) {
        return code == null ? "" : code.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
