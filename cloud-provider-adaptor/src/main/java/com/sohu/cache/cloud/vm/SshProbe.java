package com.sohu.cache.cloud.vm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * SSH 端口 TCP 可达性探测：用于 CREATE_VM 就绪判断（mock 厂商直接短路返回 true）
 */
@Component
public class SshProbe {

    private static final Logger log = LoggerFactory.getLogger(SshProbe.class);

    public boolean isOpen(String host, int port, int timeoutMs) {
        return isOpen(null, host, port, timeoutMs);
    }

    public boolean isOpen(String providerCode, String host, int port, int timeoutMs) {
        if ("mock".equalsIgnoreCase(providerCode)) {
            return true;
        }
        if (host == null || host.trim().isEmpty() || port <= 0) {
            return false;
        }
        int effectiveTimeout = Math.max(100, timeoutMs);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host.trim(), port), effectiveTimeout);
            return true;
        } catch (IOException ex) {
            log.debug("SSH 端口探测未就绪: host={}, port={}, reason={}", host, port, ex.getMessage());
            return false;
        }
    }
}
