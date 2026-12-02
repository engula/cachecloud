package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.Zone;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 云厂商及目录元数据查询接口
 */
@RestController
@RequestMapping("/v1")
public class MetadataController {

    private final MetadataService metadataService;

    public MetadataController(MetadataService metadataService) {
        this.metadataService = metadataService;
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
        return ApiResponse.ok(metadataService.listInstanceSpecs(id, regionId, zoneId));
    }

    @GetMapping("/credentials/{id}/regions/{regionId}/images")
    public ApiResponse<List<Image>> listImages(@PathVariable Long id,
                                               @PathVariable String regionId,
                                               @RequestParam(required = false) String osType) {
        return ApiResponse.ok(metadataService.listImages(id, regionId, osType));
    }
}
