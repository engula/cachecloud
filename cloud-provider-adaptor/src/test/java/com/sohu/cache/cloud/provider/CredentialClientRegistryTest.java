package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CredentialClientRegistry 单元测试
 */
public class CredentialClientRegistryTest {

    @Test
    public void cachesByCredentialIdKeyAndTypeAndClosesOnEvict() {
        CredentialClientRegistry registry = new CredentialClientRegistry();
        AtomicInteger loads = new AtomicInteger(0);
        AtomicBoolean closed = new AtomicBoolean(false);

        AutoCloseable first = registry.get(1L, "k1", AutoCloseable.class, () -> {
            loads.incrementAndGet();
            return () -> closed.set(true);
        });
        AutoCloseable second = registry.get(1L, "k1", AutoCloseable.class, () -> {
            loads.incrementAndGet();
            return () -> {};
        });

        assertThat(second).isSameAs(first);
        assertThat(loads.get()).isEqualTo(1);
        assertThat(closed.get()).isFalse();

        registry.evict(1L);
        assertThat(closed.get()).isTrue();

        AutoCloseable third = registry.get(1L, "k1", AutoCloseable.class, () -> {
            loads.incrementAndGet();
            return () -> {};
        });
        assertThat(third).isNotSameAs(first);
        assertThat(loads.get()).isEqualTo(2);
    }

    @Test
    public void evictsOldEntryWhenCacheKeyChangesOnSecretRotation() {
        CredentialClientRegistry registry = new CredentialClientRegistry();
        AtomicBoolean firstClosed = new AtomicBoolean(false);

        CloudCredential c1 = new CloudCredential();
        c1.setId(2L);
        c1.setAuthType(CredentialAuthType.AK_SK);
        c1.setAccessKeyId("ak-1");
        c1.setAccessKeySecret("sk-old");

        CloudCredential c2 = new CloudCredential();
        c2.setId(2L);
        c2.setAuthType(CredentialAuthType.AK_SK);
        c2.setAccessKeyId("ak-1");
        c2.setAccessKeySecret("sk-new");

        String key1 = CredentialClientRegistry.cacheKeyOf(c1);
        String key2 = CredentialClientRegistry.cacheKeyOf(c2);
        assertThat(key1).isNotEqualTo(key2);

        AutoCloseable client1 = registry.get(2L, key1, AutoCloseable.class, () -> () -> firstClosed.set(true));
        AutoCloseable client2 = registry.get(2L, key2, AutoCloseable.class, () -> () -> {});

        assertThat(client2).isNotSameAs(client1);
        assertThat(firstClosed.get()).isTrue();

        // toString 必须对敏感字段脱敏
        assertThat(c1.toString()).doesNotContain("sk-old").doesNotContain("ak-1");
    }

    @Test
    public void evictAllClosesAllTrackedCloseables() {
        CredentialClientRegistry registry = new CredentialClientRegistry();
        AtomicBoolean c1Closed = new AtomicBoolean(false);
        AtomicBoolean c2Closed = new AtomicBoolean(false);

        registry.get(10L, "ka", AutoCloseable.class, () -> () -> c1Closed.set(true));
        registry.get(20L, "kb", AutoCloseable.class, () -> () -> c2Closed.set(true));

        registry.evictAll();

        assertThat(c1Closed.get()).isTrue();
        assertThat(c2Closed.get()).isTrue();
    }

    @Test
    public void coexistsAcrossMultipleScopesForSameSecretHashAndClosesAllOnRotation() {
        CredentialClientRegistry registry = new CredentialClientRegistry();
        AtomicBoolean usClosed = new AtomicBoolean(false);
        AtomicBoolean euClosed = new AtomicBoolean(false);

        AutoCloseable usClient = registry.get(3L, "hash-v1", "us-east-1", AutoCloseable.class, () -> () -> usClosed.set(true));
        AutoCloseable euClient = registry.get(3L, "hash-v1", "eu-west-1", AutoCloseable.class, () -> () -> euClosed.set(true));

        assertThat(usClient).isNotSameAs(euClient);
        assertThat(usClosed.get()).isFalse();
        assertThat(euClosed.get()).isFalse();
        assertThat(registry.get(3L, "hash-v1", "us-east-1", AutoCloseable.class, () -> () -> {})).isSameAs(usClient);

        // 轮换密钥哈希后，同凭证下所有区域的旧客户端均被关闭
        registry.get(3L, "hash-v2", "us-east-1", AutoCloseable.class, () -> () -> {});
        assertThat(usClosed.get()).isTrue();
        assertThat(euClosed.get()).isTrue();
    }
}
