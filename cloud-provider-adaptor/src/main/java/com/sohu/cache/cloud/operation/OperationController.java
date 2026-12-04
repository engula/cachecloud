package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 异步操作查询与长轮询接口（§3.18）：支持单操作及批量 ids 的 DeferredResult 长轮询等待
 */
@RestController
@RequestMapping("/v1/operations")
public class OperationController {

    private final OperationService operationService;
    private final OperationWaitRegistry waitRegistry;
    private final CpaProperties properties;

    @Autowired
    public OperationController(OperationService operationService,
                               OperationWaitRegistry waitRegistry,
                               CpaProperties properties) {
        this.operationService = operationService;
        this.waitRegistry = waitRegistry;
        this.properties = properties == null ? new CpaProperties() : properties;
    }

    public OperationController(OperationService operationService) {
        this(operationService, new OperationWaitRegistry(), new CpaProperties());
    }

    @GetMapping("/{id}")
    public DeferredResult<ApiResponse<OperationVO>> get(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int waitSeconds) {
        validateWaitSeconds(waitSeconds);
        OperationVO current = operationService.get(id);
        if (waitSeconds <= 0 || OperationService.isTerminal(current.getStatus())) {
            DeferredResult<ApiResponse<OperationVO>> immediate = new DeferredResult<ApiResponse<OperationVO>>();
            immediate.setResult(ApiResponse.ok(current));
            return immediate;
        }
        return waitRegistry.registerSingle(id, waitSeconds, () -> operationService.get(id));
    }

    @GetMapping
    public DeferredResult<ApiResponse<Object>> list(
            @RequestParam(required = false) String ids,
            @RequestParam(defaultValue = "0") int waitSeconds,
            @RequestParam(defaultValue = "all") String waitFor,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        validateWaitSeconds(waitSeconds);
        if (ids != null && !ids.trim().isEmpty()) {
            if (!"all".equalsIgnoreCase(waitFor) && !"any".equalsIgnoreCase(waitFor)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "waitFor 仅支持 all 或 any");
            }
            List<Long> idList = parseIds(ids);
            List<OperationVO> current = operationService.listByIds(idList);
            // 请求里不存在的操作 id 必须立刻 404：否则长轮询会白等满 waitSeconds，最后只返回少一半的操作
            Long missingId = findMissingId(idList, current);
            if (missingId != null) {
                throw new CpaException(ErrorCode.NOT_FOUND, "操作记录不存在: " + missingId);
            }
            boolean waitAll = !"any".equalsIgnoreCase(waitFor);
            if (waitSeconds <= 0 || idList.isEmpty()
                    || OperationWaitRegistry.isBatchSatisfied(current, idList.size(), waitAll)) {
                DeferredResult<ApiResponse<Object>> immediate = new DeferredResult<ApiResponse<Object>>();
                immediate.setResult(ApiResponse.<Object>ok(current));
                return immediate;
            }
            return waitRegistry.registerBatch(idList, waitSeconds, waitFor, () -> operationService.listByIds(idList));
        }
        if (waitSeconds > 0) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "分页查询不支持 waitSeconds，请指定 ids 参数");
        }
        DeferredResult<ApiResponse<Object>> immediate = new DeferredResult<ApiResponse<Object>>();
        immediate.setResult(ApiResponse.<Object>ok(operationService.page(status, resourceType, resourceId, page, size)));
        return immediate;
    }

    private void validateWaitSeconds(int waitSeconds) {
        int maxWait = Math.max(1, properties.getOperation().getWaitMaxSeconds());
        if (waitSeconds < 0 || waitSeconds > maxWait) {
            throw new CpaException(ErrorCode.INVALID_PARAM,
                    "waitSeconds 必须在 0 到 " + maxWait + " 之间");
        }
    }

    /**
     * 找出请求里第一个不存在的操作 id（都存在时返回 null）
     */
    private static Long findMissingId(List<Long> requestedIds, List<OperationVO> found) {
        if (requestedIds == null || requestedIds.isEmpty()) {
            return null;
        }
        Set<Long> foundIds = new HashSet<Long>();
        if (found != null) {
            for (OperationVO vo : found) {
                if (vo != null && vo.getId() != null) {
                    foundIds.add(vo.getId());
                }
            }
        }
        for (Long id : requestedIds) {
            if (!foundIds.contains(id)) {
                return id;
            }
        }
        return null;
    }

    private static List<Long> parseIds(String raw) {
        String[] parts = raw.split(",");
        Set<Long> uniqueIds = new LinkedHashSet<Long>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                uniqueIds.add(Long.valueOf(trimmed));
            } catch (NumberFormatException ex) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "非法的 operation id: " + trimmed);
            }
        }
        if (uniqueIds.size() > 50) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "单次批量查询操作数不能超过 50");
        }
        return new ArrayList<Long>(uniqueIds);
    }
}
