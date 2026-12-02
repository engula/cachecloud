package com.sohu.cache.web.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.configuration.CloudAdaptorProperties;
import com.sohu.cache.exception.CloudAdaptorException;
import com.sohu.cache.web.vo.cloud.CloudAdaptorResponse;
import com.sohu.cache.web.vo.cloud.CloudCredentialVO;
import com.sohu.cache.web.vo.cloud.CloudImageVO;
import com.sohu.cache.web.vo.cloud.CloudInstanceSpecVO;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudPageResult;
import com.sohu.cache.web.vo.cloud.CloudProviderVO;
import com.sohu.cache.web.vo.cloud.CloudRegionVO;
import com.sohu.cache.web.vo.cloud.CloudSubnetVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CloudVpcVO;
import com.sohu.cache.web.vo.cloud.CloudZoneVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.CreateVmResult;
import com.sohu.cache.web.vo.cloud.EstimateVmResult;
import com.sohu.cache.web.vo.cloud.LaunchSettingVO;
import com.sohu.cache.web.vo.cloud.LaunchSettingsBundleVO;
import com.sohu.cache.web.vo.cloud.SaveLaunchSettingRequest;
import com.sohu.cache.web.vo.cloud.SyncVmResult;
import org.apache.commons.lang.StringUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * cloud-provider-adaptor HTTP 客户端封装：自动附加 HMAC 签名并统一解包响应信封与错误码
 */
@Component
public class CloudProviderAdaptorClient {

    private final RestTemplate restTemplate;
    private final CloudAdaptorProperties properties;
    private final ObjectMapper objectMapper;

    public CloudProviderAdaptorClient(@Qualifier("cloudAdaptorRestTemplate") RestTemplate restTemplate,
                                      CloudAdaptorProperties properties) {
        this.restTemplate = restTemplate;
        this.properties = properties;
        this.objectMapper = new ObjectMapper();
    }

    // ---- 厂商与凭证（只读脱敏视图） ----

