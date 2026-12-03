package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * 通用 cloud-init user-data 生成器（§3.17）：
 * 为阿里云 ECS 与 AWS EC2 新建实例生成 #cloud-config（创建 cachecloud-open 用户、SSH 认证配置、内核参数与目录权限），
 * 供云厂商 RunInstances 以 Base64 注入；绝不记录任何明文密码日志。
 */
public final class CloudInitUserData {

    private CloudInitUserData() {
    }

    public static String renderBase64(CpaProperties.Bootstrap bootstrap) {
        String yaml = renderYaml(bootstrap);
        return Base64.getEncoder().encodeToString(yaml.getBytes(StandardCharsets.UTF_8));
    }

    public static String renderYaml(CpaProperties.Bootstrap bootstrap) {
        if (bootstrap == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "缺少 bootstrap 配置，无法生成 cloud-init user-data");
        }
        String user = isBlank(bootstrap.getSshUser()) ? "cachecloud-open" : bootstrap.getSshUser().trim();
        validateSafeIdentifier(user, "sshUser");
        int uid = bootstrap.getSshUid() > 0 ? bootstrap.getSshUid() : 400;
        // SSH 模式只由运维配置 cpa.bootstrap.ssh-mode 决定，请求不可覆盖
        String mode = bootstrap.getSshMode();
        boolean passwordMode = "password".equalsIgnoreCase(mode == null ? null : mode.trim());
        boolean keypairMode = "keypair".equalsIgnoreCase(mode == null ? null : mode.trim());
        if (!passwordMode && !keypairMode) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "不支持的 sshMode: " + mode + "（仅支持 password 或 keypair）");
        }

        List<String> publicKeys = splitPublicKeys(bootstrap.getSshPublicKey());
        String password = bootstrap.getSshPassword();
        if (passwordMode) {
            if (isBlank(password)) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "password 模式下缺少 cpa.bootstrap.ssh-password");
            }
            if (password.indexOf('\n') >= 0 || password.indexOf('\r') >= 0) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "cpa.bootstrap.ssh-password 不能包含换行符");
            }
        }
        if (keypairMode && publicKeys.isEmpty()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "keypair 模式下缺少 cpa.bootstrap.ssh-public-key");
        }

        StringBuilder sb = new StringBuilder(1024);
        sb.append("#cloud-config\n");
        sb.append("groups:\n");
        sb.append("  - ").append(user).append("\n");
        sb.append("users:\n");
        sb.append("  - default\n");
        sb.append("  - name: ").append(user).append("\n");
        sb.append("    uid: ").append(uid).append("\n");
        sb.append("    primary_group: ").append(user).append("\n");
        sb.append("    shell: /bin/bash\n");
        sb.append("    sudo: ALL=(ALL) NOPASSWD:ALL\n");
        if (passwordMode) {
            sb.append("    lock_passwd: false\n");
        }
        if (!publicKeys.isEmpty()) {
            sb.append("    ssh_authorized_keys:\n");
            for (String key : publicKeys) {
                sb.append("      - ").append(yamlQuote(key)).append("\n");
            }
        }

        if (passwordMode) {
            sb.append("ssh_pwauth: true\n");
            sb.append("chpasswd:\n");
            sb.append("  expire: false\n");
            sb.append("  list: |\n");
            sb.append("    ").append(user).append(":").append(password).append("\n");
            sb.append("write_files:\n");
            sb.append("  - path: /etc/ssh/sshd_config.d/99-cachecloud.conf\n");
            sb.append("    permissions: '0644'\n");
            sb.append("    content: |\n");
            sb.append("      PasswordAuthentication yes\n");
        }

        sb.append("runcmd:\n");
        if (passwordMode) {
            sb.append("  - [bash, -c, \"sed -i 's/^#*PasswordAuthentication.*/PasswordAuthentication yes/' /etc/ssh/sshd_config; systemctl restart sshd || systemctl restart ssh || service sshd restart || service ssh restart\"]\n");
        }
        sb.append("  - [bash, -c, \"sysctl -w vm.overcommit_memory=1 && echo 'vm.overcommit_memory = 1' > /etc/sysctl.d/99-cachecloud.conf\"]\n");
        sb.append("  - [bash, -c, \"echo never > /sys/kernel/mm/transparent_hugepage/enabled 2>/dev/null || true; echo never > /sys/kernel/mm/transparent_hugepage/defrag 2>/dev/null || true\"]\n");
        sb.append("  - [bash, -c, \"mkdir -p /opt/cachecloud/conf /opt/cachecloud/data /opt/cachecloud/logs /tmp/cachecloud /data/redis && chown -R ")
                .append(user).append(":").append(user)
                .append(" /opt/cachecloud /tmp/cachecloud /data/redis\"]\n");
        return sb.toString();
    }

    private static void validateSafeIdentifier(String value, String field) {
        if (!value.matches("^[a-z_][a-z0-9_-]{0,31}$")) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "非法配置项 " + field + ": " + value);
        }
    }

    /**
     * 拆分 authorized_keys 内容：每个非空、非注释行都是一条独立公钥
     */
    private static List<String> splitPublicKeys(String raw) {
        List<String> keys = new ArrayList<String>();
        if (isBlank(raw)) {
            return keys;
        }
        for (String line : raw.split("\\r\\n|\\r|\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            keys.add(trimmed);
        }
        return keys;
    }

    private static String yamlQuote(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
