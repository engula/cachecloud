package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.docker.DockerCloudProvider;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSH 密钥对幂等导入服务：按 (credentialId, regionId, keyPairName, 公钥指纹) 缓存；日志严禁输出公钥明文，仅记录指纹
 */
@Service
public class SshKeyPairService {

    private static final Logger log = LoggerFactory.getLogger(SshKeyPairService.class);

    private final CloudProviderRegistry providerRegistry;
    private final CpaProperties properties;
    private final ConcurrentHashMap<String, SshKeyPairRef> cache = new ConcurrentHashMap<String, SshKeyPairRef>();

    public SshKeyPairService(CloudProviderRegistry providerRegistry, CpaProperties properties) {
        this.providerRegistry = providerRegistry;
        this.properties = properties;
    }

    public SshKeyPairRef ensure(CloudCredential credential, String regionId) {
        CpaProperties.Bootstrap bootstrap = properties.getBootstrap();
        if (!bootstrap.isImportKeyPair()) {
            return null;
        }
        if (DockerCloudProvider.CODE.equalsIgnoreCase(credential.getProviderCode())) {
            return new SshKeyPairRef("local-docker", "local-docker", false);
        }
        String publicKey = bootstrap.getSshPublicKey();
        if (publicKey == null || publicKey.trim().isEmpty()) {
            return null;
        }
        String trimmedKey = publicKey.trim();
        String keyPairName = (bootstrap.getKeyPairName() == null || bootstrap.getKeyPairName().trim().isEmpty())
                ? "cachecloud-web"
                : bootstrap.getKeyPairName().trim();
        String fp = publicKeyFingerprint(trimmedKey);
        String cacheKey = credential.getId() + "|" + regionId + "|" + keyPairName + "|" + fp;

        SshKeyPairRef cached = cache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        CloudProvider provider = providerRegistry.get(credential.getProviderCode());
        SshKeyPairRef ref = provider.ensureSshKeyPair(credential, regionId, keyPairName, trimmedKey);
        if (ref != null) {
            cache.put(cacheKey, ref);
            log.info("已就绪云厂商 SSH 密钥对: provider={}, region={}, keyPairName={}, fingerprint={}, imported={}",
                    credential.getProviderCode(), regionId, ref.getName(),
                    ref.getFingerprint() != null ? ref.getFingerprint() : fp, ref.isImported());
        }
        return ref;
    }

    public void evict(Long credentialId) {
        if (credentialId == null) {
            return;
        }
        String prefix = credentialId + "|";
        Iterator<Map.Entry<String, SshKeyPairRef>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getKey().startsWith(prefix)) {
                it.remove();
            }
        }
    }

    public static String publicKeyFingerprint(String publicKeyBody) {
        if (publicKeyBody == null) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(publicKeyBody.trim().getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("缺少 SHA-256 算法实现", ex);
        }
    }
}
