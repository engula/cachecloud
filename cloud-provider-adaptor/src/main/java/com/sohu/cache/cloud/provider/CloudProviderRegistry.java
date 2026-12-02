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
 */
@Component
public class CloudProviderRegistry {

    private final Map<String, CloudProvider> providers;

    public CloudProviderRegistry(List<CloudProvider> providerList) {
        Map<String, CloudProvider> map = new LinkedHashMap<String, CloudProvider>();
        if (providerList != null) {
            for (CloudProvider provider : providerList) {
                if (provider != null && provider.code() != null) {
                    map.put(provider.code(), provider);
                }
            }
        }
        this.providers = Collections.unmodifiableMap(map);
    }

    public CloudProvider get(String code) {
        if (code == null || !providers.containsKey(code)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "不支持的云厂商: " + code);
        }
        return providers.get(code);
    }

    public boolean supports(String code) {
        return code != null && providers.containsKey(code);
    }

    public Set<String> codes() {
        return providers.keySet();
    }

    public List<CloudProvider> listAll() {
        return new ArrayList<CloudProvider>(providers.values());
    }
}
