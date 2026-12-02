package com.sohu.cache.cloud.network;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.network.dto.CreateSubnetRequest;
import com.sohu.cache.cloud.network.dto.SubnetVO;
import com.sohu.cache.cloud.network.dto.SyncNetworkResponse;
import com.sohu.cache.cloud.network.dto.SyncSubnetRequest;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;

/**
 * 子网管理接口（/v1/subnets/**）
 */
@RestController
@RequestMapping("/v1/subnets")
public class SubnetController {

    private final NetworkService networkService;

    public SubnetController(NetworkService networkService) {
        this.networkService = networkService;
    }

    @GetMapping
    public ApiResponse<PageResult<SubnetVO>> list(
            @RequestParam(required = false) Long credentialId,
            @RequestParam(required = false) String regionId,
            @RequestParam(required = false) String vpcId,
            @RequestParam(required = false) String zoneId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(networkService.listSubnets(credentialId, regionId, vpcId, zoneId, page, size));
    }

    @PostMapping("/sync")
    public ApiResponse<SyncNetworkResponse> sync(@Valid @RequestBody SyncSubnetRequest req) {
        return ApiResponse.ok(networkService.syncSubnets(req.getCredentialId(), req.getRegionId(), req.getVpcId()));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<OperationVO>> create(
            @Valid @RequestBody CreateSubnetRequest req,
            HttpServletRequest request) {
        OperationVO op = networkService.createSubnet(req, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<OperationVO>> delete(
            @PathVariable Long id,
            HttpServletRequest request) {
        OperationVO op = networkService.deleteSubnet(id, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    private static String clientKey(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestIdFilter.ATTR_CPA_CLIENT);
        return attr == null ? "unknown" : String.valueOf(attr);
    }
}
