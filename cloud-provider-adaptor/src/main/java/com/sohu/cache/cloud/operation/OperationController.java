package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 异步操作查询接口（M2 提供短轮询；M4.4 增加 waitSeconds 长轮询）
 */
@RestController
@RequestMapping("/v1/operations")
public class OperationController {

    private final OperationService operationService;

    public OperationController(OperationService operationService) {
        this.operationService = operationService;
    }

    @GetMapping("/{id}")
    public ApiResponse<OperationVO> get(@PathVariable Long id) {
        return ApiResponse.ok(operationService.get(id));
    }

    @GetMapping
    public ApiResponse<Object> list(
            @RequestParam(required = false) String ids,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (ids != null && !ids.trim().isEmpty()) {
            return ApiResponse.ok(operationService.listByIds(parseIds(ids)));
        }
        return ApiResponse.ok(operationService.page(status, resourceType, resourceId, page, size));
    }

    private static List<Long> parseIds(String raw) {
        String[] parts = raw.split(",");
        List<Long> ids = new ArrayList<Long>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.valueOf(trimmed));
            } catch (NumberFormatException ex) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "非法的 operation id: " + trimmed);
            }
        }
        if (ids.size() > 50) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "单次批量查询操作数不能超过 50");
        }
        return ids;
    }
}
