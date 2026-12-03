package com.sohu.cache.cloud.credential;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.credential.dao.CloudCredentialDao;
import com.sohu.cache.cloud.credential.dto.AssumeRoleTemplateVO;
import com.sohu.cache.cloud.credential.dto.CreateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
import com.sohu.cache.cloud.credential.dto.UpdateCredentialRequest;
import com.sohu.cache.cloud.credential.dto.VerifyResultVO;
import com.sohu.cache.cloud.credential.entity.CloudCredential;
import com.sohu.cache.cloud.crypto.CredentialCipher;
import com.sohu.cache.cloud.crypto.SecretFingerprint;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 云凭证全生命周期管理服务（AK_SK / STS_TOKEN / ASSUME_ROLE / RUNTIME_IDENTITY）：
 * 负责参数矩阵校验、创建/更新实时校验、AES-GCM 加密、指纹查重、STS 过期守卫、脱敏视图、缓存驱逐与全量审计。
 */
@Service
public class CredentialService {

    private static final Logger log = LoggerFactory.getLogger(CredentialService.class);
    private static final String RESOURCE_CREDENTIAL = "CREDENTIAL";
    public static final String LOCAL_DOCKER_CREDENTIAL_NAME = "local-docker";
    public static final String DEFAULT_ROLE_SESSION_NAME = "cachecloud-provider-adaptor";

    private static final Pattern AWS_ROLE_ARN_PATTERN =
            Pattern.compile("^arn:aws(-[a-z0-9]+)?:iam::\\d{12}:role/.+$");
    private static final Pattern ALIYUN_ROLE_ARN_PATTERN =
            Pattern.compile("^acs:ram::\\d+:role/.+$");
    private static final Pattern GCP_SA_EMAIL_PATTERN =
            Pattern.compile("^[a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+\\.iam\\.gserviceaccount\\.com$");
    private static final Pattern MOCK_ROLE_ARN_PATTERN =
            Pattern.compile("^arn:mock:.+$");

    private static final String EXTERNAL_ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int EXTERNAL_ID_LENGTH = 16;
    private static final int MIN_ROLE_DURATION_SECONDS = 900;
    private static final int MAX_ROLE_DURATION_SECONDS = 43200;
    /** 分页页号上限，超出后按最大页号处理，避免偏移量溢出 */
    private static final int MAX_PAGE = 1000000;

    private final CloudCredentialDao credentialDao;
    private final CloudProviderRegistry providerRegistry;
    private final CredentialCipher cipher;
    private final SecretFingerprint fingerprint;
    private final AuditLogService auditLogService;
    private final CredentialClientRegistry clientRegistry;
    private final AssumeRoleTemplateService assumeRoleTemplateService;
    private final CpaProperties properties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public CredentialService(CloudCredentialDao credentialDao,
                             CloudProviderRegistry providerRegistry,
                             CredentialCipher cipher,
                             SecretFingerprint fingerprint,
                             AuditLogService auditLogService,
                             CredentialClientRegistry clientRegistry,
                             AssumeRoleTemplateService assumeRoleTemplateService,
                             CpaProperties properties) {
        this(credentialDao, providerRegistry, cipher, fingerprint, auditLogService,
                clientRegistry, assumeRoleTemplateService, properties, Clock.systemUTC());
    }

    public CredentialService(CloudCredentialDao credentialDao,
                             CloudProviderRegistry providerRegistry,
                             CredentialCipher cipher,
                             SecretFingerprint fingerprint,
                             AuditLogService auditLogService,
                             CredentialClientRegistry clientRegistry,
                             Clock clock) {
        this(credentialDao, providerRegistry, cipher, fingerprint, auditLogService,
                clientRegistry, new AssumeRoleTemplateService(), new CpaProperties(), clock);
    }

