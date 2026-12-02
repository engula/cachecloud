package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CloudProviderRegistry 单元测试
 */
public class CloudProviderRegistryTest {

    @Test
    public void looksUpRegisteredProvidersByCode() {
        CloudProvider docker = mock(CloudProvider.class);
        when(docker.code()).thenReturn("docker");
        CloudProvider mockProv = mock(CloudProvider.class);
        when(mockProv.code()).thenReturn("mock");

        CloudProviderRegistry registry = new CloudProviderRegistry(Arrays.asList(docker, mockProv));

        assertThat(registry.get("docker")).isSameAs(docker);
        assertThat(registry.get("mock")).isSameAs(mockProv);
        assertThat(registry.codes()).containsExactlyInAnyOrder("docker", "mock");
    }

    @Test
    public void throwsInvalidParamForUnknownOrBlankCode() {
        CloudProviderRegistry registry = new CloudProviderRegistry(Collections.<CloudProvider>emptyList());

        assertThatThrownBy(() -> registry.get("unknown"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        assertThatThrownBy(() -> registry.get(null))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }
}
