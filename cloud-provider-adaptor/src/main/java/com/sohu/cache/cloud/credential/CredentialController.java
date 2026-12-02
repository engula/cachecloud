package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.credential.dto.AssumeRoleTemplateVO;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
import com.sohu.cache.cloud.credential.dto.UpdateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.VerifyResultVO;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import java.util.Collections;
import java.util.Map;

/**
 * 云凭证全生命周期管理接口（严禁日志打印请求体，敏感字段出参全部脱敏）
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

    @PutMapping("/{id}")
    public ApiResponse<Map<String, Object>> update(
            @PathVariable Long id,
            @RequestParam(defaultValue = "true") boolean verify,
            @Valid @RequestBody UpdateCredentialRequest req,
            HttpServletRequest request) {
        credentialService.update(id, req, verify, clientKey(request), request.getRemoteAddr());
        return ApiResponse.ok(Collections.<String, Object>singletonMap("id", id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable Long id, HttpServletRequest request) {
        credentialService.delete(id, clientKey(request), request.getRemoteAddr());
        return ApiResponse.ok(Collections.<String, Object>singletonMap("id", id));
    }

    @PostMapping("/{id}/verify")
    public ApiResponse<VerifyResultVO> verify(@PathVariable Long id, HttpServletRequest request) {
        return ApiResponse.ok(credentialService.verify(id, clientKey(request), request.getRemoteAddr()));
    }

    @PostMapping("/{id}/reset")
    public ApiResponse<Map<String, Object>> reset(@PathVariable Long id, HttpServletRequest request) {
        credentialService.reset(id, clientKey(request), request.getRemoteAddr());
        return ApiResponse.ok(Collections.<String, Object>singletonMap("id", id));
    }

    @GetMapping("/{id}/assume-role-template")
    public ApiResponse<AssumeRoleTemplateVO> assumeRoleTemplate(@PathVariable Long id, HttpServletRequest request) {
        return ApiResponse.ok(credentialService.assumeRoleTemplate(id, clientKey(request), request.getRemoteAddr()));
    }

    private static String clientKey(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestIdFilter.ATTR_CPA_CLIENT);
        return attr == null ? "unknown" : String.valueOf(attr);
    }
}
