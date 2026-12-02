package com.sohu.cache.configuration;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * cachecloud-web 访问 cloud-provider-adaptor 的客户端与默认启动配置
 */
@Data
@ToString(exclude = "secretKey")
@ConfigurationProperties(prefix = "cachecloud.cloud.adaptor")
public class CloudAdaptorProperties {

    private String baseUrl = "http://127.0.0.1:8081";
    private String accessKey = "cachecloud-web";
    private String secretKey;
    private int connectTimeoutMs = 3000;
    private int readTimeoutMs = 45000;

    private String homeVpcId;
    private String homeRegionId;
    private List<String> allowedVpcIds = new ArrayList<String>();

    /**
     * 机房映射粒度：zone（默认，每个可用区一个机房）或 region
     */
    private String roomLevel = "zone";

    /**
     * 注册入主机池时的默认机器使用类型：0 专用 / 1 测试 / 2 混合 / 3 sentinel
     */
    private int defaultUseType = 0;

    /**
     * 按云厂商 code 配置的默认启动预选项（仅作预填，最终由适配器校验）
     */
    private Map<String, ProviderDefaults> defaults = new HashMap<String, ProviderDefaults>();

    @Data
    public static class ProviderDefaults {
        private String instanceType;
        private String imageId;
        private String zoneId;
        private Integer systemDiskGb;
        private Integer dataDiskGb;
    }
}
