package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.config.CpaProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 构造 Docker 开发虚机容器的启动环境变量（等价于 cloud-init 引导参数）
 */
public final class DockerBootstrap {

    private DockerBootstrap() {
    }

    public static Map<String, String> buildEnv(CpaProperties.Bootstrap cfg) {
        Map<String, String> env = new LinkedHashMap<String, String>();
        env.put("CPA_SSH_USER", cfg.getSshUser());
        env.put("CPA_SSH_UID", String.valueOf(cfg.getSshUid()));
        String mode = cfg.getSshMode() == null ? "password" : cfg.getSshMode().trim().toLowerCase(java.util.Locale.ROOT);
        env.put("CPA_SSH_MODE", mode);
        if ("keypair".equals(mode)) {
            if (cfg.getSshPublicKey() != null && !cfg.getSshPublicKey().trim().isEmpty()) {
                env.put("CPA_SSH_PUBLIC_KEY", cfg.getSshPublicKey().trim());
            }
        } else {
            if (cfg.getSshPassword() != null && !cfg.getSshPassword().isEmpty()) {
                env.put("CPA_SSH_PASSWORD", cfg.getSshPassword());
            }
            if (cfg.getSshPublicKey() != null && !cfg.getSshPublicKey().trim().isEmpty()) {
                env.put("CPA_SSH_PUBLIC_KEY", cfg.getSshPublicKey().trim());
            }
        }
        return env;
    }
}
