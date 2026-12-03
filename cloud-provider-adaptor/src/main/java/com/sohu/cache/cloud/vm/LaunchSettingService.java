package com.sohu.cache.cloud.vm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.AuditLogService;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.InstanceCatalogService;
import com.sohu.cache.cloud.provider.MetadataService;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.vm.dao.CloudLaunchSettingDao;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.LaunchSettingVO;
import com.sohu.cache.cloud.vm.dto.LaunchSettingsBundleVO;
import com.sohu.cache.cloud.vm.dto.SaveLaunchSettingRequest;
import com.sohu.cache.cloud.vm.entity.CloudLaunchSetting;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 运行期可配置的默认启动/机型参数服务（§3.7）：
 * 按 (credentialId, regionId, roleScope=DEFAULT|DATA|SENTINEL) 持久化，保存时实时校验目录与 VmRules，
 * 合并顺序：roleScope (DATA/SENTINEL) -> DEFAULT -> YAML 默认。
 */
@Service
public class LaunchSettingService {

    private static final String RESOURCE_LAUNCH_SETTING = "LAUNCH_SETTING";
    private static final Set<String> VALID_LAUNCH_SCOPES = new HashSet<String>(
            Arrays.asList("DEFAULT", "DATA", "SENTINEL", "PRIMARY", "REPLICA"));

    private final CloudLaunchSettingDao launchSettingDao;
    private final CredentialService credentialService;
    private final CloudProviderRegistry providerRegistry;
    private final MetadataService metadataService;
    private final InstanceCatalogService catalogService;
    private final LaunchRequestValidator validator;
    private final VmRules vmRules;
    private final AuditLogService auditLogService;
    private final CpaProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LaunchSettingService(CloudLaunchSettingDao launchSettingDao,
                                CredentialService credentialService,
                                CloudProviderRegistry providerRegistry,
                                MetadataService metadataService,
                                InstanceCatalogService catalogService,
                                LaunchRequestValidator validator,
                                VmRules vmRules,
                                AuditLogService auditLogService,
                                CpaProperties properties) {
        this.launchSettingDao = launchSettingDao;
        this.credentialService = credentialService;
        this.providerRegistry = providerRegistry;
        this.metadataService = metadataService;
        this.catalogService = catalogService;
        this.validator = validator;
        this.vmRules = vmRules;
        this.auditLogService = auditLogService;
        this.properties = properties == null ? new CpaProperties() : properties;
    }

    public LaunchSettingsBundleVO get(Long credentialId, String regionId, String roleScope) {
        if (credentialId == null || isBlank(regionId)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "credentialId 与 regionId 不能为空");
        }
        String region = regionId.trim();
        CloudCredential cred = credentialService.loadDto(credentialId);
        List<CloudLaunchSetting> rows = launchSettingDao.selectByCredentialAndRegion(credentialId, region);
        List<LaunchSettingVO> settingVos = new ArrayList<LaunchSettingVO>();
        Map<String, CloudLaunchSetting> byScope = new LinkedHashMap<String, CloudLaunchSetting>();
        if (rows != null) {
            for (CloudLaunchSetting row : rows) {
                settingVos.add(toVo(row));
                byScope.put(row.getRoleScope(), row);
            }
        }

        String normalizedScope = normalizeRoleScope(roleScope);
        LaunchSettingVO effective = buildEffective(cred.getId(), cred.getProviderCode(), region, normalizedScope, byScope);

        LaunchSettingsBundleVO.RulesVO rulesVo = new LaunchSettingsBundleVO.RulesVO();
        rulesVo.setMinVcpu(vmRules.getMinVcpu());
        rulesVo.setAllowArm64(vmRules.isAllowArm64());
        rulesVo.setAllowedFamilies(vmRules.allowedFamilies(cred.getProviderCode()));

