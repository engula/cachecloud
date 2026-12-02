package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CloudInitUserData 单元测试：覆盖 password / keypair 两种模式生成的 #cloud-config 与 Base64 编码
 */
public class CloudInitUserDataTest {

    @Test
    public void rendersPasswordModeWithSshPwauthAndCachecloudDirectories() {
        CpaProperties.Bootstrap bs = new CpaProperties.Bootstrap();
        bs.setSshUser("cachecloud-open");
        bs.setSshUid(400);
        bs.setSshMode("password");
        bs.setSshPassword("unit-test-pw-123");

        String b64 = CloudInitUserData.renderBase64(bs, null);
        String yaml = new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);

        assertThat(yaml).startsWith("#cloud-config\n");
        assertThat(yaml).contains("name: cachecloud-open");
        assertThat(yaml).contains("uid: 400");
        assertThat(yaml).contains("ssh_pwauth: true");
        assertThat(yaml).contains("lock_passwd: false");
        assertThat(yaml).contains("cachecloud-open:unit-test-pw-123");
        assertThat(yaml).contains("PasswordAuthentication yes");
        assertThat(yaml).doesNotContain("KbdInteractiveAuthentication");
        assertThat(yaml).contains("  - cachecloud-open\n");
        assertThat(yaml).contains("vm.overcommit_memory=1");
        assertThat(yaml).contains("/opt/cachecloud/conf");
        assertThat(yaml).contains("/data/redis");
    }

    @Test
    public void rendersKeypairModeWithoutEnablingPasswordAuthAndEscapesQuotes() {
        CpaProperties.Bootstrap bs = new CpaProperties.Bootstrap();
        bs.setSshUser("cachecloud-open");
        bs.setSshUid(400);
        bs.setSshMode("keypair");
        bs.setSshPublicKey("ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQTestKey ops'key@host");

        String yaml = CloudInitUserData.renderYaml(bs, null);

        assertThat(yaml).contains("ssh_authorized_keys:");
        assertThat(yaml).contains("'ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQTestKey ops''key@host'");
        assertThat(yaml).doesNotContain("ssh_pwauth: true");
        assertThat(yaml).doesNotContain("chpasswd:");
        assertThat(yaml).contains("chown -R cachecloud-open:cachecloud-open /opt/cachecloud /tmp/cachecloud /data/redis");
    }

    @Test
    public void rejectsInvalidModeMissingSecretsNewlinePasswordOrUnsafeUser() {
        CpaProperties.Bootstrap bs = new CpaProperties.Bootstrap();
        bs.setSshMode("keypair");
        bs.setSshPublicKey("");

        assertThatThrownBy(() -> CloudInitUserData.renderYaml(bs, null))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        assertThatThrownBy(() -> CloudInitUserData.renderYaml(bs, "unknown"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        CpaProperties.Bootstrap badPw = new CpaProperties.Bootstrap();
        badPw.setSshMode("password");
        badPw.setSshPassword("line1\nline2");
        assertThatThrownBy(() -> CloudInitUserData.renderYaml(badPw, null))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        CpaProperties.Bootstrap badUser = new CpaProperties.Bootstrap();
        badUser.setSshMode("password");
        badUser.setSshPassword("ok-pw-123");
        badUser.setSshUser("bad;user");
        assertThatThrownBy(() -> CloudInitUserData.renderYaml(badUser, null))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }
}
