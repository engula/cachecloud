package com.sohu.cache.cloud.config;

import com.sohu.cache.cloud.security.ClientKey;
import com.sohu.cache.cloud.vm.NetworkGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 启动期快速失败校验器：检查加密主密钥、HMAC 客户端、引导 SSH 配置、AWS 区域、Docker 模式环境隔离与主网配置。
 * 校验日志与异常消息仅输出配置项名称，绝不输出任何密钥明文或密文值。
 */
@Component
@Order(0)
public class StartupValidator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupValidator.class);

    private final CpaProperties properties;
    private final Environment environment;
    private final NetworkGuard networkGuard;

    @Autowired
    public StartupValidator(CpaProperties properties, Environment environment, NetworkGuard networkGuard) {
        this.properties = properties;
        this.environment = environment;
        this.networkGuard = networkGuard;
    }

    public StartupValidator(CpaProperties properties, Environment environment) {
        this(properties, environment, null);
    }

    @Override
    public void run(ApplicationArguments args) {
        validate();
    }

    public void validate() {
        validateEncryptKey();
        validateClients();
        validateBootstrap();
        validateAwsRegions();
        validateDockerProfile();
        validateMockProfile();
        validateNetworkConfig();
        log.info("启动配置自检通过");
    }

    private void validateEncryptKey() {
        String key = properties.getCredential().getEncryptKey();
        if (isBlank(key)) {
            throw new IllegalStateException("缺少必要配置项 cpa.credential.encrypt-key（需提供 32 字节密钥的 Base64 编码）");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(key.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("配置项 cpa.credential.encrypt-key 不是合法的 Base64 编码");
        }
        if (decoded.length != 32) {
            throw new IllegalStateException("配置项 cpa.credential.encrypt-key 解码后长度必须为 32 字节（AES-256），当前为 " + decoded.length + " 字节");
        }
    }

    private void validateClients() {
        List<ClientKey> clients = properties.getSecurity().getClients();
        if (clients == null || clients.isEmpty()) {
            throw new IllegalStateException("配置项 cpa.security.clients 至少需要配置一个调用方客户端");
        }
        Set<String> seenKeys = new HashSet<String>();
        for (int i = 0; i < clients.size(); i++) {
            ClientKey client = clients.get(i);
            if (client == null || isBlank(client.getAccessKey())) {
                throw new IllegalStateException("配置项 cpa.security.clients[" + i + "].access-key 不能为空");
            }
            if (isBlank(client.getSecretKey())) {
                throw new IllegalStateException("配置项 cpa.security.clients[" + i + "].secret-key 不能为空");
            }
            if (!seenKeys.add(client.getAccessKey())) {
                throw new IllegalStateException("配置项 cpa.security.clients 存在重复的 access-key: " + client.getAccessKey());
            }
        }
    }

    private void validateBootstrap() {
        CpaProperties.Bootstrap bootstrap = properties.getBootstrap();
        String mode = bootstrap.getSshMode();
        if ("password".equalsIgnoreCase(mode)) {
            if (isBlank(bootstrap.getSshPassword())) {
                throw new IllegalStateException("ssh-mode=password 时必须配置 cpa.bootstrap.ssh-password");
            }
        } else if ("keypair".equalsIgnoreCase(mode)) {
            if (isBlank(bootstrap.getSshPublicKey())) {
                throw new IllegalStateException("ssh-mode=keypair 时必须配置 cpa.bootstrap.ssh-public-key");
            }
        } else {
            throw new IllegalStateException("配置项 cpa.bootstrap.ssh-mode 仅支持 password 或 keypair");
        }
    }

    private void validateAwsRegions() {
        CpaProperties.Aws aws = properties.getProvider().getAws();
        if (isBlank(aws.getDefaultRegion())) {
            throw new IllegalStateException("配置项 cpa.provider.aws.default-region 不能为空");
        }
        if (isBlank(aws.getStsRegion())) {
            throw new IllegalStateException("配置项 cpa.provider.aws.sts-region 不能为空");
        }
    }

    private void validateDockerProfile() {
        if (!properties.getDocker().isEnabled()) {
            return;
        }
        String[] profiles = environment.getActiveProfiles();
        if (profiles == null || profiles.length == 0) {
            profiles = environment.getDefaultProfiles();
        }
        if (profiles == null || profiles.length == 0) {
            throw new IllegalStateException("配置项 cpa.docker.enabled 仅允许在 local* 环境下启用");
        }
        for (String profile : profiles) {
            if (profile == null || !profile.startsWith("local")) {
                throw new IllegalStateException("配置项 cpa.docker.enabled 仅允许在 local* 环境下启用");
            }
        }
    }

    private void validateMockProfile() {
        if (!properties.getMock().isEnabled()) {
            return;
        }
        String[] profiles = environment.getActiveProfiles();
        if (profiles != null) {
            for (String profile : profiles) {
                if (profile != null && profile.startsWith("online")) {
                    throw new IllegalStateException("配置项 cpa.mock.enabled 禁止在 online 生产环境下启用");
                }
            }
        }
    }

    private void validateNetworkConfig() {
        CpaProperties.Network network = properties.getNetwork();
        String mode = network.getEnforceMode();
        if (!"off".equalsIgnoreCase(mode) && !"warn".equalsIgnoreCase(mode) && !"strict".equalsIgnoreCase(mode)) {
            throw new IllegalStateException("配置项 cpa.network.enforce-mode 仅支持 off / warn / strict");
        }
        if (!"strict".equalsIgnoreCase(mode)) {
            return;
        }
        CpaProperties.Home home = network.getHome();
        boolean localProvider = home != null
                && ("docker".equalsIgnoreCase(home.getProviderCode()) || "mock".equalsIgnoreCase(home.getProviderCode()));
        if (home == null
                || isBlank(home.getProviderCode())
                || isBlank(home.getRegionId())
                || isBlank(home.getVpcId())
                || (!localProvider && isBlank(home.getPrivateIp()))) {
            throw new IllegalStateException("cpa.network.enforce-mode=strict 时必须完整配置 cpa.network.home (provider-code/region-id/vpc-id/private-ip)");
        }
        if (networkGuard != null) {
            networkGuard.verifyStartupHomeNetwork();
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
