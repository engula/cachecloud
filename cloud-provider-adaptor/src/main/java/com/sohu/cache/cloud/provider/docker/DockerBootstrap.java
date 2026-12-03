package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.ProviderException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 构造 Docker 开发虚机容器的启动环境变量（等价于 cloud-init 引导参数）
 *
 * <p>敏感凭据（SSH 密码）单独放在 {@link #buildSecretEnv(CpaProperties.Bootstrap)} 里，
 * 由调用方通过 docker --env-file 传入，不出现在命令行。</p>
 */
public final class DockerBootstrap {

    private DockerBootstrap() {
    }

    /**
     * 构造非敏感环境变量；同时校验当前 ssh-mode 具备可用的登录凭据，缺失时快速失败
     */
    public static Map<String, String> buildEnv(CpaProperties.Bootstrap cfg) {
        Map<String, String> env = new LinkedHashMap<String, String>();
        env.put("CPA_SSH_USER", cfg.getSshUser());
        env.put("CPA_SSH_UID", String.valueOf(cfg.getSshUid()));
        String mode = normalizeMode(cfg.getSshMode());
        env.put("CPA_SSH_MODE", mode);
        if ("keypair".equals(mode)) {
            if (isBlank(cfg.getSshPublicKey())) {
                // keypair 模式下镜像会关闭密码登录，缺少公钥等于容器起来但登不进去
                throw new ProviderException("docker", "BootstrapCredentialMissing",
                        "ssh-mode=keypair 时必须配置 cpa.bootstrap.ssh-public-key，否则容器无可用 SSH 凭据");
            }
            env.put("CPA_SSH_PUBLIC_KEY", cfg.getSshPublicKey().trim());
        } else {
            if (cfg.getSshPassword() == null || cfg.getSshPassword().isEmpty()) {
                throw new ProviderException("docker", "BootstrapCredentialMissing",
                        "ssh-mode=password 时必须配置 cpa.bootstrap.ssh-password，否则容器无可用 SSH 凭据");
            }
            if (!isBlank(cfg.getSshPublicKey())) {
                env.put("CPA_SSH_PUBLIC_KEY", cfg.getSshPublicKey().trim());
            }
        }
        return env;
    }

    /**
     * 敏感环境变量（仅密码模式），必须通过 --env-file 传递
     */
    public static Map<String, String> buildSecretEnv(CpaProperties.Bootstrap cfg) {
        String mode = normalizeMode(cfg.getSshMode());
        if ("keypair".equals(mode)) {
            return Collections.emptyMap();
        }
        Map<String, String> secret = new LinkedHashMap<String, String>();
        secret.put("CPA_SSH_PASSWORD", cfg.getSshPassword() == null ? "" : cfg.getSshPassword());
        return secret;
    }

    private static String normalizeMode(String sshMode) {
        return sshMode == null ? "password" : sshMode.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
