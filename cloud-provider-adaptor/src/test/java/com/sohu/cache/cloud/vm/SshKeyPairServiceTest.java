package com.sohu.cache.cloud.vm;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SshKeyPairService 单元测试：覆盖 docker 本地模式、厂商导入缓存、关闭导入开关及指纹生成
 */
public class SshKeyPairServiceTest {

    private static final String TEST_PUB_KEY = "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQTestUnitKey cachecloud@unit";

    private CloudProviderRegistry registry;
    private CloudProvider awsProvider;
    private CpaProperties properties;
    private SshKeyPairService service;

    @Before
    public void setUp() {
        registry = mock(CloudProviderRegistry.class);
        awsProvider = mock(CloudProvider.class);
        when(registry.get("aws")).thenReturn(awsProvider);

        properties = new CpaProperties();
        properties.getBootstrap().setImportKeyPair(true);
        properties.getBootstrap().setKeyPairName("cachecloud-web");
        properties.getBootstrap().setSshPublicKey(TEST_PUB_KEY);

        service = new SshKeyPairService(registry, properties);
    }

    @Test
    public void dockerModeReturnsLocalRefWithoutCallingProvider() {
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");

        SshKeyPairRef ref = service.ensure(cred, "local");

        assertNotNull(ref);
        assertEquals("local-docker", ref.getName());
        verify(registry, never()).get("docker");
    }

    @Test
    public void importsOnceAndCachesPerCredentialAndRegion() {
        CloudCredential cred = new CloudCredential();
        cred.setId(2L);
        cred.setProviderCode("aws");

        SshKeyPairRef expected = new SshKeyPairRef("cachecloud-web", "fp-1234", true);
        when(awsProvider.ensureSshKeyPair(eq(cred), eq("us-east-1"), eq("cachecloud-web"), eq(TEST_PUB_KEY)))
                .thenReturn(expected);

        SshKeyPairRef first = service.ensure(cred, "us-east-1");
        SshKeyPairRef second = service.ensure(cred, "us-east-1");

        assertEquals("cachecloud-web", first.getName());
        assertEquals("cachecloud-web", second.getName());
        verify(awsProvider, times(1)).ensureSshKeyPair(eq(cred), eq("us-east-1"), eq("cachecloud-web"), eq(TEST_PUB_KEY));
    }

    @Test
    public void returnsNullWhenImportDisabled() {
        properties.getBootstrap().setImportKeyPair(false);
        CloudCredential cred = new CloudCredential();
        cred.setId(2L);
        cred.setProviderCode("aws");

        SshKeyPairRef ref = service.ensure(cred, "us-east-1");

        assertNull(ref);
        verify(awsProvider, never()).ensureSshKeyPair(any(CloudCredential.class), anyString(), anyString(), anyString());
    }

    @Test
    public void publicKeyFingerprintIsDeterministicSha256Hex() {
        String fp1 = SshKeyPairService.publicKeyFingerprint(TEST_PUB_KEY);
        String fp2 = SshKeyPairService.publicKeyFingerprint("  " + TEST_PUB_KEY + "\n");
        assertNotNull(fp1);
        assertEquals(64, fp1.length());
        assertEquals(fp1, fp2);
    }

    @Test
    public void evictClearsCacheAndLogsNeverContainPublicKeyBody() {
        Logger logger = (Logger) LoggerFactory.getLogger(SshKeyPairService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            CloudCredential cred = new CloudCredential();
            cred.setId(7L);
            cred.setProviderCode("aws");

            SshKeyPairRef expected = new SshKeyPairRef("cachecloud-web", "fp-7777", true);
            when(awsProvider.ensureSshKeyPair(eq(cred), eq("us-east-1"), eq("cachecloud-web"), eq(TEST_PUB_KEY)))
                    .thenReturn(expected);

            service.ensure(cred, "us-east-1");
            service.evict(7L);
            service.ensure(cred, "us-east-1");

            verify(awsProvider, times(2)).ensureSshKeyPair(eq(cred), eq("us-east-1"), eq("cachecloud-web"), eq(TEST_PUB_KEY));
            for (ILoggingEvent event : appender.list) {
                String msg = event.getFormattedMessage();
                assertFalse("日志严禁包含 SSH 公钥明文", msg.contains("AAAAB3NzaC1yc2E"));
            }
        } finally {
            logger.detachAppender(appender);
        }
    }
}
