package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.ProviderException;
import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
                .doesNotContainKey("CPA_SSH_PUBLIC_KEY");
        assertThat(DockerBootstrap.buildSecretEnv(cfg)).containsEntry("CPA_SSH_PASSWORD", "dev-pass");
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
        assertThat(DockerBootstrap.buildSecretEnv(cfg)).isEmpty();
    }

    @Test
    public void rejectsKeypairModeWithoutPublicKey() {
        CpaProperties.Bootstrap cfg = new CpaProperties.Bootstrap();
        cfg.setSshMode("keypair");
        cfg.setSshPublicKey("  ");

        assertThatThrownBy(() -> DockerBootstrap.buildEnv(cfg))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("ssh-public-key");
    }

    @Test
    public void rejectsPasswordModeWithoutPassword() {
        CpaProperties.Bootstrap cfg = new CpaProperties.Bootstrap();
        cfg.setSshMode("password");
        cfg.setSshPassword("");

        assertThatThrownBy(() -> DockerBootstrap.buildEnv(cfg))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("ssh-password");
    }
}
