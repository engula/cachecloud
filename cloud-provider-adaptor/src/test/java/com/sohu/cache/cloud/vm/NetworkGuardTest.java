package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import org.junit.Test;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * NetworkGuard 单元测试：覆盖 strict/warn/off 三模式、peered VPC 白名单、createVpc 拦截与启动自检
 */
public class NetworkGuardTest {

    @Test
    @SuppressWarnings("unchecked")
    public void strictModeRejectsMismatchedVpcAndCreateVpcWhileAllowingHomeAndPeeredVpcs() {
        CpaProperties props = strictProps("aliyun", "cn-hangzhou", "vpc-home");
        props.getNetwork().setAllowedVpcs(Collections.singletonList("vpc-peered"));
        NetworkGuard guard = new NetworkGuard(props, null);

        assertThat(guard.checkTargetVpc("cn-hangzhou", "vpc-home")).isEmpty();
        assertThat(guard.checkTargetVpc("cn-hangzhou", "vpc-peered")).isEmpty();

        assertThatThrownBy(() -> guard.checkTargetVpc("cn-hangzhou", "vpc-other"))
                .isInstanceOf(CpaException.class)
                .satisfies(ex -> {
                    CpaException ce = (CpaException) ex;
                    assertThat(ce.getCode()).isEqualTo(ErrorCode.VPC_MISMATCH);
                    Map<String, Object> data = (Map<String, Object>) ce.getData();
                    assertThat(data).containsEntry("homeVpcId", "vpc-home")
                            .containsEntry("targetVpcId", "vpc-other");
                });

        assertThatThrownBy(() -> guard.checkTargetVpc("cn-beijing", "vpc-home"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.VPC_MISMATCH);

        assertThatThrownBy(() -> guard.checkCreateVpc("cn-hangzhou"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.VPC_MISMATCH);
    }

    @Test
    public void warnModeReturnsWarningAndOffModeSkipsCheck() {
        CpaProperties warnProps = strictProps("aliyun", "cn-hangzhou", "vpc-home");
        warnProps.getNetwork().setEnforceMode("warn");
        NetworkGuard warnGuard = new NetworkGuard(warnProps, null);
        assertThat(warnGuard.checkTargetVpc("cn-hangzhou", "vpc-other")).isPresent();
        assertThat(warnGuard.checkCreateVpc("cn-hangzhou")).isPresent();

        CpaProperties offProps = strictProps("docker", "local", "vpc-local");
        offProps.getNetwork().setEnforceMode("off");
        NetworkGuard offGuard = new NetworkGuard(offProps, null);
        assertThat(offGuard.checkTargetVpc("other", "vpc-other")).isEmpty();
        assertThat(offGuard.checkCreateVpc("other")).isEmpty();
    }

    @Test
    public void startupSelfCheckFailsWhenDetectedMetadataDisagreesWithDeclaredHome() {
        CpaProperties props = strictProps("aliyun", "cn-hangzhou", "vpc-declared");
        InstanceMetadataDetector detector = mock(InstanceMetadataDetector.class);
        when(detector.detect("aliyun")).thenReturn(Optional.of(
                new InstanceMetadataDetector.DetectedMetadata("aliyun", "i-1", "cn-hangzhou", "cn-hangzhou-i", "vpc-actual", "10.0.0.1")));

        NetworkGuard guard = new NetworkGuard(props, detector);
        assertThatThrownBy(guard::verifyStartupHomeNetwork)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vpc-actual")
                .hasMessageContaining("vpc-declared");

        // 一致时放行
        when(detector.detect("aliyun")).thenReturn(Optional.of(
                new InstanceMetadataDetector.DetectedMetadata("aliyun", "i-1", "cn-hangzhou", "cn-hangzhou-i", "vpc-declared", "10.0.0.1")));
        assertThatCode(guard::verifyStartupHomeNetwork).doesNotThrowAnyException();
    }

    @Test
    public void strictModeRefusesToStartWhenHostMetadataCannotBeDetected() {
        CpaProperties props = strictProps("aliyun", "cn-hangzhou", "vpc-declared");
        InstanceMetadataDetector detector = mock(InstanceMetadataDetector.class);
        when(detector.detect("aliyun")).thenReturn(Optional.<InstanceMetadataDetector.DetectedMetadata>empty());

        NetworkGuard guard = new NetworkGuard(props, detector);

        assertThatThrownBy(guard::verifyStartupHomeNetwork)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("元数据");
    }

    @Test
    public void strictModeSkipsMetadataCheckForLocalProvidersWithoutMetadata() {
        CpaProperties props = strictProps("docker", "local", "vpc-local");
        InstanceMetadataDetector detector = mock(InstanceMetadataDetector.class);
        when(detector.detect("docker")).thenReturn(Optional.<InstanceMetadataDetector.DetectedMetadata>empty());

        NetworkGuard guard = new NetworkGuard(props, detector);

        assertThatCode(guard::verifyStartupHomeNetwork).doesNotThrowAnyException();
    }

    @Test
    public void warnModeSkipsHomeNetworkVerification() {
        CpaProperties props = strictProps("aliyun", "cn-hangzhou", "vpc-declared");
        props.getNetwork().setEnforceMode("warn");
        InstanceMetadataDetector detector = mock(InstanceMetadataDetector.class);
        when(detector.detect("aliyun")).thenReturn(Optional.<InstanceMetadataDetector.DetectedMetadata>empty());

        NetworkGuard guard = new NetworkGuard(props, detector);

        assertThatCode(guard::verifyStartupHomeNetwork).doesNotThrowAnyException();
    }

    private static CpaProperties strictProps(String provider, String region, String vpc) {
        CpaProperties p = new CpaProperties();
        p.getNetwork().setEnforceMode("strict");
        p.getNetwork().getHome().setProviderCode(provider);
        p.getNetwork().getHome().setRegionId(region);
        p.getNetwork().getHome().setVpcId(vpc);
        p.getNetwork().getHome().setPrivateIp("172.16.0.10");
        return p;
    }
}