    public CredentialService(CloudCredentialDao credentialDao,
                             CloudProviderRegistry providerRegistry,
                             CredentialCipher cipher,
                             SecretFingerprint fingerprint,
                             AuditLogService auditLogService,
                             CredentialClientRegistry clientRegistry,
                             AssumeRoleTemplateService assumeRoleTemplateService,
                             CpaProperties properties,
                             Clock clock) {
        this.credentialDao = credentialDao;
        this.providerRegistry = providerRegistry;
        this.cipher = cipher;
        this.fingerprint = fingerprint;
        this.auditLogService = auditLogService;
        this.clientRegistry = clientRegistry;
        this.assumeRoleTemplateService = assumeRoleTemplateService;
        this.properties = properties == null ? new CpaProperties() : properties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * 凭证写入与审计行写入必须是同一个工作单元：审计写失败时凭证写一并回滚
     */
    @Transactional
    public CreateCredentialResponse create(CreateCredentialRequest req,
                                           boolean verify,
                                           String clientKey,
                                           String clientIp) {
        String providerCode = req.getProviderCode() == null ? null : req.getProviderCode().trim();
        CloudProvider provider = providerRegistry.get(providerCode);

        ResolvedCredential resolved = resolveAndValidateForCreate(req, provider);

        if (credentialDao.selectByName(req.getName().trim()) != null) {
            throw new CpaException(ErrorCode.CONFLICT, "凭证名称已存在: " + req.getName());
        }

        String fp = fingerprint.of(providerCode, resolved.authType.name(), resolved.discriminator);
        if (credentialDao.selectByFingerprint(providerCode, fp) != null) {
            throw new CpaException(ErrorCode.CONFLICT, "相同身份的云凭证已存在，禁止重复创建");
        }

        String identityArn = null;
        Integer verifyOk = null;
        Date verifyTime = null;
        String verifyMessage = null;
        if (verify) {
            CallerIdentity identity = provider.verifyCredential(resolved.plainDto);
            identityArn = identity == null ? null : identity.getArn();
            verifyOk = 1;
            verifyTime = Date.from(clock.instant());
            verifyMessage = "校验成功";
        }

        CloudCredential entity = new CloudCredential();
        entity.setName(req.getName().trim());
        entity.setProviderCode(providerCode);
        entity.setAuthType(resolved.authType.name());
        entity.setBaseSource(resolved.baseSource);
        if (!isBlank(resolved.plainDto.getAccessKeyId())) {
            entity.setAccessKeyId(cipher.encrypt(resolved.plainDto.getAccessKeyId()));
        }
        if (!isBlank(resolved.plainDto.getAccessKeySecret())) {
            entity.setAccessKeySecret(cipher.encrypt(resolved.plainDto.getAccessKeySecret()));
        }
        if (!isBlank(resolved.plainDto.getSecurityToken())) {
            entity.setSecurityToken(cipher.encrypt(resolved.plainDto.getSecurityToken()));
        }
        entity.setTokenExpiration(resolved.plainDto.getTokenExpiration());
        entity.setRoleArn(resolved.plainDto.getRoleArn());
        entity.setRoleSessionName(resolved.plainDto.getRoleSessionName());
        entity.setExternalId(resolved.plainDto.getExternalId());
        entity.setRoleSessionDurationSeconds(resolved.plainDto.getRoleSessionDurationSeconds());
        entity.setSessionPolicyJson(resolved.plainDto.getSessionPolicyJson());
        entity.setSecretFingerprint(fp);
        entity.setAccountAlias(req.getAccountAlias());
        entity.setIdentityArn(identityArn);
        entity.setExtraJson(resolved.extraJson);
        entity.setStatus(1);
        entity.setLastVerifyTime(verifyTime);
        entity.setLastVerifyOk(verifyOk);
        entity.setLastVerifyMessage(verifyMessage);

        credentialDao.insert(entity);

        auditLogService.log(clientKey, "CREATE", RESOURCE_CREDENTIAL,
                String.valueOf(entity.getId()), buildMaskedAuditDetail(entity, resolved.plainDto), clientIp);

        return new CreateCredentialResponse(entity.getId(), resolved.generatedExternalId);
    }

    /**
     * 凭证更新与审计行写入必须是同一个工作单元：审计写失败时凭证写一并回滚
     */
    @Transactional
    public void update(Long id,
                       UpdateCredentialRequest req,
                       boolean verify,
                       String clientKey,
                       String clientIp) {
        CloudCredential existing = requireEntity(id);
        CloudProvider provider = providerRegistry.get(existing.getProviderCode());
        CredentialAuthType authType = CredentialAuthType.valueOf(existing.getAuthType());

        String targetName = isBlank(req.getName()) ? existing.getName() : req.getName().trim();
        if (!targetName.equals(existing.getName())) {
            CloudCredential dupName = credentialDao.selectByName(targetName);
            if (dupName != null && !dupName.getId().equals(id)) {
                throw new CpaException(ErrorCode.CONFLICT, "凭证名称已存在: " + targetName);
            }
        }

        // 合并现有密文（传 null 表示保持不变；传空串或切换为 RUNTIME 时清空为 NULL）
        String existingAk = isBlank(existing.getAccessKeyId()) ? null : cipher.decrypt(existing.getAccessKeyId());
        String existingSk = isBlank(existing.getAccessKeySecret()) ? null : cipher.decrypt(existing.getAccessKeySecret());
        String existingSts = isBlank(existing.getSecurityToken()) ? null : cipher.decrypt(existing.getSecurityToken());

        String baseSource = isBlank(req.getBaseSource()) ? existing.getBaseSource() : req.getBaseSource().trim().toUpperCase();
        String ak = req.getAccessKeyId() != null ? trimToNull(req.getAccessKeyId()) : existingAk;
        String sk = req.getAccessKeySecret() != null ? trimToNull(req.getAccessKeySecret()) : existingSk;
        String sts = req.getSecurityToken() != null ? trimToNull(req.getSecurityToken()) : existingSts;
        Date tokenExp = req.getTokenExpiration() != null ? req.getTokenExpiration() : existing.getTokenExpiration();
        String roleArn = req.getRoleArn() != null ? trimToNull(req.getRoleArn()) : existing.getRoleArn();
        String roleSessionName = req.getRoleSessionName() != null ? trimToNull(req.getRoleSessionName()) : existing.getRoleSessionName();
        String externalId = req.getExternalId() != null ? trimToNull(req.getExternalId()) : existing.getExternalId();
        Integer duration = req.getRoleSessionDurationSeconds() != null
                ? req.getRoleSessionDurationSeconds() : existing.getRoleSessionDurationSeconds();
        String sessionPolicy = req.getSessionPolicy() != null ? trimToNull(req.getSessionPolicy()) : existing.getSessionPolicyJson();
        String extraJson = req.getExtraJson() != null ? trimToNull(req.getExtraJson()) : existing.getExtraJson();

        if (authType == CredentialAuthType.ASSUME_ROLE && "RUNTIME".equals(baseSource)) {
            if (req.getAccessKeyId() == null) {
                ak = null;
            }
            if (req.getAccessKeySecret() == null) {
                sk = null;
            }
        }

        ResolvedCredential resolved = validateAndBuild(provider, authType, baseSource,
                ak, sk, sts, tokenExp, roleArn, roleSessionName, externalId, duration, sessionPolicy, extraJson, false);

        String fp = fingerprint.of(existing.getProviderCode(), authType.name(), resolved.discriminator);
        CloudCredential dupFp = credentialDao.selectByFingerprint(existing.getProviderCode(), fp);
        if (dupFp != null && !dupFp.getId().equals(id)) {
            throw new CpaException(ErrorCode.CONFLICT, "相同身份的云凭证已存在，无法更新为重复身份");
        }

        String identityArn = existing.getIdentityArn();
        Integer verifyOk = existing.getLastVerifyOk();
        Date verifyTime = existing.getLastVerifyTime();
        String verifyMessage = existing.getLastVerifyMessage();
        if (verify) {
            CallerIdentity identity = provider.verifyCredential(resolved.plainDto);
            identityArn = identity == null ? null : identity.getArn();
            verifyOk = 1;
            verifyTime = Date.from(clock.instant());
            verifyMessage = "校验成功";
        }

        Integer targetStatus = existing.getStatus();
        if (req.getStatus() != null) {
            if (req.getStatus() != 0 && req.getStatus() != 1) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "status 仅允许 0(停用) 或 1(启用)");
            }
            targetStatus = req.getStatus();
        }

