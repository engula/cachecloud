package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.config.CpaProperties;
import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DockerBootstrap 单元测试
 */
public class DockerBootstrapTest {

    @Test
    public void buildsPasswordModeEnvironment() {
        CpaProperties.Bootstrap cfg = new CpaProperties.Bootstrap();
        cfg.setSshUser("cachecloud-open");
        cfg.setSshUid(400);
        cfg.setSshMode("password");
        cfg.setSshPassword("dev-pass");

        Map<String, String> env = DockerBootstrap.buildEnv(cfg);

        assertThat(env)
                .containsEntry("CPA_SSH_USER", "cachecloud-open")
                .containsEntry("CPA_SSH_UID", "400")
                .containsEntry("CPA_SSH_MODE", "password")
                .containsEntry("CPA_SSH_PASSWORD", "dev-pass")
                .doesNotContainKey("CPA_SSH_PUBLIC_KEY");
    }

    @Test
    public void buildsKeypairModeEnvironmentWithoutPassword() {
        CpaProperties.Bootstrap cfg = new CpaProperties.Bootstrap();
        cfg.setSshUser("cachecloud-open");
        cfg.setSshUid(400);
        cfg.setSshMode("keypair");
        cfg.setSshPassword("should-not-appear");
        cfg.setSshPublicKey("ssh-rsa AAAAB3test-key");

        Map<String, String> env = DockerBootstrap.buildEnv(cfg);

        assertThat(env)
                .containsEntry("CPA_SSH_MODE", "keypair")
                .containsEntry("CPA_SSH_PUBLIC_KEY", "ssh-rsa AAAAB3test-key")
                .doesNotContainKey("CPA_SSH_PASSWORD");
    }
}
