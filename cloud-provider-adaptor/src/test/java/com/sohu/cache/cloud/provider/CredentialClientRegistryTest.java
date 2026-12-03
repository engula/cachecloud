package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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

    @Test
    public void closesClientCreatedForEvictedSlotInsteadOfLeakingIt() {
        CredentialClientRegistry registry = new CredentialClientRegistry();
        AtomicInteger attempts = new AtomicInteger(0);
        AtomicBoolean orphanClosed = new AtomicBoolean(false);
        AtomicBoolean liveClosed = new AtomicBoolean(false);

        AutoCloseable client = registry.get(1L, "k1", AutoCloseable.class, () -> {
            if (attempts.incrementAndGet() == 1) {
                // 模拟 get() 加载客户端期间发生驱逐：槽位已被移出注册表
                registry.evict(1L);
                return () -> orphanClosed.set(true);
            }
            return () -> liveClosed.set(true);
        });

        // 被驱逐槽位里新建的客户端必须被关闭，不能泄漏给 evictAll/@PreDestroy
        assertThat(orphanClosed.get()).isTrue();
        assertThat(liveClosed.get()).isFalse();
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(client).isNotNull();
    }

    @Test
    public void doesNotReturnClientClosedByConcurrentEviction() throws Exception {
        final CredentialClientRegistry registry = new CredentialClientRegistry();
        final CountDownLatch loaderEntered = new CountDownLatch(1);
        final CountDownLatch releaseLoader = new CountDownLatch(1);
        final AtomicInteger attempts = new AtomicInteger(0);
        final AtomicBoolean orphanClosed = new AtomicBoolean(false);
        final AtomicReference<AutoCloseable> returned = new AtomicReference<AutoCloseable>();

        Thread creator = new Thread(() -> returned.set(registry.get(9L, "k1", AutoCloseable.class, () -> {
            if (attempts.incrementAndGet() == 1) {
                loaderEntered.countDown();
                awaitQuietly(releaseLoader);
                return () -> orphanClosed.set(true);
            }
            return () -> { };
        })));
        creator.setDaemon(true);
        creator.start();
        assertThat(loaderEntered.await(5, TimeUnit.SECONDS)).isTrue();

        Thread evictor = new Thread(() -> registry.evict(9L));
        evictor.setDaemon(true);
        evictor.start();
        // 驱逐线程在等槽位锁时，槽位一定已经从注册表移除
        awaitBlocked(evictor, 5000L);

        releaseLoader.countDown();
        creator.join(5000L);
        evictor.join(5000L);

        // 交还给调用方的客户端不能是刚被驱逐关闭的那个
        assertThat(orphanClosed.get()).isTrue();
        assertThat(returned.get()).isNotNull();
        assertThat(attempts.get()).isEqualTo(2);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitBlocked(Thread thread, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (thread.getState() != Thread.State.BLOCKED && System.currentTimeMillis() < deadline) {
            Thread.yield();
        }
        assertThat(thread.getState()).isEqualTo(Thread.State.BLOCKED);
    }
}