        // 构造完整合并后的实体执行单条原子 UPDATE，确保清空或 STORED->RUNTIME 切换时密文列落库为 NULL 而非空串或残留旧值
        CloudCredential update = new CloudCredential();
        update.setId(id);
        update.setName(targetName);
        update.setBaseSource(resolved.baseSource);
        String finalAk = resolved.plainDto.getAccessKeyId();
        String finalSk = resolved.plainDto.getAccessKeySecret();
        String finalSts = resolved.plainDto.getSecurityToken();
        update.setAccessKeyId(isBlank(finalAk) ? null
                : (req.getAccessKeyId() == null && finalAk.equals(existingAk) ? existing.getAccessKeyId() : cipher.encrypt(finalAk)));
        update.setAccessKeySecret(isBlank(finalSk) ? null
                : (req.getAccessKeySecret() == null && finalSk.equals(existingSk) ? existing.getAccessKeySecret() : cipher.encrypt(finalSk)));
        update.setSecurityToken(isBlank(finalSts) ? null
                : (req.getSecurityToken() == null && finalSts.equals(existingSts) ? existing.getSecurityToken() : cipher.encrypt(finalSts)));
        update.setTokenExpiration(resolved.plainDto.getTokenExpiration());
        update.setRoleArn(resolved.plainDto.getRoleArn());
        update.setRoleSessionName(resolved.plainDto.getRoleSessionName());
        update.setExternalId(resolved.plainDto.getExternalId());
        update.setRoleSessionDurationSeconds(resolved.plainDto.getRoleSessionDurationSeconds());
        update.setSessionPolicyJson(resolved.plainDto.getSessionPolicyJson());
        update.setSecretFingerprint(fp);
        update.setAccountAlias(req.getAccountAlias() != null ? req.getAccountAlias() : existing.getAccountAlias());
        update.setExtraJson(resolved.extraJson);
        update.setStatus(targetStatus);
        update.setIdentityArn(identityArn);
        update.setLastVerifyTime(verifyTime);
        update.setLastVerifyOk(verifyOk);
        update.setLastVerifyMessage(verifyMessage);
        // 审计摘要必须反映更新后的凭证名（改名场景），provider 与认证类型沿用原记录
        update.setProviderCode(existing.getProviderCode());
        update.setAuthType(authType.name());

        credentialDao.updateById(update);
        clientRegistry.evict(id);

