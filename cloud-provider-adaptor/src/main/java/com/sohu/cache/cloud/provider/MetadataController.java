package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.Zone;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 云厂商、目录元数据与静态价格表接口
 */
@RestController
@RequestMapping("/v1")
public class MetadataController {

    private final MetadataService metadataService;
    private final InstanceCatalogService catalogService;
    private final PriceTable priceTable;

    @Autowired
    public MetadataController(MetadataService metadataService,
                              InstanceCatalogService catalogService,
                              PriceTable priceTable) {
        this.metadataService = metadataService;
        this.catalogService = catalogService;
        this.priceTable = priceTable;
    }

    public MetadataController(MetadataService metadataService) {
        this(metadataService, null, null);
    }

    @GetMapping("/providers")
    public ApiResponse<List<Map<String, Object>>> listProviders() {
        return ApiResponse.ok(metadataService.listProviders());
    }

    @GetMapping("/credentials/{id}/regions")
    public ApiResponse<List<Region>> listRegions(@PathVariable Long id) {
        return ApiResponse.ok(metadataService.listRegions(id));
    }

    @GetMapping("/credentials/{id}/regions/{regionId}/zones")
    public ApiResponse<List<Zone>> listZones(@PathVariable Long id, @PathVariable String regionId) {
        return ApiResponse.ok(metadataService.listZones(id, regionId));
    }

    @GetMapping("/credentials/{id}/regions/{regionId}/specs")
    public ApiResponse<List<InstanceSpec>> listSpecs(@PathVariable Long id,
                                                     @PathVariable String regionId,
                                                     @RequestParam(required = false) String zoneId) {
        if (catalogService != null) {
            return ApiResponse.ok(catalogService.list(id, regionId, zoneId));
        }
        return ApiResponse.ok(metadataService.listInstanceSpecs(id, regionId, zoneId));
    }

    @GetMapping("/credentials/{id}/regions/{regionId}/images")
    public ApiResponse<List<Image>> listImages(@PathVariable Long id,
                                               @PathVariable String regionId,
                                               @RequestParam(required = false) String osType) {
        return ApiResponse.ok(metadataService.listImages(id, regionId, osType));
    }

    @PostMapping("/prices/reload")
    public ApiResponse<Map<String, Object>> reloadPrices() {
        int entries = priceTable == null ? 0 : priceTable.reload();
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("entries", entries);
        // 价格表币种显式声明，避免运维把不同币种的价位当成同一种成本
        data.put("currency", priceTable == null ? PriceTable.DEFAULT_CURRENCY : priceTable.currency());
        return ApiResponse.ok(data);
    }
}
