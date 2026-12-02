package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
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
import java.util.Collections;
import java.util.Map;

/**
 * 云凭证管理接口（M1 子集：列表、详情、创建、删除；严禁日志打印请求体）
 */
@RestController
@RequestMapping("/v1/credentials")
public class CredentialController {

    private final CredentialService credentialService;

    public CredentialController(CredentialService credentialService) {
        this.credentialService = credentialService;
    }

    @GetMapping
    public ApiResponse<PageResult<CredentialVO>> list(
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) String authType,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        return ApiResponse.ok(credentialService.page(
                providerCode, authType, page, size, clientKey(request), request.getRemoteAddr()));
    }

    @GetMapping("/{id}")
    public ApiResponse<CredentialVO> get(@PathVariable Long id, HttpServletRequest request) {
        return ApiResponse.ok(credentialService.get(id, clientKey(request), request.getRemoteAddr()));
    }

    @PostMapping
    public ApiResponse<CreateCredentialResponse> create(
            @RequestParam(defaultValue = "true") boolean verify,
            @Valid @RequestBody CreateCredentialRequest req,
            HttpServletRequest request) {
        return ApiResponse.ok(credentialService.create(req, verify, clientKey(request), request.getRemoteAddr()));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable Long id, HttpServletRequest request) {
        credentialService.delete(id, clientKey(request), request.getRemoteAddr());
        return ApiResponse.ok(Collections.<String, Object>singletonMap("id", id));
    }

    private static String clientKey(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestIdFilter.ATTR_CPA_CLIENT);
        return attr == null ? "unknown" : String.valueOf(attr);
    }
}