        auditLogService.log(clientKey, "UPDATE", RESOURCE_CREDENTIAL,
                String.valueOf(id), buildMaskedAuditDetail(update, resolved.plainDto), clientIp);
    }

    public VerifyResultVO verify(Long id, String clientKey, String clientIp) {
        CloudCredential entity = requireEntity(id);
        com.sohu.cache.cloud.provider.model.CloudCredential dto = loadDto(id);
        CloudProvider provider = providerRegistry.get(entity.getProviderCode());
        Date now = Date.from(clock.instant());
        CallerIdentity identity;
        try {
            identity = provider.verifyCredential(dto);
        } catch (ProviderException ex) {
            String msg = truncateMessage(ex.getProviderMessage() != null ? ex.getProviderMessage() : ex.getMessage());
            recordVerifyFailure(id, entity, now, msg, ex.getProviderErrorCode(), clientKey, clientIp);
            throw ex;
        } catch (CpaException ex) {
            String msg = truncateMessage(ex.getMessage());
            String code = ex.getCode() == null ? ErrorCode.INTERNAL_ERROR.name() : ex.getCode().name();
            recordVerifyFailure(id, entity, now, msg, code, clientKey, clientIp);
            throw ex;
        }
        String arn = identity == null ? null : identity.getArn();
        credentialDao.updateVerifyResult(id, arn, now, 1, "校验成功");
        auditLogService.log(clientKey, "VERIFY", RESOURCE_CREDENTIAL, String.valueOf(id),
                "ok=true identity=" + CredentialMasker.maskArn(arn), clientIp);
        return new VerifyResultVO(true, identity, "校验成功");
    }

    /**
     * 校验失败时必须落库失败结论并写 VERIFY 审计行，避免行上残留上一次的“校验成功”
     */
    private void recordVerifyFailure(Long id,
                                     CloudCredential entity,
                                     Date now,
                                     String message,
                                     String errorCode,
                                     String clientKey,
                                     String clientIp) {
        credentialDao.updateVerifyResult(id, entity.getIdentityArn(), now, 0, message);
        auditLogService.log(clientKey, "VERIFY", RESOURCE_CREDENTIAL, String.valueOf(id),
                "ok=false code=" + errorCode, clientIp);
    }

    public void reset(Long id, String clientKey, String clientIp) {
        CloudCredential entity = requireEntity(id);
        clientRegistry.evict(id);
        auditLogService.log(clientKey, "RESET", RESOURCE_CREDENTIAL, String.valueOf(id),
                "evicted cached clients name=" + entity.getName(), clientIp);
    }

    public AssumeRoleTemplateVO assumeRoleTemplate(Long id, String clientKey, String clientIp) {
        CloudCredential entity = requireEntity(id);
        AssumeRoleTemplateVO template = assumeRoleTemplateService.generate(entity);
        auditLogService.log(clientKey, "VIEW", RESOURCE_CREDENTIAL, String.valueOf(id),
                "assume-role-template role=" + CredentialMasker.maskArn(entity.getRoleArn()), clientIp);
        return template;
    }

    public PageResult<CredentialVO> page(String providerCode,
                                         String authType,
                                         int page,
                                         int size,
                                         String clientKey,
                                         String clientIp) {
        int safePage = Math.min(MAX_PAGE, Math.max(1, page));
        int safeSize = Math.min(200, Math.max(1, size));
        // 偏移量用 long 计算，避免 (page-1)*size 溢出成负数导致 LIMIT 语法错误
        long offsetValue = (long) (safePage - 1) * safeSize;
        int offset = (int) Math.min(offsetValue, Integer.MAX_VALUE);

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

    /**
     * 凭证删除与审计行写入必须是同一个工作单元：审计写失败时删除一并回滚
     */
    @Transactional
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
     * 唯一允许解密凭证的入口：仅供内部服务发起云 API 调用前构造内存态 DTO（执行 STS_TOKEN 已过期守卫）
     */
    public com.sohu.cache.cloud.provider.model.CloudCredential loadDto(Long id) {
        return loadDtoInternal(id, false);
    }

    /**
     * 创建类写操作专用入口：额外拒绝临近过期（剩余不足 tokenExpiryWarnMinutes）的 STS_TOKEN
     */
    public com.sohu.cache.cloud.provider.model.CloudCredential loadDtoForWrite(Long id) {
        return loadDtoInternal(id, true);
    }

    private com.sohu.cache.cloud.provider.model.CloudCredential loadDtoInternal(Long id, boolean checkExpiringSoon) {
        CloudCredential entity = requireEntity(id);
        if (entity.getStatus() != null && entity.getStatus() == 0) {
            throw new CpaException(ErrorCode.CONFLICT, "凭证已停用: " + entity.getName());
        }
        CredentialAuthType authType = CredentialAuthType.valueOf(entity.getAuthType());
        if (authType == CredentialAuthType.STS_TOKEN) {
            Instant now = clock.instant();
            Date exp = entity.getTokenExpiration();
            if (exp == null || !exp.toInstant().isAfter(now)) {
                throw new CpaException(ErrorCode.CREDENTIAL_EXPIRED,
                        "STS 临时凭证已过期，请通过 PUT /v1/credentials/" + id + " 刷新令牌");
            }
            int warnMinutes = Math.max(1, properties.getCredential().getTokenExpiryWarnMinutes());
            if (checkExpiringSoon && !exp.toInstant().isAfter(now.plusSeconds(warnMinutes * 60L))) {
                throw new CpaException(ErrorCode.CREDENTIAL_EXPIRING,
                        "STS 临时凭证即将过期（剩余不足 " + warnMinutes + " 分钟），请刷新令牌后再创建资源");
            }
        }

        com.sohu.cache.cloud.provider.model.CloudCredential dto = new com.sohu.cache.cloud.provider.model.CloudCredential();
        dto.setId(entity.getId());
        dto.setProviderCode(entity.getProviderCode());
        dto.setAuthType(authType);
        if (!isBlank(entity.getAccessKeyId())) {
            dto.setAccessKeyId(cipher.decrypt(entity.getAccessKeyId()));
        }
        if (!isBlank(entity.getAccessKeySecret())) {
            dto.setAccessKeySecret(cipher.decrypt(entity.getAccessKeySecret()));
        }
        if (!isBlank(entity.getSecurityToken())) {
            dto.setSecurityToken(cipher.decrypt(entity.getSecurityToken()));
        }
        dto.setTokenExpiration(entity.getTokenExpiration());
        dto.setRoleArn(entity.getRoleArn());
        dto.setRoleSessionName(entity.getRoleSessionName());
        dto.setExternalId(entity.getExternalId());
        dto.setRoleSessionDurationSeconds(entity.getRoleSessionDurationSeconds());
        dto.setSessionPolicyJson(entity.getSessionPolicyJson());
        dto.setBaseFromRuntime("RUNTIME".equalsIgnoreCase(entity.getBaseSource()));
        if (!isBlank(entity.getExtraJson())) {
            dto.setExtra(parseExtraJson(entity.getExtraJson()));
        }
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

    private ResolvedCredential resolveAndValidateForCreate(CreateCredentialRequest req, CloudProvider provider) {
        return validateAndBuild(provider, req.getAuthType(), req.getBaseSource(),
                trimToNull(req.getAccessKeyId()), trimToNull(req.getAccessKeySecret()),
                trimToNull(req.getSecurityToken()), req.getTokenExpiration(),
                trimToNull(req.getRoleArn()), trimToNull(req.getRoleSessionName()),
                trimToNull(req.getExternalId()), req.getRoleSessionDurationSeconds(),
                trimToNull(req.getSessionPolicy()), trimToNull(req.getExtraJson()), true);
    }

    private ResolvedCredential validateAndBuild(CloudProvider provider,
                                                CredentialAuthType authType,
                                                String rawBaseSource,
                                                String ak,
                                                String sk,
                                                String stsToken,
                                                Date tokenExpiration,
                                                String roleArn,
                                                String roleSessionName,
                                                String externalId,
                                                Integer durationSeconds,
                                                String sessionPolicy,
                                                String extraJson,
                                                boolean generateExternalIdIfAbsent) {
        if (provider.supportedAuthTypes() == null || !provider.supportedAuthTypes().contains(authType)) {
            throw new CpaException(ErrorCode.INVALID_PARAM,
                    "云厂商 " + provider.code() + " 不支持认证类型 " + authType);
        }

        boolean isGcp = "gcp".equalsIgnoreCase(provider.code());
        Map<String, Object> extraMap = isBlank(extraJson) ? null : parseExtraJson(extraJson);

        com.sohu.cache.cloud.provider.model.CloudCredential dto = new com.sohu.cache.cloud.provider.model.CloudCredential();
        dto.setProviderCode(provider.code());
        dto.setAuthType(authType);

        String baseSource;
        String discriminator;
        String generatedExternalId = null;

        if (authType == CredentialAuthType.AK_SK) {
            String resolvedAk = ak;
            if (isGcp && !isBlank(sk)) {
                JsonNode sa = parseGcpServiceAccountJson(sk);
                if (isBlank(resolvedAk)) {
                    resolvedAk = trimToNull(sa.path("client_email").asText(null));
                }
                extraMap = ensureGcpProjectId(extraMap, trimToNull(sa.path("project_id").asText(null)));
            }
            if (isBlank(resolvedAk) || isBlank(sk)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AK_SK 凭证必须填写 accessKeyId 和 accessKeySecret");
            }
            if (!isBlank(stsToken) || tokenExpiration != null || !isBlank(roleArn) || !isBlank(externalId)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AK_SK 凭证不允许携带 securityToken/tokenExpiration/roleArn/externalId");
            }
            baseSource = "STORED";
            discriminator = resolvedAk;
            dto.setAccessKeyId(resolvedAk);
            dto.setAccessKeySecret(sk);
        } else if (authType == CredentialAuthType.STS_TOKEN) {
            String gcpProjectId = null;
            if (isGcp) {
                if (isBlank(stsToken) || tokenExpiration == null) {
                    throw new CpaException(ErrorCode.INVALID_PARAM,
                            "GCP STS_TOKEN (OAuth2) 凭证必须填写 securityToken 和 tokenExpiration");
                }
                gcpProjectId = extractProjectId(extraMap);
                if (isBlank(gcpProjectId)) {
                    throw new CpaException(ErrorCode.INVALID_PARAM,
                            "GCP STS_TOKEN 凭证必须在 extraJson 中提供 projectId");
                }
            } else if (isBlank(ak) || isBlank(sk) || isBlank(stsToken) || tokenExpiration == null) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "STS_TOKEN 凭证必须填写 accessKeyId、accessKeySecret、securityToken 和 tokenExpiration");
            }
            if (!tokenExpiration.toInstant().isAfter(clock.instant())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "STS_TOKEN 的 tokenExpiration 必须晚于当前时间");
            }
            if (!isBlank(roleArn)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "STS_TOKEN 凭证不允许携带 roleArn");
            }
            baseSource = "STORED";
            discriminator = !isBlank(ak) ? ak : gcpOauth2Discriminator(gcpProjectId, extraMap, stsToken);
            dto.setAccessKeyId(ak);
            dto.setAccessKeySecret(sk);
            dto.setSecurityToken(stsToken);
            dto.setTokenExpiration(tokenExpiration);
        } else if (authType == CredentialAuthType.ASSUME_ROLE) {
            if (!isBlank(stsToken) || tokenExpiration != null) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "ASSUME_ROLE 凭证不允许携带 securityToken 或 tokenExpiration");
            }
            if (isBlank(roleArn)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "ASSUME_ROLE 凭证必须填写 roleArn");
            }
            validateRoleArnFormat(provider.code(), roleArn);

            baseSource = isBlank(rawBaseSource) ? "STORED" : rawBaseSource.trim().toUpperCase();
            if (!"STORED".equals(baseSource) && !"RUNTIME".equals(baseSource)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "baseSource 仅支持 STORED 或 RUNTIME");
            }
            if ("RUNTIME".equals(baseSource) && "aliyun".equalsIgnoreCase(provider.code())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云 ASSUME_ROLE 暂不支持 baseSource=RUNTIME，请使用 baseSource=STORED");
            }
            if ("STORED".equals(baseSource)) {
                String resolvedAk = ak;
                if (isGcp && !isBlank(sk)) {
                    JsonNode sa = parseGcpServiceAccountJson(sk);
                    if (isBlank(resolvedAk)) {
                        resolvedAk = trimToNull(sa.path("client_email").asText(null));
                    }
                    extraMap = ensureGcpProjectId(extraMap, trimToNull(sa.path("project_id").asText(null)));
                }
                if (isBlank(resolvedAk) || isBlank(sk)) {
                    throw new CpaException(ErrorCode.INVALID_PARAM, "baseSource=STORED 时必须填写基础 accessKeyId 和 accessKeySecret");
                }
                dto.setAccessKeyId(resolvedAk);
                dto.setAccessKeySecret(sk);
            } else {
                if (!isBlank(ak) || !isBlank(sk)) {
                    throw new CpaException(ErrorCode.INVALID_PARAM, "baseSource=RUNTIME 时不允许传入 accessKeyId 或 accessKeySecret");
                }
            }

            String resolvedExternalId = externalId;
            if (isBlank(resolvedExternalId) && generateExternalIdIfAbsent) {
                resolvedExternalId = generateRandomExternalId();
                generatedExternalId = resolvedExternalId;
            }
            String resolvedSessionName = isBlank(roleSessionName) ? DEFAULT_ROLE_SESSION_NAME : roleSessionName;
            int resolvedDuration = durationSeconds != null
                    ? durationSeconds
                    : properties.getCredential().getDefaultRoleDurationSeconds();
            if (resolvedDuration < MIN_ROLE_DURATION_SECONDS || resolvedDuration > MAX_ROLE_DURATION_SECONDS) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "roleSessionDurationSeconds 必须在 " + MIN_ROLE_DURATION_SECONDS + " 至 " + MAX_ROLE_DURATION_SECONDS + " 秒之间");
            }
            if (!isBlank(sessionPolicy)) {
                validateSessionPolicyJson(sessionPolicy);
            }

            discriminator = roleArn;
            dto.setRoleArn(roleArn);
            dto.setRoleSessionName(resolvedSessionName);
            dto.setExternalId(resolvedExternalId);
            dto.setRoleSessionDurationSeconds(resolvedDuration);
            dto.setSessionPolicyJson(sessionPolicy);
            dto.setBaseFromRuntime("RUNTIME".equals(baseSource));
        } else if (authType == CredentialAuthType.RUNTIME_IDENTITY) {
            if (!isBlank(ak) || !isBlank(sk) || !isBlank(stsToken) || tokenExpiration != null
                    || !isBlank(roleArn) || !isBlank(externalId) || !isBlank(roleSessionName)
                    || durationSeconds != null || !isBlank(sessionPolicy)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "RUNTIME_IDENTITY 凭证不允许传入任何密钥或角色字段");
            }
            baseSource = "RUNTIME";
            String projectId = isGcp ? extractProjectId(extraMap) : null;
            discriminator = isBlank(projectId) ? "runtime" : ("runtime:" + projectId);
            dto.setBaseFromRuntime(true);
        } else {
            throw new CpaException(ErrorCode.INVALID_PARAM, "不支持的认证类型: " + authType);
        }

        String persistedExtraJson = extraJson;
        if (extraMap != null && !extraMap.isEmpty()) {
            dto.setExtra(extraMap);
            persistedExtraJson = serializeExtraJson(extraMap);
        }
        return new ResolvedCredential(authType, baseSource, discriminator, generatedExternalId, persistedExtraJson, dto);
    }

    private void validateRoleArnFormat(String providerCode, String roleArn) {
        if ("aws".equalsIgnoreCase(providerCode)) {
            if (!AWS_ROLE_ARN_PATTERN.matcher(roleArn).matches()) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "AWS roleArn 格式无效，示例: arn:aws:iam::123456789012:role/cachecloud-provider");
            }
        } else if ("aliyun".equalsIgnoreCase(providerCode)) {
            if (!ALIYUN_ROLE_ARN_PATTERN.matcher(roleArn).matches()) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "阿里云 roleArn 格式无效，示例: acs:ram::1234567890123456:role/cachecloud-provider");
            }
        } else if ("gcp".equalsIgnoreCase(providerCode)) {
            if (!GCP_SA_EMAIL_PATTERN.matcher(roleArn).matches()) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "GCP 目标服务账号邮箱格式无效，示例: cachecloud-adaptor@my-project.iam.gserviceaccount.com");
            }
        } else {
            boolean matchesAny = AWS_ROLE_ARN_PATTERN.matcher(roleArn).matches()
                    || ALIYUN_ROLE_ARN_PATTERN.matcher(roleArn).matches()
                    || GCP_SA_EMAIL_PATTERN.matcher(roleArn).matches()
                    || MOCK_ROLE_ARN_PATTERN.matcher(roleArn).matches();
            if (!matchesAny) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "roleArn 格式无效: " + roleArn);
            }
        }
    }

    private JsonNode parseGcpServiceAccountJson(String rawJson) {
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            if (root == null || !root.isObject() || !"service_account".equals(root.path("type").asText())) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "GCP accessKeySecret 必须是合法的 Service Account JSON（包含 type=service_account、client_email 与 private_key）");
            }
            if (isBlank(root.path("client_email").asText(null)) || isBlank(root.path("private_key").asText(null))) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "GCP Service Account JSON 缺少 client_email 或 private_key 字段");
            }
            return root;
        } catch (CpaException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP Service Account JSON 解析失败");
        }
    }

    private Map<String, Object> parseExtraJson(String raw) {
        try {
            Map<String, Object> parsed = objectMapper.readValue(raw, new TypeReference<LinkedHashMap<String, Object>>() {});
            return parsed == null ? new LinkedHashMap<String, Object>() : parsed;
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "extraJson 必须是合法的 JSON 对象");
        }
    }

    private String serializeExtraJson(Map<String, Object> extra) {
        try {
            return objectMapper.writeValueAsString(extra);
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INTERNAL_ERROR, "序列化凭证 extraJson 失败");
        }
    }

    private static Map<String, Object> ensureGcpProjectId(Map<String, Object> extraMap, String saProjectId) {
        if (isBlank(saProjectId)) {
            return extraMap;
        }
        Map<String, Object> map = extraMap == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<String, Object>(extraMap);
        if (isBlank(extractProjectId(map))) {
            map.put("projectId", saProjectId);
        }
        return map;
    }

    private static String extractProjectId(Map<String, Object> extraMap) {
        if (extraMap == null || extraMap.isEmpty()) {
            return null;
        }
        Object v = extraMap.get("projectId");
        if (v == null) {
            v = extraMap.get("project_id");
        }
        return v == null ? null : trimToNull(String.valueOf(v));
    }

    /**
     * GCP OAuth2 凭证的指纹判别式必须落在“主体”维度：同一 project 下的两个 service account 是两个身份。
     * 主体取值优先级：extraJson 的 sub/subject -> JWT 令牌的 sub 声明 -> 令牌摘要（同一令牌视为同一身份）
     */
    private String gcpOauth2Discriminator(String projectId, Map<String, Object> extraMap, String stsToken) {
        String subject = extractOauth2Subject(extraMap);
        if (isBlank(subject)) {
            subject = extractJwtSubject(stsToken);
        }
        if (!isBlank(subject)) {
            return "oauth2:" + projectId + ":" + subject;
        }
        return "oauth2:" + projectId + ":tok:" + sha256Hex(stsToken);
    }

    private static String extractOauth2Subject(Map<String, Object> extraMap) {
        if (extraMap == null || extraMap.isEmpty()) {
            return null;
        }
        Object value = extraMap.get("sub");
        if (value == null) {
            value = extraMap.get("subject");
        }
        return value == null ? null : trimToNull(String.valueOf(value));
    }

    private String extractJwtSubject(String token) {
        if (isBlank(token)) {
            return null;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode node = objectMapper.readTree(new String(payload, StandardCharsets.UTF_8));
            return trimToNull(node.path("sub").asText(null));
        } catch (Exception ex) {
            return null;
        }
    }

    private static String sha256Hex(String raw) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (GeneralSecurityException ex) {
            throw new CpaException(ErrorCode.INTERNAL_ERROR, "计算 OAuth2 主体摘要失败", ex);
        }
    }

    private void validateSessionPolicyJson(String sessionPolicy) {
        try {
            if (!objectMapper.readTree(sessionPolicy).isObject()) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "sessionPolicy 必须是合法的 JSON 对象");
            }
        } catch (CpaException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "sessionPolicy JSON 解析失败: " + ex.getMessage());
        }
    }

    private String generateRandomExternalId() {
        StringBuilder sb = new StringBuilder(EXTERNAL_ID_LENGTH);
        for (int i = 0; i < EXTERNAL_ID_LENGTH; i++) {
            sb.append(EXTERNAL_ID_ALPHABET.charAt(secureRandom.nextInt(EXTERNAL_ID_ALPHABET.length())));
        }
        return sb.toString();
    }

    private CredentialVO toMaskedVo(CloudCredential entity) {
        CredentialVO vo = new CredentialVO();
        vo.setId(entity.getId());
        vo.setName(entity.getName());
        vo.setProviderCode(entity.getProviderCode());
        vo.setAuthType(entity.getAuthType());
        vo.setBaseSource(entity.getBaseSource());
        if (!isBlank(entity.getAccessKeyId())) {
            String plainAk = cipher.decrypt(entity.getAccessKeyId());
            vo.setAccessKeyIdMasked(CredentialMasker.maskAccessKey(plainAk));
        }
        vo.setRoleArnMasked(CredentialMasker.maskArn(entity.getRoleArn()));
        vo.setExternalIdMasked(CredentialMasker.maskExternalId(entity.getExternalId()));
        vo.setRoleSessionName(entity.getRoleSessionName());
        vo.setRoleSessionDurationSeconds(entity.getRoleSessionDurationSeconds());
        vo.setTokenExpiration(entity.getTokenExpiration());
        vo.setExpiresSoon(isExpiringSoon(entity));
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

    private boolean isExpiringSoon(CloudCredential entity) {
        if (!CredentialAuthType.STS_TOKEN.name().equals(entity.getAuthType()) || entity.getTokenExpiration() == null) {
            return false;
        }
        int warnMinutes = Math.max(1, properties.getCredential().getTokenExpiryWarnMinutes());
        Instant threshold = clock.instant().plusSeconds(warnMinutes * 60L);
        return !entity.getTokenExpiration().toInstant().isAfter(threshold);
    }

    private String buildMaskedAuditDetail(CloudCredential entity,
                                          com.sohu.cache.cloud.provider.model.CloudCredential plainDto) {
        StringBuilder sb = new StringBuilder();
        sb.append("name=").append(entity.getName())
                .append(" provider=").append(entity.getProviderCode())
                .append(" authType=").append(entity.getAuthType());
        if (!isBlank(plainDto.getAccessKeyId())) {
            sb.append(" ak=").append(CredentialMasker.maskAccessKey(plainDto.getAccessKeyId()));
        }
        if (!isBlank(plainDto.getRoleArn())) {
            sb.append(" role=").append(CredentialMasker.maskArn(plainDto.getRoleArn()));
        }
        return sb.toString();
    }

    private static String truncateMessage(String msg) {
        if (msg == null) {
            return null;
        }
        return msg.length() <= 512 ? msg : msg.substring(0, 512);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static final class ResolvedCredential {
        private final CredentialAuthType authType;
        private final String baseSource;
        private final String discriminator;
        private final String generatedExternalId;
        private final String extraJson;
        private final com.sohu.cache.cloud.provider.model.CloudCredential plainDto;

        private ResolvedCredential(CredentialAuthType authType,
                                   String baseSource,
                                   String discriminator,
                                   String generatedExternalId,
                                   String extraJson,
                                   com.sohu.cache.cloud.provider.model.CloudCredential plainDto) {
            this.authType = authType;
            this.baseSource = baseSource;
            this.discriminator = discriminator;
            this.generatedExternalId = generatedExternalId;
            this.extraJson = extraJson;
            this.plainDto = plainDto;
        }
    }
}
