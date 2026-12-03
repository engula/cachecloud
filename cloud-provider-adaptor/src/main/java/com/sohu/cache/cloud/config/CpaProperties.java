package com.sohu.cache.cloud.config;

import com.sohu.cache.cloud.security.ClientKey;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * cloud-provider-adaptor 统一配置模型（前缀 cpa）
 */
@Data
@Component
@ConfigurationProperties(prefix = "cpa")
public class CpaProperties {

    private Security security = new Security();
    private Credential credential = new Credential();
    private Provider provider = new Provider();
    private Operation operation = new Operation();
    private Bootstrap bootstrap = new Bootstrap();
    private Mock mock = new Mock();
    private Docker docker = new Docker();
    private Vm vm = new Vm();
    private String priceTableFile = "classpath:price-table.json";
    private Network network = new Network();

    @Data
    public static class Security {
        private int clockSkewSeconds = 300;
        private List<String> allowedCidrs = new ArrayList<String>();
        private List<ClientKey> clients = new ArrayList<ClientKey>();
    }

    @Data
    @ToString(exclude = "encryptKey")
    public static class Credential {
        private String encryptKey;
        private int tokenExpiryWarnMinutes = 15;
        private int defaultRoleDurationSeconds = 3600;
    }

    @Data
    public static class Provider {
        private int metadataCacheMinutes = 10;
        private int defaultTimeoutMs = 20000;
        private Aws aws = new Aws();
        private Gcp gcp = new Gcp();
    }

    @Data
    public static class Aws {
        private String defaultRegion = "us-east-1";
        private String stsRegion = "us-east-1";
        private String imageOwnerIds = "amazon,099720109477";
    }

    @Data
    public static class Gcp {
        private String defaultRegion = "us-central1";
        private String imageProjects = "ubuntu-os-cloud,debian-cloud";
        private String computeBaseUrl = "https://compute.googleapis.com/compute/v1";
    }

    @Data
    public static class Operation {
        private long pollIntervalMs = 10000L;
        private int timeoutMinutes = 30;
        private int waitMaxSeconds = 30;
        private int sshProbeTimeoutMinutes = 5;
        private boolean sshProbeEnabled = true;
    }

    @Data
    @ToString(exclude = {"sshPassword", "sshPublicKey"})
    public static class Bootstrap {
        private String sshUser = "cachecloud-open";
        private String sshMode = "password";
        private String sshPassword;
        private String sshPublicKey;
        private int sshUid = 400;
        private String keyPairName = "cachecloud-web";
        private boolean importKeyPair = true;
        private List<String> allowSshCidrs = new ArrayList<String>(Collections.singletonList("127.0.0.1/32"));
        private List<String> allowRedisCidrs = new ArrayList<String>(Collections.singletonList("127.0.0.1/32"));
        private String securityGroupName = "cachecloud-redis-sg";
    }

    @Data
    public static class Mock {
        private boolean enabled = false;
    }

    @Data
    public static class Docker {
        private boolean enabled = false;
        private String network = "cpa-devnet";
        private String subnetCidr = "172.28.0.0/24";
        private String ipStart = "172.28.0.11";
        private String zones = "devnet-1,devnet-2";
        private String images = "cpa-dev-vm:ubuntu-22.04(ubuntu),cpa-dev-vm:debian-12(debian)";
        private String instanceSpecs = "dev-1vcpu-2gb(1,2048,x86_64),dev-2vcpu-4gb(2,4096,x86_64),dev-4vcpu-8gb(4,8192,x86_64),dev-8vcpu-16gb(8,16384,x86_64),dev-2vcpu-4gb-arm(2,4096,arm64)";
        private int diskGb = 40;
        private int stopTimeoutSeconds = 5;
        private boolean publishDebugPorts = false;
        private long cliTimeoutMs = 30000L;
    }

    @Data
    public static class Vm {
        private int minVcpu = 2;
        private boolean allowArm64 = false;
        private Map<String, List<String>> allowedFamilies = new HashMap<String, List<String>>();
        private Map<String, String> defaultInstanceType = new HashMap<String, String>();
        private int minDiskGb = 10;
        private int maxDiskGb = 2048;
    }

    @Data
    public static class Network {
        private String enforceMode = "strict";
        private Home home = new Home();
        private List<String> allowedVpcs = new ArrayList<String>();
        private int metadataTimeoutMs = 1000;
    }

    @Data
    public static class Home {
        private String providerCode;
        private String regionId;
        private String vpcId;
        private String privateIp;
        private String subnetId;
    }
}
