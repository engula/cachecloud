package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 实例规格目录服务：在 MetadataService 资格评估基础上叠加静态价格表并按 (cpu, memoryMb, instanceType) 输出
 */
@Service
public class InstanceCatalogService {

    private final MetadataService metadataService;
    private final CredentialService credentialService;
    private final PriceTable priceTable;

    public InstanceCatalogService(MetadataService metadataService,
                                  CredentialService credentialService,
                                  PriceTable priceTable) {
        this.metadataService = metadataService;
        this.credentialService = credentialService;
        this.priceTable = priceTable;
    }

    public List<InstanceSpec> list(Long credentialId, String regionId, String zoneId) {
        CloudCredential cred = credentialService.loadDto(credentialId);
        List<InstanceSpec> base = metadataService.listInstanceSpecs(credentialId, regionId, zoneId);
        List<InstanceSpec> enriched = new ArrayList<InstanceSpec>(base.size());
        for (InstanceSpec src : base) {
            InstanceSpec copy = copyWithPrice(src, cred.getProviderCode(), regionId);
            enriched.add(copy);
        }
        return enriched;
    }

    public InstanceSpec find(Long credentialId, String regionId, String zoneId, String instanceType) {
        if (instanceType == null || instanceType.trim().isEmpty()) {
            return null;
        }
        String target = instanceType.trim();
        for (InstanceSpec spec : list(credentialId, regionId, zoneId)) {
            if (target.equals(spec.getInstanceType())) {
                return spec;
            }
        }
        return null;
    }

    private InstanceSpec copyWithPrice(InstanceSpec src, String providerCode, String regionId) {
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
        Double hourly = priceTable.hourlyPrice(providerCode, regionId, src.getInstanceType());
        copy.setHourlyPrice(hourly != null ? hourly : src.getHourlyPrice());
        Double monthly = priceTable.monthlyCost(providerCode, regionId, src.getInstanceType());
        copy.setMonthlyEstimate(monthly != null ? monthly : src.getMonthlyEstimate());
        return copy;
    }
}
