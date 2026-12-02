package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.vm.dto.LaunchSettingVO;
import com.sohu.cache.cloud.vm.dto.LaunchSettingsBundleVO;
import com.sohu.cache.cloud.vm.dto.SaveLaunchSettingRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;

/**
 * 运行期默认启动/机型配置接口（/v1/launch-settings）
 */
@RestController
@RequestMapping("/v1/launch-settings")
public class LaunchSettingController {

    private final LaunchSettingService launchSettingService;

    public LaunchSettingController(LaunchSettingService launchSettingService) {
        this.launchSettingService = launchSettingService;
    }

    @GetMapping
    public ApiResponse<LaunchSettingsBundleVO> get(
            @RequestParam Long credentialId,
            @RequestParam String regionId,
            @RequestParam(required = false) String roleScope) {
        return ApiResponse.ok(launchSettingService.get(credentialId, regionId, roleScope));
    }

    @PutMapping
    public ApiResponse<LaunchSettingVO> save(
            @Valid @RequestBody SaveLaunchSettingRequest req,
            HttpServletRequest request) {
        return ApiResponse.ok(launchSettingService.save(req, clientKey(request), request.getRemoteAddr()));
    }

    private static String clientKey(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestIdFilter.ATTR_CPA_CLIENT);
        return attr == null ? "unknown" : String.valueOf(attr);
    }
}
