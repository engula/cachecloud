package com.sohu.cache.cloud.config;

import com.sohu.cache.cloud.security.ClientKey;
import org.junit.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * StartupValidator 单元测试
 */
public class StartupValidatorTest {

    private static final String TEST_KEY_32 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    private CpaProperties validLocalProperties() {
        CpaProperties props = new CpaProperties();
        props.getCredential().setEncryptKey(TEST_KEY_32);
        ClientKey client = new ClientKey();
        client.setAccessKey("cachecloud-web");
        client.setSecretKey("unit-test-secret-key");
        client.setName("cachecloud-web");
        props.getSecurity().setClients(Collections.singletonList(client));
        props.getBootstrap().setSshMode("password");
        props.getBootstrap().setSshPassword("cachecloud-open");
        props.getProvider().getAws().setDefaultRegion("us-east-1");
        props.getProvider().getAws().setStsRegion("us-east-1");
        props.getDocker().setEnabled(true);
        props.getNetwork().setEnforceMode("off");
        return props;
    }

    @Test
    public void acceptsValidLocalConfig() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");
        StartupValidator validator = new StartupValidator(validLocalProperties(), env);

        assertThatCode(validator::validate).doesNotThrowAnyException();
    }

    @Test
    public void refusesMissingEncryptKey() {
        CpaProperties props = validLocalProperties();
        props.getCredential().setEncryptKey("");
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.credential.encrypt-key");
    }

    @Test
    public void refusesShortEncryptKeyWithoutEchoingValue() {
        CpaProperties props = validLocalProperties();
        props.getCredential().setEncryptKey("c2hvcnQ="); // "short" = 5 bytes
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.credential.encrypt-key")
                .hasMessageNotContaining("c2hvcnQ=");
    }

    @Test
    public void refusesEmptyClients() {
        CpaProperties props = validLocalProperties();
        props.getSecurity().setClients(Collections.<ClientKey>emptyList());
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.security.clients");
    }

    @Test
    public void refusesMissingBootstrapPasswordInPasswordMode() {
        CpaProperties props = validLocalProperties();
        props.getBootstrap().setSshMode("password");
        props.getBootstrap().setSshPassword("");
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.bootstrap.ssh-password");
    }

    @Test
    public void refusesMissingBootstrapPublicKeyInKeypairMode() {
        CpaProperties props = validLocalProperties();
        props.getBootstrap().setSshMode("keypair");
        props.getBootstrap().setSshPublicKey("");
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.bootstrap.ssh-public-key");
    }

    @Test
    public void refusesDockerModeOnOnlineProfile() {
        CpaProperties props = validLocalProperties();
        props.getDocker().setEnabled(true);
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("online");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.docker.enabled");
    }

    @Test
    public void refusesStrictNetworkModeWithoutHomeNetwork() {
        CpaProperties props = validLocalProperties();
        props.getDocker().setEnabled(false);
        props.getNetwork().setEnforceMode("strict");
        props.getNetwork().getHome().setVpcId("");
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("online");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.network.home");
    }

    @Test
    public void acceptsStrictNetworkModeWithCompleteHomeNetwork() {
        CpaProperties props = validLocalProperties();
        props.getDocker().setEnabled(false);
        props.getNetwork().setEnforceMode("strict");
        props.getNetwork().getHome().setProviderCode("aliyun");
        props.getNetwork().getHome().setRegionId("cn-hangzhou");
        props.getNetwork().getHome().setVpcId("vpc-bp1xxxx");
        props.getNetwork().getHome().setPrivateIp("172.16.0.10");
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("online");

        assertThatCode(() -> new StartupValidator(props, env).validate())
                .doesNotThrowAnyException();
    }

    @Test
    public void refusesDockerModeWhenLocalAndOnlineProfilesCoexist() {
        CpaProperties props = validLocalProperties();
        props.getDocker().setEnabled(true);
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local", "online");

        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.docker.enabled");
    }

    @Test
    public void refusesInvalidBase64EncryptKeyDuplicateClientAndMissingAwsRegions() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        CpaProperties badB64 = validLocalProperties();
        badB64.getCredential().setEncryptKey("!!!not-base64!!!");
        assertThatThrownBy(() -> new StartupValidator(badB64, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.credential.encrypt-key")
                .hasMessageNotContaining("!!!not-base64!!!");

        CpaProperties blankSecret = validLocalProperties();
        blankSecret.getSecurity().getClients().get(0).setSecretKey("");
        assertThatThrownBy(() -> new StartupValidator(blankSecret, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret-key");

        CpaProperties dupClients = validLocalProperties();
        ClientKey c1 = new ClientKey();
        c1.setAccessKey("dup");
        c1.setSecretKey("s1");
        ClientKey c2 = new ClientKey();
        c2.setAccessKey("dup");
        c2.setSecretKey("s2");
        dupClients.getSecurity().setClients(Arrays.asList(c1, c2));
        assertThatThrownBy(() -> new StartupValidator(dupClients, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dup");

        CpaProperties noAwsDefault = validLocalProperties();
        noAwsDefault.getProvider().getAws().setDefaultRegion("");
        assertThatThrownBy(() -> new StartupValidator(noAwsDefault, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.provider.aws.default-region");

        CpaProperties noAwsSts = validLocalProperties();
        noAwsSts.getProvider().getAws().setStsRegion("");
        assertThatThrownBy(() -> new StartupValidator(noAwsSts, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.provider.aws.sts-region");
    }

    @Test
    public void masksSecretsInClientKeyAndCpaPropertiesToString() {
        CpaProperties props = validLocalProperties();
        props.getBootstrap().setSshPassword("distinct-test-ssh-pwd");
        props.getBootstrap().setSshPublicKey("ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQunit-test-pub");

        String clientStr = props.getSecurity().getClients().get(0).toString();
        String propsStr = props.toString();

        assertThat(clientStr).doesNotContain("unit-test-secret-key").contains("****");
        assertThat(propsStr)
                .doesNotContain(TEST_KEY_32)
                .doesNotContain("unit-test-secret-key")
                .doesNotContain("distinct-test-ssh-pwd")
                .doesNotContain("unit-test-pub");
    }
}
