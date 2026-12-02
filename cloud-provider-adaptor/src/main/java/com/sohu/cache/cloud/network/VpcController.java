package com.sohu.cache.cloud.network;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.network.dto.CreateVpcRequest;
import com.sohu.cache.cloud.network.dto.SyncNetworkResponse;
import com.sohu.cache.cloud.network.dto.SyncVpcRequest;
import com.sohu.cache.cloud.network.dto.VpcVO;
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
 * VPC 管理接口（/v1/vpcs/**）
 */
@RestController
@RequestMapping("/v1/vpcs")
public class VpcController {

    private final NetworkService networkService;

    public VpcController(NetworkService networkService) {
        this.networkService = networkService;
    }

    @GetMapping
    public ApiResponse<PageResult<VpcVO>> list(
            @RequestParam(required = false) Long credentialId,
            @RequestParam(required = false) String regionId,
            @RequestParam(required = false) String vpcId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(networkService.listVpcs(credentialId, regionId, vpcId, page, size));
    }

    @PostMapping("/sync")
    public ApiResponse<SyncNetworkResponse> sync(@Valid @RequestBody SyncVpcRequest req) {
        return ApiResponse.ok(networkService.syncVpcs(req.getCredentialId(), req.getRegionId()));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<OperationVO>> create(
            @Valid @RequestBody CreateVpcRequest req,
            HttpServletRequest request) {
        OperationVO op = networkService.createVpc(req, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<OperationVO>> delete(
            @PathVariable Long id,
            HttpServletRequest request) {
        OperationVO op = networkService.deleteVpc(id, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    private static String clientKey(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestIdFilter.ATTR_CPA_CLIENT);
        return attr == null ? "unknown" : String.valueOf(attr);
    }
}
