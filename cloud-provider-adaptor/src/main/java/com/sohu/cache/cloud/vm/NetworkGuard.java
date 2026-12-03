package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 同 VPC 网络可达性守卫（§3.16）：
 * 支持 strict / warn / off 三种模式，在发起任何计费云 API 调用前阻断跨 VPC/跨区域误操作，并在启动期做宿主机元数据自检。
 */
@Component
public class NetworkGuard {

    private static final Logger log = LoggerFactory.getLogger(NetworkGuard.class);

    private final CpaProperties properties;
    private final InstanceMetadataDetector metadataDetector;

    public NetworkGuard(CpaProperties properties, InstanceMetadataDetector metadataDetector) {
        this.properties = properties == null ? new CpaProperties() : properties;
        this.metadataDetector = metadataDetector;
    }

    /**
     * 校验目标 (regionId, vpcId) 是否在主 VPC 或对等 VPC 白名单中。
     * strict 模式不通过时直接抛出 409 VPC_MISMATCH；warn 模式记录告警并返回告警文本；off 模式跳过。
     */
    public Optional<String> checkTargetVpc(String targetRegionId, String targetVpcId) {
        String mode = normalizedMode();
        if ("off".equals(mode)) {
            return Optional.empty();
        }
        CpaProperties.Home home = properties.getNetwork().getHome();
        String homeVpc = trimToEmpty(home.getVpcId());
        String homeRegion = trimToEmpty(home.getRegionId());
        String targetVpc = trimToEmpty(targetVpcId);
        String targetRegion = trimToEmpty(targetRegionId);

        boolean vpcMatch = !homeVpc.isEmpty() && (homeVpc.equals(targetVpc) || isAllowedPeeredVpc(targetVpc));
        boolean regionMatch = homeRegion.isEmpty() || homeRegion.equals(targetRegion);

        if (vpcMatch && regionMatch) {
            return Optional.empty();
        }

        String msg = "目标VPC " + targetVpc + "(region " + targetRegion
                + ") 不是CacheCloud所在VPC " + homeVpc + "(" + homeRegion
                + "), 无法访问其中主机; 如已配置VPC对等连接请加入 cpa.network.allowed-vpcs";
        if ("strict".equals(mode)) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("targetVpcId", targetVpc);
            data.put("targetRegionId", targetRegion);
            data.put("homeVpcId", homeVpc);
            data.put("homeRegionId", homeRegion);
            data.put("enforceMode", mode);
            throw new CpaException(ErrorCode.VPC_MISMATCH, msg, data);
        }
        log.warn("[NetworkGuard warn] {}", msg);
        return Optional.of(msg);
    }

    /**
     * 校验创建新 VPC 请求：strict 模式下拒绝新建 VPC（要求通过 /v1/vpcs/sync 纳管既有主 VPC）
     */
    public Optional<String> checkCreateVpc(String targetRegionId) {
        String mode = normalizedMode();
        if ("off".equals(mode)) {
            return Optional.empty();
        }
        CpaProperties.Home home = properties.getNetwork().getHome();
        String homeVpc = trimToEmpty(home.getVpcId());
        String homeRegion = trimToEmpty(home.getRegionId());
        String msg = "当前网络守卫模式(" + mode + ")禁止通过适配器新建 VPC，请通过 POST /v1/vpcs/sync 纳管 CacheCloud 所在主 VPC "
                + homeVpc + "(" + homeRegion + ")";
        if ("strict".equals(mode)) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("targetRegionId", trimToEmpty(targetRegionId));
            data.put("homeVpcId", homeVpc);
            data.put("homeRegionId", homeRegion);
            data.put("enforceMode", mode);
            throw new CpaException(ErrorCode.VPC_MISMATCH, msg, data);
        }
        log.warn("[NetworkGuard warn] {}", msg);
        return Optional.of(msg);
    }

    /**
     * 启动期元数据自检（仅 strict 模式执行）：若探测到的宿主机 VPC/区域与配置不一致，拒绝启动；
     * 若元数据无法探测（IMDSv2 hop limit、容器无元数据路由、非云主机），同样拒绝启动，
     * 避免 strict 模式静默降级为“只信任声明式配置”。
     */
    public void verifyStartupHomeNetwork() {
        if (!"strict".equals(normalizedMode())) {
            return;
        }
        CpaProperties.Home home = properties.getNetwork().getHome();
        String providerCode = home == null ? null : home.getProviderCode();
        if (isLocalProvider(providerCode)) {
            log.info("本地 provider({}) 无云元数据概念，跳过宿主机主网自检", providerCode);
            return;
        }
        if (home == null) {
            throw new IllegalStateException("strict 模式下必须完整配置 cpa.network.home (provider-code/region-id/vpc-id/private-ip)");
        }
        Optional<InstanceMetadataDetector.DetectedMetadata> detectedOpt =
                metadataDetector == null ? Optional.<InstanceMetadataDetector.DetectedMetadata>empty()
                        : metadataDetector.detect(providerCode);
        if (!detectedOpt.isPresent()) {
            throw new IllegalStateException("strict 模式下无法探测宿主机云元数据，无法确认 cpa.network.home.vpc-id/region-id "
                    + "与宿主机实际所在网络一致，拒绝启动；如确认配置无误请将 cpa.network.enforce-mode 调整为 warn 或 off");
        }
        InstanceMetadataDetector.DetectedMetadata detected = detectedOpt.get();
        boolean vpcOk = trimToEmpty(home.getVpcId()).equals(trimToEmpty(detected.getVpcId()));
        boolean regionOk = trimToEmpty(home.getRegionId()).equals(trimToEmpty(detected.getRegionId()));
        if (!vpcOk || !regionOk) {
            throw new IllegalStateException("当前主机位于 VPC " + detected.getVpcId() + "/" + detected.getRegionId()
                    + ", 与 cpa.network.home 配置 " + home.getVpcId() + "/" + home.getRegionId() + " 不一致");
        }
        log.info("宿主机云元数据自检一致: provider={}, vpcId={}, regionId={}",
                detected.getProviderCode(), detected.getVpcId(), detected.getRegionId());
    }

    private static boolean isLocalProvider(String providerCode) {
        return "docker".equalsIgnoreCase(providerCode) || "mock".equalsIgnoreCase(providerCode);
    }

    private boolean isAllowedPeeredVpc(String targetVpc) {
        List<String> allowed = properties.getNetwork().getAllowedVpcs();
        if (allowed == null || allowed.isEmpty()) {
            return false;
        }
        for (String v : allowed) {
            if (v != null && targetVpc.equals(v.trim())) {
                return true;
            }
        }
        return false;
    }

    private String normalizedMode() {
        String raw = properties.getNetwork().getEnforceMode();
        return raw == null ? "strict" : raw.trim().toLowerCase();
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }
}
