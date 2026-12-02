package com.sohu.cache.cloud.credential;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 本地 Docker 模式启动种子：在 StartupValidator 通过后幂等创建 local-docker 默认凭证
 */
@Component
@Order(10)
@ConditionalOnProperty(prefix = "cpa.docker", name = "enabled", havingValue = "true")
public class LocalDockerCredentialSeeder implements ApplicationRunner {

    private final CredentialService credentialService;

    public LocalDockerCredentialSeeder(CredentialService credentialService) {
        this.credentialService = credentialService;
    }

    @Override
    public void run(ApplicationArguments args) {
        credentialService.seedLocalDockerIfEnabled();
    }
}
