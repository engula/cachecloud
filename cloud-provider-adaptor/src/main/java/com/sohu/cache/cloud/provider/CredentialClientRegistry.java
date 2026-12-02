package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.security.HmacSigner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 按凭证 ID 与密钥哈希缓存 SDK 客户端或凭证提供者，支持轮换自动失效、显式驱逐与停机关闭资源
 */
@Component
public class CredentialClientRegistry {

    private static final Logger log = LoggerFactory.getLogger(CredentialClientRegistry.class);

    private final Map<Long, CredentialSlot> slots = new ConcurrentHashMap<Long, CredentialSlot>();

    public static String cacheKeyOf(CloudCredential credential) {
        String raw = safe(credential.getAuthType())
                + "|" + safe(credential.getAccessKeyId())
                + "|" + safe(credential.getAccessKeySecret())
                + "|" + safe(credential.getSecurityToken())
                + "|" + safe(credential.getRoleArn())
                + "|" + safe(credential.getRoleSessionName())
                + "|" + safe(credential.getExternalId())
                + "|" + safe(credential.getRoleSessionDurationSeconds())
                + "|" + safe(credential.getSessionPolicyJson())
                + "|" + credential.isBaseFromRuntime();
        return HmacSigner.sha256Hex(raw.getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    public <T> T get(Long credentialId, String cacheKey, Class<T> type, Supplier<T> loader) {
        CredentialSlot slot = slots.computeIfAbsent(credentialId, id -> new CredentialSlot(cacheKey));
        List<AutoCloseable> toClose = new ArrayList<AutoCloseable>();
        T instance;
        synchronized (slot) {
            if (!cacheKey.equals(slot.cacheKey)) {
                collectCloseables(slot, toClose);
                slot.instances.clear();
                slot.cacheKey = cacheKey;
            }
            Object existing = slot.instances.get(type);
            if (existing == null) {
                existing = loader.get();
                slot.instances.put(type, existing);
            }
            instance = (T) existing;
        }
        closeQuietly(toClose);
        return instance;
    }

    public void evict(Long credentialId) {
        if (credentialId == null) {
            return;
        }
        CredentialSlot slot = slots.remove(credentialId);
        if (slot == null) {
            return;
        }
        List<AutoCloseable> toClose = new ArrayList<AutoCloseable>();
        synchronized (slot) {
            collectCloseables(slot, toClose);
            slot.instances.clear();
        }
        closeQuietly(toClose);
    }

    @PreDestroy
    public void evictAll() {
        List<Long> ids = new ArrayList<Long>(slots.keySet());
        for (Long id : ids) {
            evict(id);
        }
    }

    private void collectCloseables(CredentialSlot slot, List<AutoCloseable> out) {
        for (Object obj : slot.instances.values()) {
            if (obj instanceof AutoCloseable) {
                out.add((AutoCloseable) obj);
            }
        }
    }

    private void closeQuietly(List<AutoCloseable> closeables) {
        for (AutoCloseable closeable : closeables) {
            try {
                closeable.close();
            } catch (Exception ex) {
                log.warn("关闭已驱逐的 SDK 客户端资源失败: {}", ex.getMessage());
            }
        }
    }

    private static String safe(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static final class CredentialSlot {
        private String cacheKey;
        private final Map<Class<?>, Object> instances = new ConcurrentHashMap<Class<?>, Object>();

        private CredentialSlot(String cacheKey) {
            this.cacheKey = cacheKey;
        }
    }
}
