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
    public void throwsNotFoundForUnknownCode() {
        CloudProviderRegistry registry = new CloudProviderRegistry(Collections.<CloudProvider>emptyList());

        assertThatThrownBy(() -> registry.get("unknown"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.NOT_FOUND);
    }

    @Test
    public void throwsInvalidParamForBlankCode() {
        CloudProviderRegistry registry = new CloudProviderRegistry(Collections.<CloudProvider>emptyList());

        assertThatThrownBy(() -> registry.get(null))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        assertThatThrownBy(() -> registry.get("  "))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    @Test
    public void looksUpProviderCaseInsensitively() {
        CloudProvider docker = mock(CloudProvider.class);
        when(docker.code()).thenReturn("docker");

        CloudProviderRegistry registry = new CloudProviderRegistry(Collections.singletonList(docker));

        assertThat(registry.get("Docker")).isSameAs(docker);
        assertThat(registry.get("DOCKER")).isSameAs(docker);
        assertThat(registry.supports("dOcKeR")).isTrue();
    }

    @Test
    public void failsFastOnDuplicateProviderCode() {
        CloudProvider first = mock(CloudProvider.class);
        when(first.code()).thenReturn("docker");
        CloudProvider second = mock(CloudProvider.class);
        when(second.code()).thenReturn("docker");

        assertThatThrownBy(() -> new CloudProviderRegistry(Arrays.asList(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("docker");
    }

    @Test
    public void failsFastOnDuplicateProviderCodeIgnoringCase() {
        CloudProvider first = mock(CloudProvider.class);
        when(first.code()).thenReturn("docker");
        CloudProvider second = mock(CloudProvider.class);
        when(second.code()).thenReturn("Docker");

        assertThatThrownBy(() -> new CloudProviderRegistry(Arrays.asList(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("docker");
    }
}