    public List<CloudProviderVO> listProviders() {
        URI uri = uriBuilder("v1", "providers").build().encode().toUri();
        List<CloudProviderVO> list = exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<List<CloudProviderVO>>>() {});
        return list == null ? Collections.<CloudProviderVO>emptyList() : list;
    }

    public CloudPageResult<CloudCredentialVO> listCredentials(String providerCode, String authType, int page, int size) {
        UriComponentsBuilder uri = uriBuilder("v1", "credentials")
                .queryParam("page", page)
                .queryParam("size", size);
        if (StringUtils.isNotBlank(providerCode)) {
            uri.queryParam("providerCode", providerCode.trim());
        }
        if (StringUtils.isNotBlank(authType)) {
            uri.queryParam("authType", authType.trim());
        }
        return exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudPageResult<CloudCredentialVO>>>() {});
    }

    public CloudCredentialVO getCredential(Long id) {
        URI uri = uriBuilder("v1", "credentials", requirePathId(id, "credentialId")).build().encode().toUri();
        return exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudCredentialVO>>() {});
    }

    // ---- 元数据 ----

    public List<CloudRegionVO> listRegions(Long credentialId) {
        URI uri = uriBuilder("v1", "credentials", requirePathId(credentialId, "credentialId"), "regions")
                .build().encode().toUri();
        List<CloudRegionVO> list = exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<List<CloudRegionVO>>>() {});
        return list == null ? Collections.<CloudRegionVO>emptyList() : list;
    }

    public List<CloudZoneVO> listZones(Long credentialId, String regionId) {
        URI uri = uriBuilder("v1", "credentials", requirePathId(credentialId, "credentialId"),
                "regions", requirePathSegment(regionId, "regionId"), "zones")
                .build().encode().toUri();
        List<CloudZoneVO> list = exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<List<CloudZoneVO>>>() {});
        return list == null ? Collections.<CloudZoneVO>emptyList() : list;
    }

    public List<CloudInstanceSpecVO> listInstanceSpecs(Long credentialId, String regionId, String zoneId) {
        UriComponentsBuilder uri = uriBuilder("v1", "credentials", requirePathId(credentialId, "credentialId"),
                "regions", requirePathSegment(regionId, "regionId"), "specs");
        if (StringUtils.isNotBlank(zoneId)) {
            uri.queryParam("zoneId", zoneId.trim());
        }
        List<CloudInstanceSpecVO> list = exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<List<CloudInstanceSpecVO>>>() {});
        return list == null ? Collections.<CloudInstanceSpecVO>emptyList() : list;
    }

    public List<CloudImageVO> listImages(Long credentialId, String regionId, String osType) {
        UriComponentsBuilder uri = uriBuilder("v1", "credentials", requirePathId(credentialId, "credentialId"),
                "regions", requirePathSegment(regionId, "regionId"), "images");
        if (StringUtils.isNotBlank(osType)) {
            uri.queryParam("osType", osType.trim());
        }
        List<CloudImageVO> list = exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<List<CloudImageVO>>>() {});
        return list == null ? Collections.<CloudImageVO>emptyList() : list;
    }

    // ---- 启动配置代理（M4 启用服务端） ----

    public LaunchSettingsBundleVO getLaunchSettings(Long credentialId, String regionId, String roleScope) {
        UriComponentsBuilder uri = uriBuilder("v1", "launch-settings")
                .queryParam("credentialId", requirePathId(credentialId, "credentialId"))
                .queryParam("regionId", requirePathSegment(regionId, "regionId"));
        if (StringUtils.isNotBlank(roleScope)) {
            uri.queryParam("roleScope", roleScope.trim());
        }
        return exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<LaunchSettingsBundleVO>>() {});
    }

    public LaunchSettingVO saveLaunchSettings(SaveLaunchSettingRequest req) {
        URI uri = uriBuilder("v1", "launch-settings").build().encode().toUri();
        return exchange(HttpMethod.PUT, uri, req,
                new ParameterizedTypeReference<CloudAdaptorResponse<LaunchSettingVO>>() {});
    }

    // ---- 网络 ----

    public CloudPageResult<CloudVpcVO> listVpcs(Long credentialId, String regionId, String vpcId, int page, int size) {
        UriComponentsBuilder uri = uriBuilder("v1", "vpcs")
                .queryParam("page", page)
                .queryParam("size", size);
        if (credentialId != null) {
            uri.queryParam("credentialId", credentialId);
        }
        if (StringUtils.isNotBlank(regionId)) {
            uri.queryParam("regionId", regionId.trim());
        }
        if (StringUtils.isNotBlank(vpcId)) {
            uri.queryParam("vpcId", vpcId.trim());
        }
        return exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudPageResult<CloudVpcVO>>>() {});
    }

    public CloudPageResult<CloudSubnetVO> listSubnets(Long credentialId, String regionId, String vpcId, String zoneId, int page, int size) {
        UriComponentsBuilder uri = uriBuilder("v1", "subnets")
                .queryParam("page", page)
                .queryParam("size", size);
        if (credentialId != null) {
            uri.queryParam("credentialId", credentialId);
        }
        if (StringUtils.isNotBlank(regionId)) {
            uri.queryParam("regionId", regionId.trim());
        }
        if (StringUtils.isNotBlank(vpcId)) {
            uri.queryParam("vpcId", vpcId.trim());
        }
        if (StringUtils.isNotBlank(zoneId)) {
            uri.queryParam("zoneId", zoneId.trim());
        }
        return exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudPageResult<CloudSubnetVO>>>() {});
    }

    // ---- 云主机 ----

    public EstimateVmResult estimate(CreateCloudVmRequest req) {
        URI uri = uriBuilder("v1", "vms", "estimate").build().encode().toUri();
        return exchange(HttpMethod.POST, uri, req,
                new ParameterizedTypeReference<CloudAdaptorResponse<EstimateVmResult>>() {});
    }

    public CreateVmResult createVm(CreateCloudVmRequest req) {
        URI uri = uriBuilder("v1", "vms").build().encode().toUri();
        return exchange(HttpMethod.POST, uri, req,
                new ParameterizedTypeReference<CloudAdaptorResponse<CreateVmResult>>() {});
    }

    public CloudPageResult<CloudVmVO> listVms(Long credentialId,
                                              String regionId,
                                              String zoneId,
                                              String placementRole,
                                              String status,
                                              String ip,
                                              String hostPoolStatus,
                                              int page,
                                              int size) {
        UriComponentsBuilder uri = uriBuilder("v1", "vms")
                .queryParam("page", page)
                .queryParam("size", size);
        if (credentialId != null) {
            uri.queryParam("credentialId", credentialId);
        }
        if (StringUtils.isNotBlank(regionId)) {
            uri.queryParam("regionId", regionId.trim());
        }
        if (StringUtils.isNotBlank(zoneId)) {
            uri.queryParam("zoneId", zoneId.trim());
        }
        if (StringUtils.isNotBlank(placementRole)) {
            uri.queryParam("placementRole", placementRole.trim());
        }
        if (StringUtils.isNotBlank(status)) {
            uri.queryParam("status", status.trim());
        }
        if (StringUtils.isNotBlank(ip)) {
            uri.queryParam("ip", ip.trim());
        }
        if (StringUtils.isNotBlank(hostPoolStatus)) {
            uri.queryParam("hostPoolStatus", hostPoolStatus.trim());
        }
        return exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudPageResult<CloudVmVO>>>() {});
    }

    public CloudVmVO getVm(Long id, boolean refresh) {
        URI uri = uriBuilder("v1", "vms", requirePathId(id, "vmId"))
                .queryParam("refresh", refresh)
                .build().encode().toUri();
        return exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudVmVO>>() {});
    }

    public CloudVmVO getVmByIp(String ip) {
        URI uri = uriBuilder("v1", "vms", "by-ip", requirePathSegment(ip, "ip"))
                .build().encode().toUri();
        return exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudVmVO>>() {});
    }

    public SyncVmResult syncVms(Long credentialId, String regionId) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("credentialId", credentialId);
        body.put("regionId", regionId);
        URI uri = uriBuilder("v1", "vms", "sync").build().encode().toUri();
        return exchange(HttpMethod.POST, uri, body,
                new ParameterizedTypeReference<CloudAdaptorResponse<SyncVmResult>>() {});
    }

    public CloudOperationVO startVm(Long id) {
        URI uri = uriBuilder("v1", "vms", requirePathId(id, "vmId"), "start").build().encode().toUri();
        return exchange(HttpMethod.POST, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudOperationVO>>() {});
    }

    public CloudOperationVO stopVm(Long id, boolean force) {
        URI uri = uriBuilder("v1", "vms", requirePathId(id, "vmId"), "stop").build().encode().toUri();
        return exchange(HttpMethod.POST, uri,
                Collections.<String, Object>singletonMap("force", force),
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudOperationVO>>() {});
    }

    public CloudOperationVO rebootVm(Long id, boolean force) {
        URI uri = uriBuilder("v1", "vms", requirePathId(id, "vmId"), "reboot").build().encode().toUri();
        return exchange(HttpMethod.POST, uri,
                Collections.<String, Object>singletonMap("force", force),
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudOperationVO>>() {});
    }

    public CloudOperationVO deleteVm(Long id, boolean force) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("force", force);
        body.put("releaseDisks", true);
        URI uri = uriBuilder("v1", "vms", requirePathId(id, "vmId"), "delete").build().encode().toUri();
        return exchange(HttpMethod.POST, uri, body,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudOperationVO>>() {});
    }

    public CloudVmVO updateHostPool(Long id, String status) {
        URI uri = uriBuilder("v1", "vms", requirePathId(id, "vmId"), "host-pool").build().encode().toUri();
        return exchange(HttpMethod.PUT, uri,
                Collections.<String, Object>singletonMap("status", status),
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudVmVO>>() {});
    }

    // ---- 异步操作 ----

    public CloudOperationVO getOperation(Long id) {
        URI uri = uriBuilder("v1", "operations", requirePathId(id, "operationId")).build().encode().toUri();
        return exchange(HttpMethod.GET, uri, null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudOperationVO>>() {});
    }

    public CloudOperationVO getOperation(Long id, int waitSeconds) {
        UriComponentsBuilder uri = uriBuilder("v1", "operations", requirePathId(id, "operationId"));
        if (waitSeconds > 0) {
            uri.queryParam("waitSeconds", waitSeconds);
        }
        return exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<CloudOperationVO>>() {});
    }

    public List<CloudOperationVO> waitOperations(List<Long> ids, int waitSeconds, String waitFor) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                joined.append(',');
            }
            joined.append(ids.get(i));
        }
        UriComponentsBuilder uri = uriBuilder("v1", "operations")
                .queryParam("ids", joined.toString());
        if (waitSeconds > 0) {
            uri.queryParam("waitSeconds", waitSeconds);
        }
        if (StringUtils.isNotBlank(waitFor)) {
            uri.queryParam("waitFor", waitFor.trim());
        }
        List<CloudOperationVO> list = exchange(HttpMethod.GET, uri.build().encode().toUri(), null,
                new ParameterizedTypeReference<CloudAdaptorResponse<List<CloudOperationVO>>>() {});
        return list == null ? Collections.<CloudOperationVO>emptyList() : list;
    }

    // ---- 统一请求执行与错误解包 ----

    private UriComponentsBuilder uriBuilder(String... pathSegments) {
        String base = properties.getBaseUrl();
        if (base == null || base.trim().isEmpty()) {
            throw new CloudAdaptorException(500, "CONFIG_ERROR", "未配置 cachecloud.cloud.adaptor.base-url");
        }
        String trimmed = base.trim();
        String cleanBase = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        return UriComponentsBuilder.fromHttpUrl(cleanBase).pathSegment(pathSegments);
    }

    private static String requirePathId(Long id, String paramName) {
        if (id == null) {
            throw new CloudAdaptorException(400, "INVALID_PARAM", "缺少必要参数: " + paramName);
        }
        return String.valueOf(id);
    }

    private static String requirePathSegment(String value, String paramName) {
        if (StringUtils.isBlank(value)) {
            throw new CloudAdaptorException(400, "INVALID_PARAM", "缺少必要参数: " + paramName);
        }
        String trimmed = value.trim();
        if (trimmed.indexOf('/') >= 0 || trimmed.indexOf('\\') >= 0
                || trimmed.indexOf('?') >= 0 || trimmed.indexOf('#') >= 0
                || trimmed.contains("..")) {
            throw new CloudAdaptorException(400, "INVALID_PARAM", "参数 " + paramName + " 包含非法路径字符");
        }
        return trimmed;
    }

    private <T> T exchange(HttpMethod method,
                           URI uri,
                           Object body,
                           ParameterizedTypeReference<CloudAdaptorResponse<T>> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        HttpEntity<Object> entity = new HttpEntity<Object>(body, headers);

        try {
            ResponseEntity<String> raw = restTemplate.exchange(uri, method, entity, String.class);
            int status = raw.getStatusCodeValue();
            String rawBody = raw.getBody();
            if (status >= 200 && status < 300) {
                if (rawBody == null || rawBody.trim().isEmpty()) {
                    return null;
                }
                CloudAdaptorResponse<T> parsed = objectMapper.readValue(
                        rawBody, objectMapper.getTypeFactory().constructType(responseType.getType()));
                if (parsed == null) {
                    return null;
                }
                if (!parsed.isSuccess()) {
                    throw new CloudAdaptorException(status,
                            parsed.getCode() != null ? parsed.getCode() : "ADAPTOR_ERROR",
                            parsed.getMessage() != null ? parsed.getMessage() : "适配器返回失败响应",
                            parsed.getData());
                }
                return parsed.getData();
            }

            // 非 2xx：优先解析统一 JSON 错误信封
            if (rawBody != null && !rawBody.trim().isEmpty()) {
                try {
                    CloudAdaptorResponse<?> err = objectMapper.readValue(rawBody, CloudAdaptorResponse.class);
                    if (err != null && (err.getCode() != null || err.getMessage() != null)) {
                        throw new CloudAdaptorException(status,
                                err.getCode() != null ? err.getCode() : "HTTP_" + status,
                                err.getMessage() != null ? err.getMessage() : "适配器返回 HTTP " + status,
                                err.getData());
                    }
                } catch (CloudAdaptorException ex) {
                    throw ex;
                } catch (Exception ignored) {
                    // 非 JSON 响应体回落为原始文本
                }
            }
            throw new CloudAdaptorException(status, "HTTP_" + status,
                    "调用云适配器失败: HTTP " + status + (rawBody != null ? ", body=" + rawBody : ""));
        } catch (CloudAdaptorException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new CloudAdaptorException(502, "ADAPTOR_UNREACHABLE",
                    "无法连接云厂商适配器(" + properties.getBaseUrl() + "): " + ex.getMessage(), null, ex);
        } catch (Exception ex) {
            throw new CloudAdaptorException(500, "ADAPTOR_PARSE_ERROR",
                    "解析云厂商适配器响应失败: " + ex.getMessage(), null, ex);
        }
    }
}
