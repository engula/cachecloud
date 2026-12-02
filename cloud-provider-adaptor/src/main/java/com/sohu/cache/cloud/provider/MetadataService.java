package com.sohu.cache.cloud.provider;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.Zone;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 区域、可用区、实例规格与镜像元数据查询服务，内置 Guava TTL 缓存并评估规格资格
 */
@Service
public class MetadataService {

    private final CredentialService credentialService;
    private final CloudProviderRegistry providerRegistry;
    private final VmRules vmRules;
    private final Cache<String, Object> cache;

    @Autowired
    public MetadataService(CredentialService credentialService,
                           CloudProviderRegistry providerRegistry,
                           VmRules vmRules,
                           CpaProperties properties,
                           CredentialClientRegistry clientRegistry) {
        this(credentialService, providerRegistry, vmRules, properties, Ticker.systemTicker());
        if (clientRegistry != null) {
            clientRegistry.addEvictionListener(this::invalidate);
        }
    }

    public MetadataService(CredentialService credentialService,
                           CloudProviderRegistry providerRegistry,
                           VmRules vmRules,
                           CpaProperties properties) {
        this(credentialService, providerRegistry, vmRules, properties, Ticker.systemTicker());
    }

    public MetadataService(CredentialService credentialService,
                           CloudProviderRegistry providerRegistry,
                           VmRules vmRules,
                           CpaProperties properties,
                           Ticker ticker) {
        this.credentialService = credentialService;
        this.providerRegistry = providerRegistry;
        this.vmRules = vmRules;
        long ttlMinutes = Math.max(1L, properties.getProvider().getMetadataCacheMinutes());
        this.cache = CacheBuilder.newBuilder()
                .ticker(ticker)
                .expireAfterWrite(ttlMinutes, TimeUnit.MINUTES)
                .maximumSize(2000L)
                .build();
    }

    public List<Map<String, Object>> listProviders() {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        for (CloudProvider provider : providerRegistry.listAll()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("code", provider.code());
            item.put("name", provider.displayName());
            List<String> authTypes = new ArrayList<String>();
            for (CredentialAuthType type : provider.supportedAuthTypes()) {
                authTypes.add(type.name());
            }
            item.put("authTypes", authTypes);
            list.add(item);
        }
        return list;
    }

    public List<Region> listRegions(Long credentialId) {
        CloudCredential cred = credentialService.loadDto(credentialId);
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        String key = cacheKey(cred, "regions", "", "", "");
        return getCached(key, () -> immutableCopy(provider.listRegions(cred)));
    }

    public List<Zone> listZones(Long credentialId, String regionId) {
        CloudCredential cred = credentialService.loadDto(credentialId);
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        String key = cacheKey(cred, "zones", regionId, "", "");
        return getCached(key, () -> immutableCopy(provider.listZones(cred, regionId)));
    }

    public List<InstanceSpec> listInstanceSpecs(Long credentialId, String regionId, String zoneId) {
        CloudCredential cred = credentialService.loadDto(credentialId);
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        String key = cacheKey(cred, "specs", regionId, zoneId, "");
        return getCached(key, () -> Collections.unmodifiableList(evaluateAndSortSpecs(
                provider.listInstanceSpecs(cred, regionId, zoneId), cred.getProviderCode())));
    }

    public List<Image> listImages(Long credentialId, String regionId, String osType) {
        CloudCredential cred = credentialService.loadDto(credentialId);
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        String key = cacheKey(cred, "images", regionId, "", osType);
        return getCached(key, () -> immutableCopy(provider.listImages(cred, regionId, osType)));
    }

    public void invalidate(Long credentialId) {
        if (credentialId == null) {
            return;
        }
        String prefix = credentialId + "|";
        List<String> keysToRemove = new ArrayList<String>();
        for (String key : cache.asMap().keySet()) {
            if (key.startsWith(prefix)) {
                keysToRemove.add(key);
            }
        }
        cache.invalidateAll(keysToRemove);
    }

    private List<InstanceSpec> evaluateAndSortSpecs(List<InstanceSpec> rawSpecs, String providerCode) {
        List<InstanceSpec> evaluated = new ArrayList<InstanceSpec>();
        List<String> allowedFamilies = vmRules.allowedFamilies(providerCode);
        if (rawSpecs != null) {
            for (InstanceSpec src : rawSpecs) {
                InstanceSpec spec = copySpec(src);
                if (!spec.isAvailableInZone()) {
                    spec.setEligible(false);
                    spec.setIneligibleReason("NOT_AVAILABLE_IN_ZONE");
                } else if (spec.getCpu() < vmRules.getMinVcpu()) {
                    spec.setEligible(false);
                    spec.setIneligibleReason("BELOW_FLOOR");
                } else if ("arm64".equalsIgnoreCase(spec.getArch()) && !vmRules.isAllowArm64()) {
                    spec.setEligible(false);
                    spec.setIneligibleReason("ARCH_NOT_ALLOWED");
                } else if (!allowedFamilies.isEmpty() && !allowedFamilies.contains(spec.getFamily())) {
                    spec.setEligible(false);
                    spec.setIneligibleReason("FAMILY_NOT_ALLOWED");
                } else {
                    spec.setEligible(true);
                    spec.setIneligibleReason(null);
                }
                evaluated.add(spec);
            }
        }
        evaluated.sort(Comparator.comparingInt(InstanceSpec::getCpu)
                .thenComparingInt(InstanceSpec::getMemoryMb)
                .thenComparing(s -> s.getInstanceType() == null ? "" : s.getInstanceType()));
        return evaluated;
    }

    @SuppressWarnings("unchecked")
    private <T> T getCached(String key, Supplier<T> loader) {
        Object existing = cache.getIfPresent(key);
        if (existing != null) {
            return (T) existing;
        }
        T loaded = loader.get();
        if (loaded != null) {
            cache.put(key, loaded);
        }
        return loaded;
    }

    private static String cacheKey(CloudCredential cred, String kind, String regionId, String zoneId, String osType) {
        return cred.getId() + "|" + CredentialClientRegistry.cacheKeyOf(cred)
                + "|" + kind
                + "|" + safe(regionId)
                + "|" + safe(zoneId)
                + "|" + safe(osType);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static <T> List<T> immutableCopy(List<T> list) {
        return list == null ? Collections.<T>emptyList() : Collections.unmodifiableList(new ArrayList<T>(list));
    }

    private static InstanceSpec copySpec(InstanceSpec src) {
        InstanceSpec copy = new InstanceSpec();
        copy.setInstanceType(src.getInstanceType());
        copy.setCpu(src.getCpu());
        copy.setMemoryMb(src.getMemoryMb());
        copy.setMemoryGb(src.getMemoryGb());
        copy.setArch(src.getArch());
        copy.setFamily(src.getFamily());
        copy.setCategory(src.getCategory());
        copy.setAvailableInZone(src.isAvailableInZone());
        copy.setEligible(src.isEligible());
        copy.setIneligibleReason(src.getIneligibleReason());
        copy.setHourlyPrice(src.getHourlyPrice());
        copy.setMonthlyEstimate(src.getMonthlyEstimate());
        return copy;
    }
}
