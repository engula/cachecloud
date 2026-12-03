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
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 按凭证 ID、密钥哈希与作用域（如区域）缓存 SDK 客户端或凭证提供者。
 * 同一凭证密钥下的多区域客户端可共存；凭证密钥轮换（secretKeyHash 变化）或显式驱逐/停机时自动关闭旧的 AutoCloseable 资源。
 */
@Component
public class CredentialClientRegistry {

    private static final Logger log = LoggerFactory.getLogger(CredentialClientRegistry.class);

    private final Map<Long, CredentialSlot> slots = new ConcurrentHashMap<Long, CredentialSlot>();
    private final List<Consumer<Long>> evictionListeners = new CopyOnWriteArrayList<Consumer<Long>>();

    public void addEvictionListener(Consumer<Long> listener) {
        if (listener != null) {
            evictionListeners.add(listener);
        }
    }

    public static String cacheKeyOf(CloudCredential credential) {
        String extraStr = "";
        if (credential.getExtra() != null && !credential.getExtra().isEmpty()) {
            extraStr = new TreeMap<String, Object>(credential.getExtra()).toString();
        }
        String raw = safe(credential.getAuthType())
                + "|" + safe(credential.getAccessKeyId())
                + "|" + safe(credential.getAccessKeySecret())
                + "|" + safe(credential.getSecurityToken())
                + "|" + safe(credential.getRoleArn())
                + "|" + safe(credential.getRoleSessionName())
                + "|" + safe(credential.getExternalId())
                + "|" + safe(credential.getRoleSessionDurationSeconds())
                + "|" + safe(credential.getSessionPolicyJson())
                + "|" + credential.isBaseFromRuntime()
                + "|" + extraStr;
        return HmacSigner.sha256Hex(raw.getBytes(StandardCharsets.UTF_8));
    }

    public <T> T get(Long credentialId, String cacheKey, Class<T> type, Supplier<T> loader) {
        return get(credentialId, cacheKey, "", type, loader);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(Long credentialId, String secretKeyHash, String scopeKey, Class<T> type, Supplier<T> loader) {
        if (credentialId == null || secretKeyHash == null || type == null || loader == null) {
            throw new IllegalArgumentException("credentialId、secretKeyHash、type 与 loader 均不能为空");
        }
        String safeScope = scopeKey == null ? "" : scopeKey;
        ScopedType scopedType = new ScopedType(safeScope, type);

        CredentialSlot slot = slots.computeIfAbsent(credentialId, id -> new CredentialSlot(secretKeyHash));
        List<AutoCloseable> toClose = new ArrayList<AutoCloseable>();
        T instance;
        synchronized (slot) {
            if (!secretKeyHash.equals(slot.secretKeyHash)) {
                collectCloseables(slot, toClose);
                slot.instances.clear();
                slot.secretKeyHash = secretKeyHash;
            }
            Object existing = slot.instances.get(scopedType);
            if (existing == null) {
                existing = loader.get();
                slot.instances.put(scopedType, existing);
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
        if (slot != null) {
            List<AutoCloseable> toClose = new ArrayList<AutoCloseable>();
            synchronized (slot) {
                collectCloseables(slot, toClose);
                slot.instances.clear();
            }
            closeQuietly(toClose);
        }
        for (Consumer<Long> listener : evictionListeners) {
            try {
                listener.accept(credentialId);
            } catch (Exception ex) {
                log.warn("触发凭证驱逐回调失败: credentialId={}, reason={}", credentialId, ex.getMessage());
            }
        }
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
        private String secretKeyHash;
        private final Map<ScopedType, Object> instances = new ConcurrentHashMap<ScopedType, Object>();

        private CredentialSlot(String secretKeyHash) {
            this.secretKeyHash = secretKeyHash;
        }
    }

    private static final class ScopedType {
        private final String scope;
        private final Class<?> type;

        private ScopedType(String scope, Class<?> type) {
            this.scope = scope;
            this.type = type;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ScopedType)) {
                return false;
            }
            ScopedType that = (ScopedType) o;
            return Objects.equals(scope, that.scope) && Objects.equals(type, that.type);
        }

        @Override
        public int hashCode() {
            return Objects.hash(scope, type);
        }
    }
}
