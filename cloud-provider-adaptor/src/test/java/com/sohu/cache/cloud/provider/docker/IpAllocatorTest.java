package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.provider.ProviderException;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * IpAllocator 单元测试
 */
public class IpAllocatorTest {

    @Test
    public void allocatesLowestFreeAddressFromIpStart() {
        Set<String> used = new HashSet<String>(Arrays.asList("172.28.0.11", "172.28.0.13"));

        String first = IpAllocator.allocate("172.28.0.0/24", "172.28.0.11", used);
        assertThat(first).isEqualTo("172.28.0.12");

        used.add(first);
        String second = IpAllocator.allocate("172.28.0.0/24", "172.28.0.11", used);
        assertThat(second).isEqualTo("172.28.0.14");
    }

    @Test
    public void neverReturnsNetworkGatewayOrBroadcastAddress() {
        String ip = IpAllocator.allocate("172.28.0.0/29", "172.28.0.0", Collections.<String>emptySet());
        // /29: .0 network, .1 gateway, .2..6 usable, .7 broadcast
        assertThat(ip).isEqualTo("172.28.0.2");
    }

    @Test
    public void throwsProviderExceptionWhenSubnetIsExhausted() {
        // /30: .0 network, .1 gateway, .2 only usable host, .3 broadcast
        Set<String> used = Collections.singleton("172.28.0.2");

        assertThatThrownBy(() -> IpAllocator.allocate("172.28.0.0/30", "172.28.0.2", used))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "IpExhausted".equals(((ProviderException) e).getProviderErrorCode()));
    }

    @Test
    public void adaptsStartIpWhenSubnetDiffersFromConfiguredStart() {
        String ip = IpAllocator.allocate("10.228.0.0/24", "172.28.0.11", Collections.<String>emptySet());
        assertThat(ip).isEqualTo("10.228.0.11");
    }

    @Test
    public void fallsBackToFirstHostWhenConfiguredStartIsBeyondLastUsableHost() {
        String ip = IpAllocator.allocate("10.228.0.0/24", "10.228.0.255", Collections.<String>emptySet());
        assertThat(ip).isEqualTo("10.228.0.2");
    }

    @Test
    public void fallsBackToFirstHostWhenConfiguredStartIsBroadcastOfSmallSubnet() {
        String ip = IpAllocator.allocate("10.228.0.0/29", "10.228.0.7", Collections.<String>emptySet());
        assertThat(ip).isEqualTo("10.228.0.2");
    }
}
