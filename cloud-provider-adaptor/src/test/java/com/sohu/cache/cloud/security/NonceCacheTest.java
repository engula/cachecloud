package com.sohu.cache.cloud.security;

import com.google.common.base.Ticker;
import org.junit.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NonceCache 单元测试（使用可控 Ticker 验证窗口过期，无 Thread.sleep）
 */
public class NonceCacheTest {

    @Test
    public void rejectsSecondUseOfSameNonceForSameClient() {
        NonceCache cache = new NonceCache(300, Ticker.systemTicker());

        assertThat(cache.putIfAbsent("cachecloud-web", "11111111-1111-1111-1111-111111111111")).isTrue();
        assertThat(cache.putIfAbsent("cachecloud-web", "11111111-1111-1111-1111-111111111111")).isFalse();
    }

    @Test
    public void keysNoncePerClientSoOtherClientsAreNotBlocked() {
        NonceCache cache = new NonceCache(300, Ticker.systemTicker());

        assertThat(cache.putIfAbsent("client-a", "same-nonce")).isTrue();
        assertThat(cache.putIfAbsent("client-b", "same-nonce")).isTrue();
        assertThat(cache.putIfAbsent("client-a", "same-nonce")).isFalse();
    }

    @Test
    public void expiresNonceAfterTwiceClockSkewWindow() {
        AtomicLong nanos = new AtomicLong(0L);
        Ticker fakeTicker = new Ticker() {
            @Override
            public long read() {
                return nanos.get();
            }
        };
        NonceCache cache = new NonceCache(300, fakeTicker);

        assertThat(cache.putIfAbsent("cachecloud-web", "n1")).isTrue();

        nanos.addAndGet(TimeUnit.SECONDS.toNanos(599));
        assertThat(cache.putIfAbsent("cachecloud-web", "n1")).isFalse();

        nanos.addAndGet(TimeUnit.SECONDS.toNanos(2));
        assertThat(cache.putIfAbsent("cachecloud-web", "n1")).isTrue();
    }
}