        LaunchSettingsBundleVO bundle = new LaunchSettingsBundleVO();
        bundle.setSettings(settingVos);
        bundle.setEffective(effective);
        bundle.setRules(rulesVo);
        return bundle;
    }

    public LaunchSettingVO resolveEffective(Long credentialId, String providerCode, String regionId, String placementRole) {
        String scope = mapPlacementRoleToScope(placementRole);
        List<CloudLaunchSetting> rows = launchSettingDao.selectByCredentialAndRegion(credentialId, regionId);
        Map<String, CloudLaunchSetting> byScope = new LinkedHashMap<String, CloudLaunchSetting>();
        if (rows != null) {
            for (CloudLaunchSetting row : rows) {
                byScope.put(row.getRoleScope(), row);
            }
        }
        return buildEffective(credentialId, providerCode, regionId, scope, byScope);
    }

    public LaunchSettingVO save(SaveLaunchSettingRequest req, String clientKey, String clientIp) {
        if (req == null || req.getCredentialId() == null || isBlank(req.getRegionId())) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "credentialId 与 regionId 不能为空");
        }
        String region = req.getRegionId().trim();
        String rawScope = isBlank(req.getRoleScope()) ? "DEFAULT" : req.getRoleScope().trim().toUpperCase();
        if (!VALID_LAUNCH_SCOPES.contains(rawScope)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "roleScope 仅支持 DEFAULT / DATA / SENTINEL / PRIMARY / REPLICA");
        }
        // PRIMARY / REPLICA 为 DATA 的别名，落库统一归一到 DATA
        String scope = normalizeRoleScope(rawScope);

        CloudCredential cred = credentialService.loadDto(req.getCredentialId());
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());

        // 补丁语义：请求体中未出现的字段保持原值，显式 null 才清空
        CloudLaunchSetting existing = launchSettingDao.selectOne(cred.getId(), region, scope);
        CloudLaunchSetting entity = existing != null ? existing : new CloudLaunchSetting();
        entity.setCredentialId(cred.getId());
        entity.setProviderCode(cred.getProviderCode());
        entity.setRegionId(region);
        entity.setRoleScope(scope);
        applyPatch(entity, req);
        entity.setUpdatedBy(clientKey);

        // 目标 VPC：请求显式指定优先，否则回落到运维配置的主 VPC
        String targetVpcId = resolveTargetVpcId(req);

        // 实时拉取可用区、规格目录、镜像与子网列表做保存期强校验
        Set<String> validZones = new LinkedHashSet<String>();
        List<Zone> zones = metadataService.listZones(cred.getId(), region);
        if (zones != null) {
            for (Zone z : zones) {
                if (z != null && !isBlank(z.getZoneId())) {
                    validZones.add(z.getZoneId());
                }
            }
        }
        Map<String, List<InstanceSpec>> catalogByZone = new LinkedHashMap<String, List<InstanceSpec>>();
        String targetZone = isBlank(entity.getZoneId()) ? "" : entity.getZoneId().trim();
        catalogByZone.put(targetZone, catalogService.list(cred.getId(), region, isBlank(targetZone) ? null : targetZone));

        List<Image> images = metadataService.listImages(cred.getId(), region, null);
        Map<String, Subnet> subnetsById = new LinkedHashMap<String, Subnet>();
        List<Subnet> liveSubnets = provider.listSubnets(cred, region, null, null);
        if (liveSubnets != null) {
            for (Subnet s : liveSubnets) {
                if (s != null && !isBlank(s.getSubnetId())) {
                    subnetsById.put(s.getSubnetId(), s);
                }
            }
        }

        List<String> problems = validator.validateLaunchDefaults(
                toEffectiveRequest(entity, rawScope), catalogByZone, images, subnetsById, validZones, vmRules, targetVpcId);
        if (!problems.isEmpty()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, String.join("; ", problems),
                    Collections.<String, Object>singletonMap("problems", problems));
        }

        if (existing == null) {
            try {
                launchSettingDao.insert(entity);
            } catch (DuplicateKeyException ex) {
                throw new CpaException(ErrorCode.CONFLICT,
                        "启动配置已存在（credentialId/regionId/roleScope 唯一），请稍后重试");
            }
        } else {
            launchSettingDao.updateById(entity);
        }

        String auditDetail = "region=" + region + " scope=" + scope
                + " instanceType=" + safe(entity.getInstanceType())
                + " zoneId=" + safe(entity.getZoneId());
        auditLogService.log(clientKey, "UPDATE", RESOURCE_LAUNCH_SETTING,
                cred.getId() + ":" + region + ":" + scope, auditDetail, clientIp);

        return toVo(entity);
    }

    /**
     * 按补丁语义合并请求字段：未出现的字段保持原值，显式 null 清空
     */
    private void applyPatch(CloudLaunchSetting entity, SaveLaunchSettingRequest req) {
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_INSTANCE_TYPE)) {
            entity.setInstanceType(trimToNull(req.getInstanceType()));
        }
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_IMAGE_ID)) {
            entity.setImageId(trimToNull(req.getImageId()));
        }
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_ZONE_ID)) {
            entity.setZoneId(trimToNull(req.getZoneId()));
        }
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_SUBNET_ID)) {
            entity.setSubnetId(trimToNull(req.getSubnetId()));
        }
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_ZONE_PLAN)) {
            entity.setZonePlanJson(toJson(req.getZonePlan()));
        }
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_SYSTEM_DISK_GB)) {
            entity.setSystemDiskGb(req.getSystemDiskGb());
        }
        if (req.isPresent(SaveLaunchSettingRequest.FIELD_DATA_DISK_GB)) {
            entity.setDataDiskGb(req.getDataDiskGb());
        }
    }

    /**
     * 用合并后的有效值构造校验请求（roleScope 用调用方原始值做合法性校验）
     */
    private SaveLaunchSettingRequest toEffectiveRequest(CloudLaunchSetting entity, String rawScope) {
        SaveLaunchSettingRequest merged = new SaveLaunchSettingRequest();
        merged.setCredentialId(entity.getCredentialId());
        merged.setRegionId(entity.getRegionId());
        merged.setRoleScope(rawScope);
        merged.setInstanceType(entity.getInstanceType());
        merged.setImageId(entity.getImageId());
        merged.setZoneId(entity.getZoneId());
        merged.setSubnetId(entity.getSubnetId());
        merged.setZonePlan(parseZonePlan(entity.getZonePlanJson()));
        merged.setSystemDiskGb(entity.getSystemDiskGb());
        merged.setDataDiskGb(entity.getDataDiskGb());
        return merged;
    }

    private String resolveTargetVpcId(SaveLaunchSettingRequest req) {
        if (!isBlank(req.getVpcId())) {
            return req.getVpcId().trim();
        }
        CpaProperties.Home home = properties.getNetwork().getHome();
        if (home == null || isBlank(home.getVpcId())) {
            return null;
        }
        return home.getVpcId().trim();
    }

    public static String mapPlacementRoleToScope(String placementRole) {
        if (isBlank(placementRole)) {
            return "DEFAULT";
        }
        String upper = placementRole.trim().toUpperCase();
        if ("PRIMARY".equals(upper) || "REPLICA".equals(upper) || "DATA".equals(upper)) {
            return "DATA";
        }
        if ("SENTINEL".equals(upper)) {
            return "SENTINEL";
        }
        return "DEFAULT";
    }

    private static String normalizeRoleScope(String roleScope) {
        if (isBlank(roleScope)) {
            return "DEFAULT";
        }
        String upper = roleScope.trim().toUpperCase();
        if ("DATA".equals(upper) || "SENTINEL".equals(upper) || "DEFAULT".equals(upper)) {
            return upper;
        }
        return mapPlacementRoleToScope(upper);
    }

    private LaunchSettingVO buildEffective(Long credentialId,
                                           String providerCode,
                                           String regionId,
                                           String scope,
                                           Map<String, CloudLaunchSetting> byScope) {
        CloudLaunchSetting specific = "DEFAULT".equals(scope) ? null : byScope.get(scope);
        CloudLaunchSetting fallback = byScope.get("DEFAULT");

        LaunchSettingVO eff = new LaunchSettingVO();
        eff.setCredentialId(credentialId);
        eff.setProviderCode(providerCode);
        eff.setRegionId(regionId);
        eff.setRoleScope(scope);
        eff.setInstanceType(firstNonBlank(
                specific == null ? null : specific.getInstanceType(),
                fallback == null ? null : fallback.getInstanceType(),
                vmRules.defaultInstanceType(providerCode)));
        eff.setImageId(firstNonBlank(
                specific == null ? null : specific.getImageId(),
                fallback == null ? null : fallback.getImageId(),
                null));
        eff.setZoneId(firstNonBlank(
                specific == null ? null : specific.getZoneId(),
                fallback == null ? null : fallback.getZoneId(),
                null));
        eff.setSubnetId(firstNonBlank(
                specific == null ? null : specific.getSubnetId(),
                fallback == null ? null : fallback.getSubnetId(),
                null));
        String zpJson = firstNonBlank(
                specific == null ? null : specific.getZonePlanJson(),
                fallback == null ? null : fallback.getZonePlanJson(),
                null);
        eff.setZonePlan(parseZonePlan(zpJson));
        eff.setSystemDiskGb(firstNonNull(
                specific == null ? null : specific.getSystemDiskGb(),
                fallback == null ? null : fallback.getSystemDiskGb()));
        eff.setDataDiskGb(firstNonNull(
                specific == null ? null : specific.getDataDiskGb(),
                fallback == null ? null : fallback.getDataDiskGb()));
        return eff;
    }

    private LaunchSettingVO toVo(CloudLaunchSetting entity) {
        LaunchSettingVO vo = new LaunchSettingVO();
        vo.setId(entity.getId());
        vo.setCredentialId(entity.getCredentialId());
        vo.setProviderCode(entity.getProviderCode());
        vo.setRegionId(entity.getRegionId());
        vo.setRoleScope(entity.getRoleScope());
        vo.setInstanceType(entity.getInstanceType());
        vo.setImageId(entity.getImageId());
        vo.setZoneId(entity.getZoneId());
        vo.setSubnetId(entity.getSubnetId());
        vo.setZonePlan(parseZonePlan(entity.getZonePlanJson()));
        vo.setSystemDiskGb(entity.getSystemDiskGb());
        vo.setDataDiskGb(entity.getDataDiskGb());
        vo.setUpdatedBy(entity.getUpdatedBy());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    private String toJson(CreateVmRequest.ZonePlan zp) {
        if (zp == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(zp);
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "序列化 zonePlan 失败: " + ex.getMessage());
        }
    }

    private CreateVmRequest.ZonePlan parseZonePlan(String json) {
        if (isBlank(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, CreateVmRequest.ZonePlan.class);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String firstNonBlank(String a, String b, String c) {
        if (!isBlank(a)) {
            return a.trim();
        }
        if (!isBlank(b)) {
            return b.trim();
        }
        return isBlank(c) ? null : c.trim();
    }

    private static Integer firstNonNull(Integer a, Integer b) {
        return a != null ? a : b;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
