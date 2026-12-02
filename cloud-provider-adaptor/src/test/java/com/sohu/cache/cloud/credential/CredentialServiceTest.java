package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.credential.dao.CloudCredentialDao;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
import com.sohu.cache.cloud.credential.entity.CloudCredential;
import com.sohu.cache.cloud.crypto.AesGcmCredentialCipher;
import com.sohu.cache.cloud.crypto.CredentialCipher;
import com.sohu.cache.cloud.crypto.SecretFingerprint;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.ProviderException;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CredentialService 单元测试（M1 最小子集：AK_SK 与 RUNTIME_IDENTITY、脱敏、加密、查重、删除保护、审计与种子）
 */
@RunWith(MockitoJUnitRunner.class)
public class CredentialServiceTest {

    private static final String TEST_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    @Mock
    private CloudCredentialDao credentialDao;
    @Mock
    private CloudProviderRegistry providerRegistry;
    @Mock
    private CloudProvider provider;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private CredentialClientRegistry clientRegistry;

    private CredentialCipher cipher;
    private SecretFingerprint fingerprint;
    private CredentialService service;

    @Before
    public void setUp() {
        cipher = new AesGcmCredentialCipher(TEST_KEY);
        fingerprint = new SecretFingerprint(TEST_KEY);
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC);
        service = new CredentialService(credentialDao, providerRegistry, cipher, fingerprint,
                auditLogService, clientRegistry, fixedClock);
        when(provider.supportedAuthTypes()).thenReturn(Arrays.asList(CredentialAuthType.values()));
    }

    @Test
    public void createsEncryptsVerifiesAndAuditsAkSkCredential() {
        CreateCredentialRequest req = new CreateCredentialRequest();
        req.setName("mock-ak");
        req.setProviderCode("mock");
        req.setAuthType(CredentialAuthType.AK_SK);
        req.setAccessKeyId("UNITTESTACCESSKEY0001");
        req.setAccessKeySecret("unit-test-secret-value");

        when(providerRegistry.get("mock")).thenReturn(provider);
        when(provider.verifyCredential(any())).thenReturn(
                new CallerIdentity("112233445566", "u1", "arn:aws:iam::112233445566:user/dev"));
        when(credentialDao.insert(any(CloudCredential.class))).thenAnswer(inv -> {
            CloudCredential e = inv.getArgument(0);
            e.setId(10L);
            return 1;
        });

        CreateCredentialResponse resp = service.create(req, true, "cachecloud-web", "127.0.0.1");

        assertThat(resp.getId()).isEqualTo(10L);
        ArgumentCaptor<CloudCredential> captor = ArgumentCaptor.forClass(CloudCredential.class);
        verify(credentialDao).insert(captor.capture());
        CloudCredential saved = captor.getValue();
        assertThat(saved.getAccessKeyId()).startsWith("v1:").doesNotContain("UNITTESTACCESSKEY0001");
        assertThat(saved.getAccessKeySecret()).startsWith("v1:").doesNotContain("unit-test-secret-value");
        assertThat(cipher.decrypt(saved.getAccessKeyId())).isEqualTo("UNITTESTACCESSKEY0001");
        assertThat(cipher.decrypt(saved.getAccessKeySecret())).isEqualTo("unit-test-secret-value");
        assertThat(saved.getSecretFingerprint()).isEqualTo(fingerprint.of("mock", "AK_SK", "UNITTESTACCESSKEY0001"));
        assertThat(saved.getLastVerifyOk()).isEqualTo(1);
        assertThat(saved.getIdentityArn()).isEqualTo("arn:aws:iam::112233445566:user/dev");

        // 审计日志仅包含脱敏摘要
        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).log(eq("cachecloud-web"), eq("CREATE"), eq("CREDENTIAL"), eq("10"),
                detailCap.capture(), eq("127.0.0.1"));
        assertThat(detailCap.getValue()).doesNotContain("UNITTESTACCESSKEY0001").doesNotContain("unit-test-secret-value");
    }

    @Test
    public void rejectsDuplicateFingerprintWithConflictWithoutCallingProvider() {
        CreateCredentialRequest req = new CreateCredentialRequest();
        req.setName("mock-ak-dup");
        req.setProviderCode("mock");
        req.setAuthType(CredentialAuthType.AK_SK);
        req.setAccessKeyId("UNITTESTACCESSKEY0001");
        req.setAccessKeySecret("unit-test-secret-value");

        when(providerRegistry.get("mock")).thenReturn(provider);
        String fp = fingerprint.of("mock", "AK_SK", "UNITTESTACCESSKEY0001");
        CloudCredential existing = new CloudCredential();
        existing.setId(1L);
        when(credentialDao.selectByFingerprint("mock", fp)).thenReturn(existing);

        assertThatThrownBy(() -> service.create(req, true, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);

        verify(provider, never()).verifyCredential(any());
        verify(credentialDao, never()).insert(any());
    }

    @Test
    public void persistsNothingWhenVerifyCredentialFails() {
        CreateCredentialRequest req = new CreateCredentialRequest();
        req.setName("bad-ak");
        req.setProviderCode("mock");
        req.setAuthType(CredentialAuthType.AK_SK);
        req.setAccessKeyId("UNITTESTACCESSKEY9999");
        req.setAccessKeySecret("wrong-secret");

        when(providerRegistry.get("mock")).thenReturn(provider);
        when(provider.verifyCredential(any())).thenThrow(new ProviderException("mock", "AuthFailure", "密钥无效"));

        assertThatThrownBy(() -> service.create(req, true, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(ProviderException.class);

        verify(credentialDao, never()).insert(any());
    }

    @Test
    public void validatesRequiredAndForbiddenFieldsPerAuthType() {
        when(providerRegistry.get("mock")).thenReturn(provider);

        CreateCredentialRequest akMissingSecret = new CreateCredentialRequest();
        akMissingSecret.setName("a1");
        akMissingSecret.setProviderCode("mock");
        akMissingSecret.setAuthType(CredentialAuthType.AK_SK);
        akMissingSecret.setAccessKeyId("UNITTESTACCESSKEY0001");
        assertThatThrownBy(() -> service.create(akMissingSecret, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        CreateCredentialRequest runtimeWithAk = new CreateCredentialRequest();
        runtimeWithAk.setName("r1");
        runtimeWithAk.setProviderCode("mock");
        runtimeWithAk.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        runtimeWithAk.setAccessKeyId("NOT-ALLOWED");
        assertThatThrownBy(() -> service.create(runtimeWithAk, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    @Test
    public void returnsMaskedVoOnGetAndPageAndDecryptsInLoadDto() {
        CloudCredential entity = new CloudCredential();
        entity.setId(5L);
        entity.setName("mock-ak");
        entity.setProviderCode("mock");
        entity.setAuthType("AK_SK");
        entity.setAccessKeyId(cipher.encrypt("UNITTESTACCESSKEY1234"));
        entity.setAccessKeySecret(cipher.encrypt("unit-test-secret"));
        entity.setIdentityArn("arn:aws:iam::112233445566:user/ops");
        entity.setStatus(1);

        when(credentialDao.selectById(5L)).thenReturn(entity);
        when(credentialDao.countPage("mock", null)).thenReturn(1L);
        when(credentialDao.selectPage("mock", null, 0, 20)).thenReturn(Collections.singletonList(entity));

        CredentialVO vo = service.get(5L, "cachecloud-web", "127.0.0.1");
        assertThat(vo.getAccessKeyIdMasked()).isEqualTo("UNIT****1234");
        assertThat(vo.getIdentityArn()).isEqualTo("arn:aws:iam::***5566:user/ops");

        PageResult<CredentialVO> page = service.page("mock", null, 1, 20, "cachecloud-web", "127.0.0.1");
        assertThat(page.getTotal()).isEqualTo(1L);
        assertThat(page.getItems()).hasSize(1);
        assertThat(page.getItems().get(0).getAccessKeyIdMasked()).isEqualTo("UNIT****1234");

        com.sohu.cache.cloud.provider.model.CloudCredential dto = service.loadDto(5L);
        assertThat(dto.getAccessKeyId()).isEqualTo("UNITTESTACCESSKEY1234");
        assertThat(dto.getAccessKeySecret()).isEqualTo("unit-test-secret");
        assertThat(dto.toString()).doesNotContain("UNITTESTACCESSKEY1234").doesNotContain("unit-test-secret");
    }

    @Test
    public void blocksDeleteWhenReferencedAndEvictsCacheOnDelete() {
        CloudCredential entity = new CloudCredential();
        entity.setId(7L);
        entity.setName("in-use");
        entity.setProviderCode("mock");
        entity.setAuthType("RUNTIME_IDENTITY");
        when(credentialDao.selectById(7L)).thenReturn(entity);
        when(credentialDao.countActiveReferences(7L)).thenReturn(1L);

        assertThatThrownBy(() -> service.delete(7L, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
        verify(credentialDao, never()).deleteById(7L);

        when(credentialDao.countActiveReferences(7L)).thenReturn(0L);
        service.delete(7L, "cachecloud-web", "127.0.0.1");
        verify(credentialDao).deleteById(7L);
        verify(clientRegistry).evict(7L);
        verify(auditLogService).log(eq("cachecloud-web"), eq("DELETE"), eq("CREDENTIAL"), eq("7"), anyString(), eq("127.0.0.1"));
    }

    @Test
    public void seedsLocalDockerCredentialIdempotently() {
        when(credentialDao.selectByName("local-docker")).thenReturn(null);
        service.seedLocalDockerIfEnabled();
        verify(credentialDao).insert(any(CloudCredential.class));

        CloudCredential existing = new CloudCredential();
        existing.setId(1L);
        existing.setName("local-docker");
        when(credentialDao.selectByName("local-docker")).thenReturn(existing);
        service.seedLocalDockerIfEnabled();
        verify(credentialDao).insert(any(CloudCredential.class)); // 仍仅插入一次
    }

    @Test
    public void enforcesSupportedAuthTypesRoleFieldsDuplicateNameDisabledStatusAndPagingClamps() {
        when(providerRegistry.get("docker")).thenReturn(provider);
        when(provider.code()).thenReturn("docker");
        when(provider.supportedAuthTypes()).thenReturn(Collections.singletonList(CredentialAuthType.RUNTIME_IDENTITY));

        CreateCredentialRequest akOnDocker = new CreateCredentialRequest();
        akOnDocker.setName("bad-docker-ak");
        akOnDocker.setProviderCode("docker");
        akOnDocker.setAuthType(CredentialAuthType.AK_SK);
        akOnDocker.setAccessKeyId("UNITTESTACCESSKEY0001");
        akOnDocker.setAccessKeySecret("unit-test-secret");
        assertThatThrownBy(() -> service.create(akOnDocker, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        CreateCredentialRequest runtimeWithRoleSession = new CreateCredentialRequest();
        runtimeWithRoleSession.setName("bad-rt");
        runtimeWithRoleSession.setProviderCode("docker");
        runtimeWithRoleSession.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        runtimeWithRoleSession.setRoleSessionName("not-allowed");
        assertThatThrownBy(() -> service.create(runtimeWithRoleSession, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        // 重复名称 -> 409
        CloudCredential existingName = new CloudCredential();
        existingName.setId(99L);
        when(credentialDao.selectByName("dup-name")).thenReturn(existingName);
        CreateCredentialRequest dupReq = new CreateCredentialRequest();
        dupReq.setName("dup-name");
        dupReq.setProviderCode("docker");
        dupReq.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        assertThatThrownBy(() -> service.create(dupReq, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);

        // 停用凭证 loadDto -> 409，不存在 ID -> 404
        CloudCredential disabled = new CloudCredential();
        disabled.setId(88L);
        disabled.setName("disabled-cred");
        disabled.setStatus(0);
        when(credentialDao.selectById(88L)).thenReturn(disabled);
        assertThatThrownBy(() -> service.loadDto(88L))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.get(999L, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.NOT_FOUND);

        // 分页边界裁剪: page=0 -> 1, size=201 -> 200
        when(credentialDao.countPage(null, null)).thenReturn(0L);
        PageResult<CredentialVO> clamped = service.page(null, null, 0, 201, "c", "127.0.0.1");
        assertThat(clamped.getPage()).isEqualTo(1);
        assertThat(clamped.getSize()).isEqualTo(200);

        // 脱敏边界
        assertThat(CredentialMasker.maskAccessKey("SHORT")).isEqualTo("****");
        assertThat(CredentialMasker.maskExternalId("abcdef1234")).isEqualTo("****1234");
        assertThat(CredentialMasker.maskExternalId("abc")).isEqualTo("****");
    }
}
