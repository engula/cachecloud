package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.credential.dao.CloudCredentialDao;
import com.sohu.cache.cloud.credential.dto.AssumeRoleTemplateVO;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
import com.sohu.cache.cloud.credential.dto.UpdateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.VerifyResultVO;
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

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

    @Test
    public void createsAndEnforcesExpiryGuardsForStsToken() {
        when(providerRegistry.get("mock")).thenReturn(provider);
        when(provider.code()).thenReturn("mock");
        when(provider.verifyCredential(any())).thenReturn(
                new CallerIdentity("112233445566", "sts-u", "arn:aws:sts::112233445566:assumed-role/r/s"));
        when(credentialDao.insert(any(CloudCredential.class))).thenAnswer(inv -> {
            ((CloudCredential) inv.getArgument(0)).setId(21L);
            return 1;
        });

        // 过期时间早于当前时间 -> 400
        CreateCredentialRequest expiredReq = new CreateCredentialRequest();
        expiredReq.setName("sts-past");
        expiredReq.setProviderCode("mock");
        expiredReq.setAuthType(CredentialAuthType.STS_TOKEN);
        expiredReq.setAccessKeyId("UNITTESTSTSKEY00001");
        expiredReq.setAccessKeySecret("unit-test-sts-secret");
        expiredReq.setSecurityToken("unit-test-session-token");
        expiredReq.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419100L)));
        assertThatThrownBy(() -> service.create(expiredReq, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        // 合法 STS_TOKEN 创建成功并加密 securityToken
        CreateCredentialRequest validSts = new CreateCredentialRequest();
        validSts.setName("sts-valid");
        validSts.setProviderCode("mock");
        validSts.setAuthType(CredentialAuthType.STS_TOKEN);
        validSts.setAccessKeyId("UNITTESTSTSKEY00001");
        validSts.setAccessKeySecret("unit-test-sts-secret");
        validSts.setSecurityToken("unit-test-session-token");
        validSts.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419200L + 3600L)));

        CreateCredentialResponse resp = service.create(validSts, true, "c", "127.0.0.1");
        assertThat(resp.getId()).isEqualTo(21L);
        ArgumentCaptor<CloudCredential> cap = ArgumentCaptor.forClass(CloudCredential.class);
        verify(credentialDao).insert(cap.capture());
        assertThat(cap.getValue().getSecurityToken()).startsWith("v1:").doesNotContain("unit-test-session-token");

        // 已过期 STS_TOKEN -> loadDto 抛 409 CREDENTIAL_EXPIRED
        CloudCredential expiredEntity = new CloudCredential();
        expiredEntity.setId(22L);
        expiredEntity.setName("sts-exp");
        expiredEntity.setProviderCode("mock");
        expiredEntity.setAuthType("STS_TOKEN");
        expiredEntity.setStatus(1);
        expiredEntity.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419199L)));
        when(credentialDao.selectById(22L)).thenReturn(expiredEntity);
        assertThatThrownBy(() -> service.loadDto(22L))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CREDENTIAL_EXPIRED);

        // 临近过期（10 分钟后过期，小于默认 15 分钟阈值）-> loadDto 允许读，loadDtoForWrite 抛 409 CREDENTIAL_EXPIRING，VO expiresSoon=true
        CloudCredential soonEntity = new CloudCredential();
        soonEntity.setId(23L);
        soonEntity.setName("sts-soon");
        soonEntity.setProviderCode("mock");
        soonEntity.setAuthType("STS_TOKEN");
        soonEntity.setStatus(1);
        soonEntity.setAccessKeyId(cipher.encrypt("UNITTESTSTSKEY00002"));
        soonEntity.setAccessKeySecret(cipher.encrypt("unit-test-sts-secret"));
        soonEntity.setSecurityToken(cipher.encrypt("unit-test-token"));
        soonEntity.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419200L + 600L)));
        when(credentialDao.selectById(23L)).thenReturn(soonEntity);

        assertThat(service.get(23L, "c", "127.0.0.1").isExpiresSoon()).isTrue();
        assertThat(service.loadDto(23L).getSecurityToken()).isEqualTo("unit-test-token");
        assertThatThrownBy(() -> service.loadDtoForWrite(23L))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CREDENTIAL_EXPIRING);
    }

    @Test
    public void createsAssumeRoleWithGeneratedExternalIdDefaultsAndRejectsAliyunRuntimeBase() {
        when(providerRegistry.get("aws")).thenReturn(provider);
        when(provider.code()).thenReturn("aws");
        when(provider.verifyCredential(any())).thenReturn(
                new CallerIdentity("112233445566", "role-u", "arn:aws:sts::112233445566:assumed-role/cpa/session"));
        when(credentialDao.insert(any(CloudCredential.class))).thenAnswer(inv -> {
            ((CloudCredential) inv.getArgument(0)).setId(31L);
            return 1;
        });

        CreateCredentialRequest awsRole = new CreateCredentialRequest();
        awsRole.setName("aws-cross-acct");
        awsRole.setProviderCode("aws");
        awsRole.setAuthType(CredentialAuthType.ASSUME_ROLE);
        awsRole.setBaseSource("RUNTIME");
        awsRole.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");

        CreateCredentialResponse resp = service.create(awsRole, true, "c", "127.0.0.1");
        assertThat(resp.getId()).isEqualTo(31L);
        assertThat(resp.getExternalId()).hasSize(16);

        ArgumentCaptor<CloudCredential> savedCap = ArgumentCaptor.forClass(CloudCredential.class);
        verify(credentialDao).insert(savedCap.capture());
        assertThat(savedCap.getValue().getRoleSessionName()).isEqualTo(CredentialService.DEFAULT_ROLE_SESSION_NAME);
        assertThat(savedCap.getValue().getRoleSessionDurationSeconds()).isEqualTo(3600);
        assertThat(savedCap.getValue().getBaseSource()).isEqualTo("RUNTIME");

        // 阿里云 ASSUME_ROLE 禁止 baseSource=RUNTIME -> 400
        CloudProvider aliyunProvider = org.mockito.Mockito.mock(CloudProvider.class);
        when(aliyunProvider.code()).thenReturn("aliyun");
        when(aliyunProvider.supportedAuthTypes()).thenReturn(Arrays.asList(CredentialAuthType.values()));
        when(providerRegistry.get("aliyun")).thenReturn(aliyunProvider);

        CreateCredentialRequest aliRuntime = new CreateCredentialRequest();
        aliRuntime.setName("ali-bad");
        aliRuntime.setProviderCode("aliyun");
        aliRuntime.setAuthType(CredentialAuthType.ASSUME_ROLE);
        aliRuntime.setBaseSource("RUNTIME");
        aliRuntime.setRoleArn("acs:ram::1234567890123456:role/cachecloud-provider");
        assertThatThrownBy(() -> service.create(aliRuntime, false, "c", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    @Test
    public void updatesPreservingNullSecretsVerifiesResetsAndGeneratesTemplate() {
        CloudCredential existing = new CloudCredential();
        existing.setId(40L);
        existing.setName("role-orig");
        existing.setProviderCode("aws");
        existing.setAuthType("ASSUME_ROLE");
        existing.setBaseSource("STORED");
        existing.setAccessKeyId(cipher.encrypt("UNITTESTBASEAK0001"));
        existing.setAccessKeySecret(cipher.encrypt("unit-test-base-sk"));
        existing.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");
        existing.setExternalId("ext1234567890abc");
        existing.setRoleSessionName("cachecloud-provider-adaptor");
        existing.setRoleSessionDurationSeconds(3600);
        existing.setStatus(1);

        when(credentialDao.selectById(40L)).thenReturn(existing);
        when(providerRegistry.get("aws")).thenReturn(provider);
        when(provider.code()).thenReturn("aws");
        when(provider.verifyCredential(any())).thenReturn(
                new CallerIdentity("112233445566", "u", "arn:aws:sts::112233445566:assumed-role/cachecloud-provider/s"));

        UpdateCredentialRequest upd = new UpdateCredentialRequest();
        upd.setAccountAlias("prod-aws");
        service.update(40L, upd, true, "cachecloud-web", "127.0.0.1");
        verify(credentialDao).updateById(any(CloudCredential.class));
        verify(clientRegistry).evict(40L);

        VerifyResultVO vr = service.verify(40L, "cachecloud-web", "127.0.0.1");
        assertThat(vr.isOk()).isTrue();
        assertThat(vr.getIdentity().getAccountId()).isEqualTo("112233445566");
        verify(credentialDao).updateVerifyResult(eq(40L), anyString(), any(Date.class), eq(1), anyString());

        service.reset(40L, "cachecloud-web", "127.0.0.1");
        verify(auditLogService).log(eq("cachecloud-web"), eq("RESET"), eq("CREDENTIAL"), eq("40"), anyString(), eq("127.0.0.1"));

        AssumeRoleTemplateVO tpl = service.assumeRoleTemplate(40L, "cachecloud-web", "127.0.0.1");
        assertThat(tpl.getExternalId()).isEqualTo("ext1234567890abc");
    }

    @Test
    public void updateSwitchAssumeRoleStoredToRuntimeClearsSecretsToNullAndSubsequentUpdateWorks() {
        CloudCredential existing = new CloudCredential();
        existing.setId(41L);
        existing.setName("role-switch");
        existing.setProviderCode("aws");
        existing.setAuthType("ASSUME_ROLE");
        existing.setBaseSource("STORED");
        existing.setAccessKeyId(cipher.encrypt("UNITTESTBASEAK0009"));
        existing.setAccessKeySecret(cipher.encrypt("unit-test-base-sk-9"));
        existing.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");
        existing.setExternalId("ext1234567890xyz");
        existing.setRoleSessionName("cachecloud-provider-adaptor");
        existing.setRoleSessionDurationSeconds(3600);
        existing.setStatus(1);

        when(credentialDao.selectById(41L)).thenReturn(existing);
        when(providerRegistry.get("aws")).thenReturn(provider);
        when(provider.code()).thenReturn("aws");

        UpdateCredentialRequest toRuntime = new UpdateCredentialRequest();
        toRuntime.setBaseSource("RUNTIME");
        service.update(41L, toRuntime, false, "cachecloud-web", "127.0.0.1");

        ArgumentCaptor<CloudCredential> cap = ArgumentCaptor.forClass(CloudCredential.class);
        verify(credentialDao).updateById(cap.capture());
        CloudCredential saved = cap.getValue();
        assertThat(saved.getBaseSource()).isEqualTo("RUNTIME");
        assertThat(saved.getAccessKeyId()).isNull();
        assertThat(saved.getAccessKeySecret()).isNull();
        assertThat(saved.getSecurityToken()).isNull();

        // 即使历史行存在空串密文，再次更新也不会触发密文解密异常
        saved.setProviderCode("aws");
        saved.setAuthType("ASSUME_ROLE");
        saved.setAccessKeyId("");
        when(credentialDao.selectById(41L)).thenReturn(saved);
        UpdateCredentialRequest rename = new UpdateCredentialRequest();
        rename.setAccountAlias("runtime-aws");
        service.update(41L, rename, false, "cachecloud-web", "127.0.0.1");
    }

    @Test
    public void recordsVerifyFailureAndAuditRowWhenProviderThrowsCpaException() {
        CloudCredential entity = new CloudCredential();
        entity.setId(60L);
        entity.setName("gcp-oauth");
        entity.setProviderCode("gcp");
        entity.setAuthType("AK_SK");
        entity.setStatus(1);
        entity.setIdentityArn("arn:gcp:old");

        when(credentialDao.selectById(60L)).thenReturn(entity);
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(provider.verifyCredential(any())).thenThrow(
                new CpaException(ErrorCode.INVALID_PARAM, "GCP 凭证缺少 projectId"));

        assertThatThrownBy(() -> service.verify(60L, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        verify(credentialDao).updateVerifyResult(eq(60L), eq("arn:gcp:old"), any(Date.class), eq(0),
                eq("GCP 凭证缺少 projectId"));

        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).log(eq("cachecloud-web"), eq("VERIFY"), eq("CREDENTIAL"), eq("60"),
                detailCap.capture(), eq("127.0.0.1"));
        assertThat(detailCap.getValue()).contains("ok=false");
    }

    @Test
    public void recordsVerifyFailureAndAuditRowWhenProviderThrowsProviderException() {
        CloudCredential entity = new CloudCredential();
        entity.setId(61L);
        entity.setName("mock-verify-fail");
        entity.setProviderCode("mock");
        entity.setAuthType("AK_SK");
        entity.setStatus(1);

        when(credentialDao.selectById(61L)).thenReturn(entity);
        when(providerRegistry.get("mock")).thenReturn(provider);
        when(provider.verifyCredential(any())).thenThrow(
                new ProviderException("mock", "AuthFailure", "密钥无效"));

        assertThatThrownBy(() -> service.verify(61L, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(ProviderException.class);

        verify(credentialDao).updateVerifyResult(eq(61L), any(), any(Date.class), eq(0), eq("密钥无效"));
        verify(auditLogService).log(eq("cachecloud-web"), eq("VERIFY"), eq("CREDENTIAL"), eq("61"),
                contains("ok=false"), eq("127.0.0.1"));
    }

    @Test
    public void clampsHugePageToNonNegativeOffset() {
        when(credentialDao.countPage(null, null)).thenReturn(1L);
        when(credentialDao.selectPage(isNull(), isNull(), anyInt(), anyInt()))
                .thenReturn(Collections.<CloudCredential>emptyList());

        service.page(null, null, Integer.MAX_VALUE, 200, "cachecloud-web", "127.0.0.1");

        ArgumentCaptor<Integer> offsetCap = ArgumentCaptor.forClass(Integer.class);
        verify(credentialDao).selectPage(isNull(), isNull(), offsetCap.capture(), eq(200));
        assertThat(offsetCap.getValue()).isNotNegative();
    }

    @Test
    public void auditsPostUpdateCredentialNameOnRename() {
        CloudCredential existing = new CloudCredential();
        existing.setId(70L);
        existing.setName("old-name");
        existing.setProviderCode("mock");
        existing.setAuthType("AK_SK");
        existing.setBaseSource("STORED");
        existing.setAccessKeyId(cipher.encrypt("UNITTESTACCESSKEY0001"));
        existing.setAccessKeySecret(cipher.encrypt("unit-test-secret-value"));
        existing.setStatus(1);

        when(credentialDao.selectById(70L)).thenReturn(existing);
        when(providerRegistry.get("mock")).thenReturn(provider);
        when(provider.code()).thenReturn("mock");

        UpdateCredentialRequest upd = new UpdateCredentialRequest();
        upd.setName("new-name");
        service.update(70L, upd, false, "cachecloud-web", "127.0.0.1");

        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).log(eq("cachecloud-web"), eq("UPDATE"), eq("CREDENTIAL"), eq("70"),
                detailCap.capture(), eq("127.0.0.1"));
        assertThat(detailCap.getValue()).contains("name=new-name").doesNotContain("name=old-name");
    }

    @Test
    public void allowsDistinctGcpOauth2SubjectsInSameProjectButRejectsSameSubject() {
        stubFingerprintStore();
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(provider.code()).thenReturn("gcp");

        service.create(gcpOauthRequest("gcp-oauth-a",
                "{\"projectId\":\"p1\",\"sub\":\"sa-a@p1.iam.gserviceaccount.com\"}", "token-a"),
                false, "cachecloud-web", "127.0.0.1");
        service.create(gcpOauthRequest("gcp-oauth-b",
                "{\"projectId\":\"p1\",\"sub\":\"sa-b@p1.iam.gserviceaccount.com\"}", "token-b"),
                false, "cachecloud-web", "127.0.0.1");

        assertThatThrownBy(() -> service.create(gcpOauthRequest("gcp-oauth-c",
                "{\"projectId\":\"p1\",\"sub\":\"sa-a@p1.iam.gserviceaccount.com\"}", "token-c"),
                false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
    }

    @Test
    public void rejectsSameGcpOauth2TokenWithoutSubjectInSameProject() {
        stubFingerprintStore();
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(provider.code()).thenReturn("gcp");

        service.create(gcpOauthRequest("gcp-oauth-no-sub-a", "{\"projectId\":\"p1\"}", "token-x"),
                false, "cachecloud-web", "127.0.0.1");
        service.create(gcpOauthRequest("gcp-oauth-no-sub-b", "{\"projectId\":\"p1\"}", "token-y"),
                false, "cachecloud-web", "127.0.0.1");

        assertThatThrownBy(() -> service.create(gcpOauthRequest("gcp-oauth-no-sub-c",
                "{\"projectId\":\"p1\"}", "token-x"), false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
    }

    @Test
    public void derivesGcpOauth2SubjectFromJwtTokenWhenExtraJsonHasNoSubject() {
        stubFingerprintStore();
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(provider.code()).thenReturn("gcp");

        service.create(gcpOauthRequest("gcp-oauth-jwt-a", "{\"projectId\":\"p1\"}",
                jwtWithSubject("sa-a@p1.iam.gserviceaccount.com")), false, "cachecloud-web", "127.0.0.1");
        service.create(gcpOauthRequest("gcp-oauth-jwt-b", "{\"projectId\":\"p1\"}",
                jwtWithSubject("sa-b@p1.iam.gserviceaccount.com")), false, "cachecloud-web", "127.0.0.1");

        assertThatThrownBy(() -> service.create(gcpOauthRequest("gcp-oauth-jwt-c", "{\"projectId\":\"p1\"}",
                jwtWithSubject("sa-a@p1.iam.gserviceaccount.com")), false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
    }

    private void stubFingerprintStore() {
        Map<String, CloudCredential> store = new HashMap<String, CloudCredential>();
        when(credentialDao.selectByFingerprint(anyString(), anyString()))
                .thenAnswer(inv -> store.get(inv.getArgument(1)));
        when(credentialDao.insert(any(CloudCredential.class))).thenAnswer(inv -> {
            CloudCredential entity = inv.getArgument(0);
            entity.setId(100L + store.size());
            store.put(entity.getSecretFingerprint(), entity);
            return 1;
        });
    }

    private static CreateCredentialRequest gcpOauthRequest(String name, String extraJson, String token) {
        CreateCredentialRequest req = new CreateCredentialRequest();
        req.setName(name);
        req.setProviderCode("gcp");
        req.setAuthType(CredentialAuthType.STS_TOKEN);
        req.setSecurityToken(token);
        req.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419200L + 3600L)));
        req.setExtraJson(extraJson);
        return req;
    }

    private static String jwtWithSubject(String subject) {
        String header = base64Url("{\"alg\":\"none\"}");
        String payload = base64Url("{\"sub\":\"" + subject + "\",\"scope\":\"https://www.googleapis.com/auth/cloud-platform\"}");
        return header + "." + payload + ".c2ln";
    }

    private static String base64Url(String raw) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void supportsGcpAuthTypesAutoExtractsSaMetadataAndDeserializesExtraJson() {
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(provider.code()).thenReturn("gcp");
        when(credentialDao.insert(any(CloudCredential.class))).thenAnswer(inv -> {
            ((CloudCredential) inv.getArgument(0)).setId(51L);
            return 1;
        });

        // 1. GCP AK_SK (Service Account JSON)：未传 accessKeyId / extraJson 时自动提取 client_email 与 projectId
        CreateCredentialRequest saReq = new CreateCredentialRequest();
        saReq.setName("gcp-sa");
        saReq.setProviderCode("gcp");
        saReq.setAuthType(CredentialAuthType.AK_SK);
        saReq.setAccessKeySecret("{\"type\":\"service_account\",\"project_id\":\"gcp-proj-1\","
                + "\"client_email\":\"bot@gcp-proj-1.iam.gserviceaccount.com\",\"private_key\":\"unit-test-pem\"}");

        CreateCredentialResponse resp = service.create(saReq, false, "cachecloud-web", "127.0.0.1");
        assertThat(resp.getId()).isEqualTo(51L);
        ArgumentCaptor<CloudCredential> cap = ArgumentCaptor.forClass(CloudCredential.class);
        verify(credentialDao).insert(cap.capture());
        CloudCredential inserted = cap.getValue();
        assertThat(cipher.decrypt(inserted.getAccessKeyId())).isEqualTo("bot@gcp-proj-1.iam.gserviceaccount.com");
        assertThat(inserted.getExtraJson()).contains("gcp-proj-1");

        // loadDto 反序列化 extraJson -> dto.extra.projectId
        inserted.setId(51L);
        when(credentialDao.selectById(51L)).thenReturn(inserted);
        com.sohu.cache.cloud.provider.model.CloudCredential loaded = service.loadDto(51L);
        assertThat(loaded.getExtra()).containsEntry("projectId", "gcp-proj-1");

        // 2. GCP STS_TOKEN (OAuth2)：无需 AK/SK，需要 extraJson.projectId
        CreateCredentialRequest oauthReq = new CreateCredentialRequest();
        oauthReq.setName("gcp-oauth");
        oauthReq.setProviderCode("gcp");
        oauthReq.setAuthType(CredentialAuthType.STS_TOKEN);
        oauthReq.setSecurityToken("unit-test-oauth-tok");
        oauthReq.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419200L + 3600L)));
        oauthReq.setExtraJson("{\"projectId\":\"gcp-oauth-proj\"}");
        service.create(oauthReq, false, "cachecloud-web", "127.0.0.1");

        // 3. GCP ASSUME_ROLE (baseSource=RUNTIME)：校验 GCP SA 邮箱格式
        CreateCredentialRequest badRole = new CreateCredentialRequest();
        badRole.setName("gcp-bad-role");
        badRole.setProviderCode("gcp");
        badRole.setAuthType(CredentialAuthType.ASSUME_ROLE);
        badRole.setBaseSource("RUNTIME");
        badRole.setRoleArn("arn:aws:iam::112233445566:role/wrong");
        assertThatThrownBy(() -> service.create(badRole, false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        CreateCredentialRequest okRole = new CreateCredentialRequest();
        okRole.setName("gcp-impersonate");
        okRole.setProviderCode("gcp");
        okRole.setAuthType(CredentialAuthType.ASSUME_ROLE);
        okRole.setBaseSource("RUNTIME");
        okRole.setRoleArn("target-sa@byoc-proj.iam.gserviceaccount.com");
        service.create(okRole, false, "cachecloud-web", "127.0.0.1");

        // 4. 非法 GCP SA JSON 与缺少 projectId 的 GCP STS_TOKEN 均被 400 拦截
        CreateCredentialRequest invalidSa = new CreateCredentialRequest();
        invalidSa.setName("gcp-bad-sa");
        invalidSa.setProviderCode("gcp");
        invalidSa.setAuthType(CredentialAuthType.AK_SK);
        invalidSa.setAccessKeySecret("{\"type\":\"authorized_user\"}");
        assertThatThrownBy(() -> service.create(invalidSa, false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        CreateCredentialRequest noProjOauth = new CreateCredentialRequest();
        noProjOauth.setName("gcp-oauth-noproj");
        noProjOauth.setProviderCode("gcp");
        noProjOauth.setAuthType(CredentialAuthType.STS_TOKEN);
        noProjOauth.setSecurityToken("unit-test-oauth-tok-2");
        noProjOauth.setTokenExpiration(Date.from(Instant.ofEpochSecond(1730419200L + 3600L)));
        assertThatThrownBy(() -> service.create(noProjOauth, false, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        // 5. GCP ASSUME_ROLE (baseSource=STORED) 与 RUNTIME_IDENTITY（带 projectId 区分指纹）
        CreateCredentialRequest storedRole = new CreateCredentialRequest();
        storedRole.setName("gcp-imp-stored");
        storedRole.setProviderCode("gcp");
        storedRole.setAuthType(CredentialAuthType.ASSUME_ROLE);
        storedRole.setBaseSource("STORED");
        storedRole.setAccessKeySecret("{\"type\":\"service_account\",\"project_id\":\"base-proj\","
                + "\"client_email\":\"base@base-proj.iam.gserviceaccount.com\",\"private_key\":\"unit-test-pem\"}");
        storedRole.setRoleArn("target2@byoc-proj.iam.gserviceaccount.com");
        service.create(storedRole, false, "cachecloud-web", "127.0.0.1");

        CreateCredentialRequest gcpRuntime = new CreateCredentialRequest();
        gcpRuntime.setName("gcp-rt");
        gcpRuntime.setProviderCode("gcp");
        gcpRuntime.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        gcpRuntime.setExtraJson("{\"projectId\":\"host-proj\"}");
        service.create(gcpRuntime, false, "cachecloud-web", "127.0.0.1");
    }
}
