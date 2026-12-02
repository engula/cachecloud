package com.sohu.cache.cloud.vm;

import org.junit.Test;

import java.net.ServerSocket;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * SshProbe 单元测试：使用本机随机端口验证端口可达、不可达及 mock 短路
 */
public class SshProbeTest {

    @Test
    public void isOpenReturnsTrueWhenLocalPortListening() throws Exception {
        SshProbe probe = new SshProbe();
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            assertTrue(probe.isOpen("docker", "127.0.0.1", port, 1000));
        }
    }

    @Test
    public void isOpenReturnsFalseWhenPortClosed() throws Exception {
        SshProbe probe = new SshProbe();
        int closedPort;
        try (ServerSocket server = new ServerSocket(0)) {
            closedPort = server.getLocalPort();
        }
        assertFalse(probe.isOpen("docker", "127.0.0.1", closedPort, 300));
    }

    @Test
    public void isOpenShortCircuitsForMockProvider() {
        SshProbe probe = new SshProbe();
        assertTrue(probe.isOpen("mock", "198.51.100.1", 22, 100));
    }

    @Test
    public void isOpenReturnsFalseForEmptyHost() {
        SshProbe probe = new SshProbe();
        assertFalse(probe.isOpen("docker", "", 22, 100));
        assertFalse(probe.isOpen("docker", null, 22, 100));
    }

    @Test
    public void isOpenReturnsFalseForOutOfRangePort() {
        SshProbe probe = new SshProbe();
        assertFalse(probe.isOpen("docker", "127.0.0.1", -1, 100));
        assertFalse(probe.isOpen("docker", "127.0.0.1", 0, 100));
        assertFalse(probe.isOpen("docker", "127.0.0.1", 70000, 100));
    }
}
