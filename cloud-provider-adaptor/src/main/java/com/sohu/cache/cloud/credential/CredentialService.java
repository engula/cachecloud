package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.credential.dao.CloudCredentialDao;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
import com.sohu.cache.cloud.credential.entity.CloudCredential;
import com.sohu.cache.cloud.crypto.CredentialCipher;
import com.sohu.cache.cloud.crypto.SecretFingerprint;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 云凭证管理服务（M1 子集：RUNTIME_IDENTITY 与 AK_SK 创建/查询/删除/解密/种子初始化；STS_TOKEN 与 ASSUME_ROLE 在 M4 补齐）
 */
@Service
public class CredentialService {

    private static final Logger log = LoggerFactory.getLogger(CredentialService.class);
    private static final String RESOURCE_CREDENTIAL = "CREDENTIAL";
    public static final String LOCAL_DOCKER_CREDENTIAL_NAME = "local-docker";

    private final CloudCredentialDao credentialDao;
    private final CloudProviderRegistry providerRegistry;
    private final CredentialCipher cipher;
    private final SecretFingerprint fingerprint;
    private final AuditLogService auditLogService;
    private final CredentialClientRegistry clientRegistry;
    private final Clock clock;

    @Autowired
    public CredentialService(CloudCredentialDao credentialDao,
                             CloudProviderRegistry providerRegistry,
                             CredentialCipher cipher,
                             SecretFingerprint fingerprint,
                             AuditLogService auditLogService,
                             CredentialClientRegistry clientRegistry) {
        this(credentialDao, providerRegistry, cipher, fingerprint, auditLogService, clientRegistry, Clock.systemUTC());
    }

    public CredentialService(CloudCredentialDao credentialDao,
                             CloudProviderRegistry providerRegistry,
                             CredentialCipher cipher,
                             SecretFingerprint fingerprint,
                             AuditLogService auditLogService,
                             CredentialClientRegistry clientRegistry,
                             Clock clock) {
        this.credentialDao = credentialDao;
        this.providerRegistry = providerRegistry;
        this.cipher = cipher;
        this.fingerprint = fingerprint;
        this.auditLogService = auditLogService;
        this.clientRegistry = clientRegistry;
        this.clock = clock;
    }

    public CreateCredentialResponse create(CreateCredentialRequest req,
                                           boolean verify,
                                           String clientKey,
                                           String clientIp) {
        String providerCode = req.getProviderCode() == null ? null : req.getProviderCode().trim();
        CloudProvider provider = providerRegistry.get(providerCode);
        validateForCreate(req, provider);

        if (credentialDao.selectByName(req.getName().trim()) != null) {
            throw new CpaException(ErrorCode.CONFLICT, "凭证名称已存在: " + req.getName());
        }

        String discriminator = discriminatorOf(req);
        String fp = fingerprint.of(providerCode, req.getAuthType().name(), discriminator);
        if (credentialDao.selectByFingerprint(providerCode, fp) != null) {
            throw new CpaException(ErrorCode.CONFLICT, "相同身份的云凭证已存在，禁止重复创建");
        }

        com.sohu.cache.cloud.provider.model.CloudCredential plainDto = toPlainDto(req, providerCode);
        String identityArn = null;
        Integer verifyOk = null;
        Date verifyTime = null;
        String verifyMessage = null;
        if (verify) {
            CallerIdentity identity = provider.verifyCredential(plainDto);
            identityArn = identity == null ? null : identity.getArn();
            verifyOk = 1;
            verifyTime = Date.from(clock.instant());
            verifyMessage = "校验成功";
        }

        CloudCredential entity = new CloudCredential();
        entity.setName(req.getName().trim());
        entity.setProviderCode(providerCode);
        entity.setAuthType(req.getAuthType().name());
        entity.setBaseSource(req.getAuthType() == CredentialAuthType.RUNTIME_IDENTITY ? "RUNTIME" : "STORED");
        if (req.getAuthType() == CredentialAuthType.AK_SK) {
            entity.setAccessKeyId(cipher.encrypt(req.getAccessKeyId().trim()));
            entity.setAccessKeySecret(cipher.encrypt(req.getAccessKeySecret().trim()));
        }
        entity.setSecretFingerprint(fp);
        entity.setAccountAlias(req.getAccountAlias());
        entity.setIdentityArn(identityArn);
        entity.setExtraJson(req.getExtraJson());
        entity.setStatus(1);
        entity.setLastVerifyTime(verifyTime);
        entity.setLastVerifyOk(verifyOk);
        entity.setLastVerifyMessage(verifyMessage);

        credentialDao.insert(entity);

        String maskedDetail = "name=" + entity.getName()
                + " provider=" + entity.getProviderCode()
                + " authType=" + entity.getAuthType()
                + (req.getAuthType() == CredentialAuthType.AK_SK
                ? " ak=" + CredentialMasker.maskAccessKey(req.getAccessKeyId().trim()) : "");
        auditLogService.log(clientKey, "CREATE", RESOURCE_CREDENTIAL,
                String.valueOf(entity.getId()), maskedDetail, clientIp);

        return new CreateCredentialResponse(entity.getId(), null);
    }

