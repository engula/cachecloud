package com.sohu.cache.cloud.vm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.docker.DockerCloudProvider;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.SecurityGroupSpec;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新建云主机初始化编排：安全组幂等确保、SSH 密钥对委托、脱敏请求快照构建（严禁持久化密钥或 userData）
 */
@Service
public class VmBootstrapService {

    private final CpaProperties properties;
    private final CloudProviderRegistry providerRegistry;
    private final SshKeyPairService sshKeyPairService;
    private final ObjectMapper objectMapper;

    public VmBootstrapService(CpaProperties properties,
                              CloudProviderRegistry providerRegistry,
                              SshKeyPairService sshKeyPairService) {
        this.properties = properties;
        this.providerRegistry = providerRegistry;
        this.sshKeyPairService = sshKeyPairService;
        this.objectMapper = new ObjectMapper();
    }

    public SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId) {
        return sshKeyPairService.ensure(credential, regionId);
    }

    /**
     * 为真实云厂商生成 Base64 编码的 cloud-init user-data（本地 Docker 模式返回 null，改由容器环境变量注入）
     *
     * <p>SSH 模式始终取运维配置 cpa.bootstrap.ssh-mode，请求方无法覆盖。</p>
     */
    public String renderUserDataBase64(String providerCode) {
        if (DockerCloudProvider.CODE.equalsIgnoreCase(providerCode)) {
            return null;
        }
        return CloudInitUserData.renderBase64(properties.getBootstrap());
    }

    /**
     * 幂等确保默认安全组
     *
     * @param subnetCidrs 本次部署涉及的全部子网 CIDR（多可用区/多子网时逐个放通，缺一个副本就无法与主节点通信）
     */
    public String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, List<String> subnetCidrs) {
        CpaProperties.Bootstrap bootstrap = properties.getBootstrap();
        List<String> sshCidrs = new ArrayList<String>();
        if (bootstrap.getAllowSshCidrs() != null) {
            sshCidrs.addAll(bootstrap.getAllowSshCidrs());
        }
        List<String> redisCidrs = new ArrayList<String>();
        if (bootstrap.getAllowRedisCidrs() != null) {
            redisCidrs.addAll(bootstrap.getAllowRedisCidrs());
        }
        String homeIp = properties.getNetwork().getHome().getPrivateIp();
        if (homeIp != null && !homeIp.trim().isEmpty()) {
            String hostIp = homeIp.trim();
            if (hostIp.contains("/")) {
                // 带掩码前缀会被云厂商归一化成网段，导致 SSH/Redis 放通范围被悄悄放大
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "cpa.network.home.private-ip 必须是单个主机 IP（不允许带掩码前缀）: " + hostIp);
            }
            String homeCidr = hostIp + "/32";
            if (!sshCidrs.contains(homeCidr)) {
                sshCidrs.add(homeCidr);
            }
            if (!redisCidrs.contains(homeCidr)) {
                redisCidrs.add(homeCidr);
            }
        }
        SecurityGroupSpec spec = new SecurityGroupSpec(
                bootstrap.getSecurityGroupName(), sshCidrs, redisCidrs,
                subnetCidrs == null ? Collections.<String>emptyList() : new ArrayList<String>(subnetCidrs));
        CloudProvider provider = providerRegistry.get(credential.getProviderCode());
        return provider.ensureSecurityGroup(credential, regionId, vpcId, spec);
    }

    /**
     * 仅按白名单字段构建 cloud_operation.request_json，绝不写入 userData、SSH 密码或密钥
     */
    public String buildSafeRequestJson(CreateVmRequest req,
                                       InstanceSpec spec,
                                       String resolvedRegionId,
                                       String resolvedVpcId,
                                       String resolvedZoneId,
                                       String resolvedSubnetId) {
        return buildSafeRequestJson(req, spec, resolvedRegionId, resolvedVpcId, resolvedZoneId, resolvedSubnetId,
                Collections.<String>emptyList());
    }

    /**
     * 仅按白名单字段构建 cloud_operation.request_json，绝不写入 userData、SSH 密码或密钥
     */
    public String buildSafeRequestJson(CreateVmRequest req,
                                       InstanceSpec spec,
                                       String resolvedRegionId,
                                       String resolvedVpcId,
                                       String resolvedZoneId,
                                       String resolvedSubnetId,
                                       List<String> warnings) {
        Map<String, Object> safe = new LinkedHashMap<String, Object>();
        safe.put("credentialId", req.getCredentialId());
        safe.put("regionId", resolvedRegionId);
        safe.put("zoneId", resolvedZoneId);
        safe.put("vpcId", resolvedVpcId);
        safe.put("subnetId", resolvedSubnetId);
        safe.put("instanceType", spec != null ? spec.getInstanceType() : req.getInstanceType());
        safe.put("imageId", req.getImageId());
        safe.put("count", req.getCount() == null ? 1 : req.getCount());
        safe.put("namePrefix", req.getNamePrefix());
        safe.put("chargeType", req.getChargeType() == null ? "PostPaid" : req.getChargeType());
        safe.put("systemDiskGb", req.getSystemDiskGb());
        safe.put("dataDiskGb", req.getDataDiskGb());
        safe.put("placementRole", req.getPlacementRole() == null ? "ANY" : req.getPlacementRole());
        safe.put("affinityGroup", req.getAffinityGroup());
        safe.put("idempotencyKey", req.getIdempotencyKey());
        safe.put("assignPublicIp", Boolean.TRUE.equals(req.getAssignPublicIp()));
        safe.put("sshMode", effectiveSshMode());
        if (warnings != null && !warnings.isEmpty()) {
            safe.put("warnings", new ArrayList<String>(warnings));
        }
        try {
            return objectMapper.writeValueAsString(safe);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    /**
     * 实际生效的 SSH 模式：始终以运维配置 cpa.bootstrap.ssh-mode 为准，请求不可覆盖
     */
    public String effectiveSshMode() {
        String mode = properties.getBootstrap().getSshMode();
        return isBlank(mode) ? "password" : mode.trim();
    }

    public String buildVmExtraJson(SshKeyPairRef keyPair, String securityGroupId) {
        Map<String, Object> extra = new LinkedHashMap<String, Object>();
        if (securityGroupId != null && !securityGroupId.isEmpty()) {
            extra.put("securityGroupId", securityGroupId);
        }
        if (keyPair != null) {
            extra.put("sshKeyPairName", keyPair.getName());
            extra.put("sshKeyFingerprint", keyPair.getFingerprint());
        }
        if (extra.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(extra);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
