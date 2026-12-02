package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.DeleteVmRequest;
import com.sohu.cache.cloud.vm.dto.EstimateVmResponse;
import com.sohu.cache.cloud.vm.dto.HostPoolStatusRequest;
import com.sohu.cache.cloud.vm.dto.PowerActionRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmResponse;
import com.sohu.cache.cloud.vm.dto.VmVO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;

/**
 * 云主机管理 REST 接口：异步操作返回 HTTP 202，查询/估算/同步/主机池回写返回 HTTP 200
 */
@RestController
@RequestMapping("/v1/vms")
public class VmController {

    private final VmService vmService;

    public VmController(VmService vmService) {
        this.vmService = vmService;
    }

    @PostMapping("/estimate")
    public ApiResponse<EstimateVmResponse> estimate(@Valid @RequestBody CreateVmRequest req) {
        return ApiResponse.ok(vmService.estimate(req));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<OperationVO>> create(@Valid @RequestBody CreateVmRequest req,
                                                           HttpServletRequest request) {
        OperationVO op = vmService.create(req, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @GetMapping
    public ApiResponse<PageResult<VmVO>> list(
            @RequestParam(required = false) Long credentialId,
            @RequestParam(required = false) String regionId,
            @RequestParam(required = false) String zoneId,
            @RequestParam(required = false) String placementRole,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String ip,
            @RequestParam(required = false) String hostPoolStatus,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(vmService.page(
                credentialId, regionId, zoneId, placementRole, status, ip, hostPoolStatus, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<VmVO> get(@PathVariable Long id,
                                 @RequestParam(defaultValue = "false") boolean refresh) {
        return ApiResponse.ok(vmService.get(id, refresh));
    }

    @GetMapping("/by-ip/{ip:.+}")
    public ApiResponse<VmVO> getByIp(@PathVariable String ip) {
        return ApiResponse.ok(vmService.getByIp(ip));
    }

    @PostMapping("/sync")
    public ApiResponse<SyncVmResponse> sync(@Valid @RequestBody SyncVmRequest req) {
        return ApiResponse.ok(vmService.sync(req));
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<ApiResponse<OperationVO>> start(@PathVariable Long id,
                                                          HttpServletRequest request) {
        OperationVO op = vmService.start(id, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<ApiResponse<OperationVO>> stop(@PathVariable Long id,
                                                         @RequestBody(required = false) PowerActionRequest req,
                                                         HttpServletRequest request) {
        boolean force = req != null && req.isForce();
        OperationVO op = vmService.stop(id, force, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @PostMapping("/{id}/reboot")
    public ResponseEntity<ApiResponse<OperationVO>> reboot(@PathVariable Long id,
                                                           @RequestBody(required = false) PowerActionRequest req,
                                                           HttpServletRequest request) {
        boolean force = req != null && req.isForce();
        OperationVO op = vmService.reboot(id, force, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<ApiResponse<OperationVO>> delete(@PathVariable Long id,
                                                           @RequestBody(required = false) DeleteVmRequest req,
                                                           HttpServletRequest request) {
        boolean force = req != null && req.isForce();
        boolean releaseDisks = req == null || req.isReleaseDisks();
        OperationVO op = vmService.delete(id, force, releaseDisks, clientKey(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(op));
    }

    @PutMapping("/{id}/host-pool")
    public ApiResponse<VmVO> updateHostPool(@PathVariable Long id,
                                            @Valid @RequestBody HostPoolStatusRequest req) {
        return ApiResponse.ok(vmService.updateHostPool(id, req.getStatus()));
    }

    private static String clientKey(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestIdFilter.ATTR_CPA_CLIENT);
        return attr == null ? "unknown" : String.valueOf(attr);
    }
}