    public PageResult<CredentialVO> page(String providerCode,
                                         String authType,
                                         int page,
                                         int size,
                                         String clientKey,
                                         String clientIp) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(200, Math.max(1, size));
        int offset = (safePage - 1) * safeSize;

        long total = credentialDao.countPage(providerCode, authType);
        List<CloudCredential> rows = total == 0
                ? new ArrayList<CloudCredential>()
                : credentialDao.selectPage(providerCode, authType, offset, safeSize);

        List<CredentialVO> items = new ArrayList<CredentialVO>(rows.size());
        for (CloudCredential row : rows) {
            items.add(toMaskedVo(row));
        }

        auditLogService.log(clientKey, "VIEW", RESOURCE_CREDENTIAL, null,
                "list provider=" + (providerCode == null ? "*" : providerCode) + " total=" + total, clientIp);
        return PageResult.of(total, safePage, safeSize, items);
    }

    public CredentialVO get(Long id, String clientKey, String clientIp) {
        CloudCredential entity = requireEntity(id);
        CredentialVO vo = toMaskedVo(entity);
        auditLogService.log(clientKey, "VIEW", RESOURCE_CREDENTIAL, String.valueOf(id),
                "name=" + entity.getName(), clientIp);
        return vo;
    }

    public void delete(Long id, String clientKey, String clientIp) {
        CloudCredential entity = requireEntity(id);
        long refs = credentialDao.countActiveReferences(id);
        if (refs > 0) {
            throw new CpaException(ErrorCode.CONFLICT, "该凭证仍被 " + refs + " 个云主机或网络资源引用，无法删除");
        }
        credentialDao.deleteById(id);
        clientRegistry.evict(id);
        auditLogService.log(clientKey, "DELETE", RESOURCE_CREDENTIAL, String.valueOf(id),
                "name=" + entity.getName() + " provider=" + entity.getProviderCode(), clientIp);
    }

    /**
     * 唯一允许解密凭证的入口：仅供内部服务发起云 API 调用前构造内存态 DTO
     */
    public com.sohu.cache.cloud.provider.model.CloudCredential loadDto(Long id) {
        CloudCredential entity = requireEntity(id);
        if (entity.getStatus() != null && entity.getStatus() == 0) {
            throw new CpaException(ErrorCode.CONFLICT, "凭证已停用: " + entity.getName());
        }
        com.sohu.cache.cloud.provider.model.CloudCredential dto = new com.sohu.cache.cloud.provider.model.CloudCredential();
        dto.setId(entity.getId());
        dto.setProviderCode(entity.getProviderCode());
        dto.setAuthType(CredentialAuthType.valueOf(entity.getAuthType()));
        if (entity.getAccessKeyId() != null) {
            dto.setAccessKeyId(cipher.decrypt(entity.getAccessKeyId()));
        }
        if (entity.getAccessKeySecret() != null) {
            dto.setAccessKeySecret(cipher.decrypt(entity.getAccessKeySecret()));
        }
        if (entity.getSecurityToken() != null) {
            dto.setSecurityToken(cipher.decrypt(entity.getSecurityToken()));
        }
        dto.setTokenExpiration(entity.getTokenExpiration());
        dto.setRoleArn(entity.getRoleArn());
        dto.setRoleSessionName(entity.getRoleSessionName());
        dto.setExternalId(entity.getExternalId());
        dto.setRoleSessionDurationSeconds(entity.getRoleSessionDurationSeconds());
        dto.setSessionPolicyJson(entity.getSessionPolicyJson());
        dto.setBaseFromRuntime("RUNTIME".equalsIgnoreCase(entity.getBaseSource()));
        return dto;
    }

    /**
     * 本地 Docker 模式启动时幂等初始化默认 local-docker 凭证
     */
    public void seedLocalDockerIfEnabled() {
        CloudCredential existing = credentialDao.selectByName(LOCAL_DOCKER_CREDENTIAL_NAME);
        if (existing != null) {
            return;
        }
        String fp = fingerprint.of("docker", CredentialAuthType.RUNTIME_IDENTITY.name(), "runtime");
        if (credentialDao.selectByFingerprint("docker", fp) != null) {
            return;
        }
        CloudCredential seed = new CloudCredential();
        seed.setName(LOCAL_DOCKER_CREDENTIAL_NAME);
        seed.setProviderCode("docker");
        seed.setAuthType(CredentialAuthType.RUNTIME_IDENTITY.name());
        seed.setBaseSource("RUNTIME");
        seed.setSecretFingerprint(fp);
        seed.setAccountAlias("local-docker");
        seed.setIdentityArn("arn:local:docker:dev");
        seed.setStatus(1);
        seed.setLastVerifyTime(Date.from(clock.instant()));
        seed.setLastVerifyOk(1);
        seed.setLastVerifyMessage("本地Docker默认凭证自动初始化");
        credentialDao.insert(seed);
        log.info("已自动初始化本地 Docker 默认凭证: id={}, name={}", seed.getId(), seed.getName());
    }

    private CloudCredential requireEntity(Long id) {
        CloudCredential entity = credentialDao.selectById(id);
        if (entity == null) {
            throw new CpaException(ErrorCode.NOT_FOUND, "凭证不存在: " + id);
        }
        return entity;
    }

    private void validateForCreate(CreateCredentialRequest req, CloudProvider provider) {
        CredentialAuthType authType = req.getAuthType();
        if (provider.supportedAuthTypes() == null || !provider.supportedAuthTypes().contains(authType)) {
            throw new CpaException(ErrorCode.INVALID_PARAM,
                    "云厂商 " + provider.code() + " 不支持认证类型 " + authType);
        }
        if (authType == CredentialAuthType.AK_SK) {
            if (isBlank(req.getAccessKeyId()) || isBlank(req.getAccessKeySecret())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AK_SK 凭证必须填写 accessKeyId 和 accessKeySecret");
            }
            if (!isBlank(req.getSecurityToken()) || !isBlank(req.getRoleArn()) || !isBlank(req.getExternalId())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AK_SK 凭证不允许携带 securityToken/roleArn/externalId");
            }
        } else if (authType == CredentialAuthType.RUNTIME_IDENTITY) {
            if (!isBlank(req.getAccessKeyId()) || !isBlank(req.getAccessKeySecret())
                    || !isBlank(req.getSecurityToken()) || !isBlank(req.getRoleArn())
                    || !isBlank(req.getExternalId()) || !isBlank(req.getRoleSessionName())
                    || req.getRoleSessionDurationSeconds() != null || !isBlank(req.getSessionPolicy())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "RUNTIME_IDENTITY 凭证不允许传入任何密钥或角色字段");
            }
        } else {
            throw new CpaException(ErrorCode.INVALID_PARAM, "当前阶段暂不支持认证类型 " + authType + "（将在 M4 启用）");
        }
    }

    private String discriminatorOf(CreateCredentialRequest req) {
        if (req.getAuthType() == CredentialAuthType.AK_SK) {
            return req.getAccessKeyId().trim();
        }
        return "runtime";
    }

    private com.sohu.cache.cloud.provider.model.CloudCredential toPlainDto(CreateCredentialRequest req, String providerCode) {
        com.sohu.cache.cloud.provider.model.CloudCredential dto = new com.sohu.cache.cloud.provider.model.CloudCredential();
        dto.setProviderCode(providerCode);
        dto.setAuthType(req.getAuthType());
        if (req.getAuthType() == CredentialAuthType.AK_SK) {
            dto.setAccessKeyId(req.getAccessKeyId().trim());
            dto.setAccessKeySecret(req.getAccessKeySecret().trim());
        }
        return dto;
    }

    private CredentialVO toMaskedVo(CloudCredential entity) {
        CredentialVO vo = new CredentialVO();
        vo.setId(entity.getId());
        vo.setName(entity.getName());
        vo.setProviderCode(entity.getProviderCode());
        vo.setAuthType(entity.getAuthType());
        vo.setBaseSource(entity.getBaseSource());
        if (entity.getAccessKeyId() != null) {
            String plainAk = cipher.decrypt(entity.getAccessKeyId());
            vo.setAccessKeyIdMasked(CredentialMasker.maskAccessKey(plainAk));
        }
        vo.setRoleArnMasked(CredentialMasker.maskArn(entity.getRoleArn()));
        vo.setExternalIdMasked(CredentialMasker.maskExternalId(entity.getExternalId()));
        vo.setRoleSessionName(entity.getRoleSessionName());
        vo.setRoleSessionDurationSeconds(entity.getRoleSessionDurationSeconds());
        vo.setTokenExpiration(entity.getTokenExpiration());
        vo.setExpiresSoon(false);
        vo.setAccountAlias(entity.getAccountAlias());
        vo.setIdentityArn(CredentialMasker.maskArn(entity.getIdentityArn()));
        vo.setLastVerifyTime(entity.getLastVerifyTime());
        vo.setLastVerifyOk(entity.getLastVerifyOk());
        vo.setLastVerifyMessage(entity.getLastVerifyMessage());
        vo.setStatus(entity.getStatus());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
