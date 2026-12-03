package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.provider.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

/**
 * 本地 Docker 桥接网络静态 IPv4 分配器：从 ip-start 向上寻找最低未占用地址，永不分配网络号、网关(.1)或广播地址
 */
public final class IpAllocator {

    private static final Logger log = LoggerFactory.getLogger(IpAllocator.class);

    private IpAllocator() {
    }

    public static String allocate(String subnetCidr, String ipStart, Set<String> usedIps) {
        if (subnetCidr == null || !subnetCidr.contains("/")) {
            throw new IllegalArgumentException("非法的子网 CIDR: " + subnetCidr);
        }
        String[] parts = subnetCidr.trim().split("/");
        if (parts.length != 2) {
            throw new IllegalArgumentException("非法的子网 CIDR: " + subnetCidr);
        }
        long networkIp = ipv4ToLong(parts[0]);
        int prefix = Integer.parseInt(parts[1]);
        if (prefix < 8 || prefix > 30) {
            throw new IllegalArgumentException("不支持的子网掩码位数: " + prefix);
        }
        long mask = (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long network = networkIp & mask;
        long broadcast = network | (~mask & 0xFFFFFFFFL);
        long gateway = network + 1L;
        long firstHost = network + 2L;
        long lastHost = broadcast - 1L;

        long start = firstHost;
        if (ipStart != null && !ipStart.trim().isEmpty()) {
            long parsedStart = ipv4ToLong(ipStart.trim());
            if ((parsedStart & mask) == network) {
                if (parsedStart > lastHost) {
                    // ip-start 落在子网内但已越过最后一个可用主机：不能因此误报 IP 耗尽
                    log.warn("配置的 ip-start={} 超出子网 {} 的可用主机范围(最后一个可用地址={})，回退到第一个可用地址",
                            ipStart.trim(), subnetCidr.trim(), longToIpv4(lastHost));
                    start = firstHost;
                } else {
                    start = Math.max(firstHost, parsedStart);
                }
            } else {
                // 当宿主机覆盖了实际子网时，保留原 ipStart 的主机偏移量（如 .11）
                long hostOffset = parsedStart & (~mask & 0xFFFFFFFFL);
                long adapted = network | hostOffset;
                start = (adapted >= firstHost && adapted <= lastHost) ? adapted : firstHost;
            }
        }

        for (long candidate = start; candidate <= lastHost; candidate++) {
            if (candidate == network || candidate == gateway || candidate == broadcast) {
                continue;
            }
            String ip = longToIpv4(candidate);
            if (usedIps == null || !usedIps.contains(ip)) {
                return ip;
            }
        }
        throw new ProviderException("docker", "IpExhausted", "本地 Docker 网络 " + subnetCidr + " 可用静态 IP 已耗尽");
    }

    public static int capacity(String subnetCidr) {
        if (subnetCidr == null || !subnetCidr.contains("/")) {
            return 0;
        }
        String[] parts = subnetCidr.trim().split("/");
        if (parts.length != 2) {
            return 0;
        }
        int prefix = Integer.parseInt(parts[1]);
        if (prefix < 8 || prefix > 30) {
            return 0;
        }
        // 扣除网络号、网关(.1)与广播地址
        return (int) Math.max(0L, (1L << (32 - prefix)) - 3L);
    }

    private static long ipv4ToLong(String ip) {
        String[] octets = ip.split("\\.");
        if (octets.length != 4) {
            throw new IllegalArgumentException("非法的 IPv4 地址: " + ip);
        }
        long value = 0L;
        for (int i = 0; i < 4; i++) {
            int o = Integer.parseInt(octets[i]);
            if (o < 0 || o > 255) {
                throw new IllegalArgumentException("非法的 IPv4 地址: " + ip);
            }
            value = (value << 8) | (o & 0xFFL);
        }
        return value;
    }

    private static String longToIpv4(long value) {
        return ((value >> 24) & 0xFF) + "."
                + ((value >> 16) & 0xFF) + "."
                + ((value >> 8) & 0xFF) + "."
                + (value & 0xFF);
    }
}
