package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.credential.dao.CloudAuditLogDao;
import com.sohu.cache.cloud.credential.dao.CloudCredentialDao;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.UpdateCredentialRequest;
import com.sohu.cache.cloud.crypto.AesGcmCredentialCipher;
import com.sohu.cache.cloud.crypto.CredentialCipher;
import com.sohu.cache.cloud.crypto.SecretFingerprint;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 凭证变更与审计写入的事务一致性测试（凭证写与审计行必须是同一个工作单元）
 */
@RunWith(MockitoJUnitRunner.class)
public class CredentialServiceTransactionTest {

    private static final String TEST_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    @Mock
    private CloudCredentialDao credentialDao;
    @Mock
    private CloudProviderRegistry providerRegistry;
    @Mock
    private CloudProvider provider;
    @Mock
    private CloudAuditLogDao auditLogDao;
    @Mock
    private CredentialClientRegistry clientRegistry;

    private CredentialService target;

    @Before
    public void setUp() {
        CredentialCipher cipher = new AesGcmCredentialCipher(TEST_KEY);
        SecretFingerprint fingerprint = new SecretFingerprint(TEST_KEY);
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC);
        target = new CredentialService(credentialDao, providerRegistry, cipher, fingerprint,
                new AuditLogService(auditLogDao), clientRegistry, fixedClock);
        when(provider.supportedAuthTypes()).thenReturn(Arrays.asList(CredentialAuthType.values()));
        when(providerRegistry.get("mock")).thenReturn(provider);
    }

    @Test
    public void providesPlatformTransactionManagerAndEnablesAnnotationDrivenTransactions() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        DataSourceTransactionManagerAutoConfiguration.class,
                        TransactionAutoConfiguration.class))
                .withBean(DataSource.class, RecordingDataSource::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(PlatformTransactionManager.class);
                    assertThat(context.getBean(PlatformTransactionManager.class))
                            .isInstanceOf(DataSourceTransactionManager.class);
                    assertThat(context).hasSingleBean(TransactionInterceptor.class);
                });
    }

    @Test
    public void marksCredentialMutationsAsTransactional() throws Exception {
        assertThat(CredentialService.class
                .getMethod("create", CreateCredentialRequest.class, boolean.class, String.class, String.class)
                .getAnnotation(Transactional.class)).isNotNull();
        assertThat(CredentialService.class
                .getMethod("update", Long.class, UpdateCredentialRequest.class, boolean.class, String.class, String.class)
                .getAnnotation(Transactional.class)).isNotNull();
        assertThat(CredentialService.class
                .getMethod("delete", Long.class, String.class, String.class)
                .getAnnotation(Transactional.class)).isNotNull();
    }

    @Test
    public void rollsBackCredentialWriteWhenAuditWriteFails() {
        RecordingDataSource dataSource = new RecordingDataSource();
        CredentialService service = transactionalProxy(dataSource);
        when(auditLogDao.insert(any())).thenThrow(new DataAccessResourceFailureException("审计写入失败"));

        assertThatThrownBy(() -> service.create(akSkRequest(), false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(DataAccessResourceFailureException.class);

        verify(credentialDao).insert(any(com.sohu.cache.cloud.credential.entity.CloudCredential.class));
        assertThat(dataSource.events).contains("rollback");
        assertThat(dataSource.events).doesNotContain("commit");
    }

    @Test
    public void commitsCredentialWriteWhenAuditWriteSucceeds() {
        RecordingDataSource dataSource = new RecordingDataSource();
        CredentialService service = transactionalProxy(dataSource);

        service.create(akSkRequest(), false, "cachecloud-web", "127.0.0.1");

        assertThat(dataSource.events).contains("commit");
        assertThat(dataSource.events).doesNotContain("rollback");
    }

    private CredentialService transactionalProxy(DataSource dataSource) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(
                new DataSourceTransactionManager(dataSource), new AnnotationTransactionAttributeSource()));
        return (CredentialService) factory.getProxy();
    }

    private static CreateCredentialRequest akSkRequest() {
        CreateCredentialRequest req = new CreateCredentialRequest();
        req.setName("tx-ak");
        req.setProviderCode("mock");
        req.setAuthType(CredentialAuthType.AK_SK);
        req.setAccessKeyId("UNITTESTACCESSKEY0001");
        req.setAccessKeySecret("unit-test-secret-value");
        return req;
    }

    /**
     * 记录事务边界的假数据源：只关心 setAutoCommit / commit / rollback 三类事件
     */
    static final class RecordingDataSource implements DataSource {

        private final List<String> events = new ArrayList<String>();

        @Override
        public Connection getConnection() {
            return (Connection) Proxy.newProxyInstance(RecordingDataSource.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, new RecordingConnectionHandler(events));
        }

        @Override
        public Connection getConnection(String username, String password) {
            return getConnection();
        }

        @Override
        public PrintWriter getLogWriter() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setLogWriter(PrintWriter out) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setLoginTimeout(int seconds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getLoginTimeout() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("不支持的 unwrap");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }

    private static final class RecordingConnectionHandler implements InvocationHandler {

        private final List<String> events;
        private boolean autoCommit = true;

        private RecordingConnectionHandler(List<String> events) {
            this.events = events;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if ("setAutoCommit".equals(name)) {
                autoCommit = Boolean.TRUE.equals(args[0]);
                events.add("autoCommit=" + autoCommit);
                return null;
            }
            if ("getAutoCommit".equals(name)) {
                return autoCommit;
            }
            if ("commit".equals(name)) {
                events.add("commit");
                return null;
            }
            if ("rollback".equals(name)) {
                events.add("rollback");
                return null;
            }
            if ("close".equals(name)) {
                events.add("close");
                return null;
            }
            if ("isClosed".equals(name)) {
                return Boolean.FALSE;
            }
            if ("getTransactionIsolation".equals(name)) {
                return Connection.TRANSACTION_NONE;
            }
            Class<?> returnType = method.getReturnType();
            if (returnType == boolean.class) {
                return Boolean.FALSE;
            }
            if (returnType == int.class) {
                return 0;
            }
            if (returnType == long.class) {
                return 0L;
            }
            return null;
        }
    }
}
