package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.provider.ProviderException;
import org.junit.Before;
import org.junit.Test;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DockerCliEngine 单元测试（基于真实录制的 docker inspect / ps / network inspect JSON 夹具）
 */
public class DockerCliEngineTest {

    private DockerCliEngine engine;

    @Before
    public void setUp() {
        engine = new DockerCliEngine(30000L);
    }

    @Test
    public void parsesRecordedDockerInspectFixture() throws Exception {
        String json = readResource("/docker/inspect-running.json");

        DockerInspectInfo info = engine.parseInspectJson(json, "cpa-devnet");

        assertThat(info.getId()).isNotBlank();
        assertThat(info.getName()).isEqualTo("cpa-m13-pwd");
        assertThat(info.getImage()).isEqualTo("cpa-dev-vm:ubuntu-22.04");
        assertThat(info.getStateStatus()).isEqualTo("running");
        assertThat(info.getIpAddress()).isEqualTo("10.228.0.21");
        assertThat(info.getNanoCpus()).isEqualTo(2_000_000_000L);
        assertThat(info.getMemoryBytes()).isEqualTo(4096L * 1024L * 1024L);
        assertThat(info.getLabels())
                .containsEntry("cpa.managed", "true")
                .containsEntry("cpa.vmId", "101")
                .containsEntry("cpa.zone", "devnet-1")
                .containsEntry("cpa.role", "PRIMARY")
                .containsEntry("cpa.instanceType", "dev-2vcpu-4gb");
    }

    @Test
    public void parsesRecordedDockerPsFixture() throws Exception {
        String output = readResource("/docker/ps-managed.jsonl");

        List<DockerPsEntry> entries = engine.parsePsOutput(output);

        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getNames()).isEqualTo("cpa-m13-pwd");
        assertThat(entries.get(0).getImage()).isEqualTo("cpa-dev-vm:ubuntu-22.04");
        assertThat(entries.get(0).getState()).isEqualTo("running");
    }

    @Test
    public void parsesRecordedDockerNetworkInspectFixture() throws Exception {
        String json = readResource("/docker/network-inspect.json");

        DockerNetworkInfo info = engine.parseNetworkInspectJson(json);

        assertThat(info.getName()).isEqualTo("cpa-devnet");
        assertThat(info.getSubnet()).isEqualTo("10.228.0.0/24");
        assertThat(info.getGateway()).isEqualTo("10.228.0.1");
        assertThat(info.getContainerIps().values()).contains("10.228.0.21");
    }

    @Test
    public void buildsSafeFixedArgumentVectorAndRejectsInjectionAttempts() {
        DockerRunSpec spec = new DockerRunSpec();
        spec.setName("cpa-vm-101");
        spec.setImage("cpa-dev-vm:ubuntu-22.04");
        spec.setNetwork("cpa-devnet");
        spec.setStaticIp("172.28.0.11");
        spec.setCpus(2);
        spec.setMemoryMb(4096);
        spec.setPublishDebugPort(true);
        spec.getLabels().put("cpa.managed", "true");
        spec.getLabels().put("cpa.zone", "devnet-1");
        spec.getEnv().put("CPA_SSH_USER", "cachecloud-open");

        List<String> cmd = engine.buildRunCommand(spec);

        assertThat(cmd.get(0)).isEqualTo("docker");
        assertThat(cmd).contains("run", "-d", "--name", "cpa-vm-101", "--network", "cpa-devnet",
                "--ip", "172.28.0.11", "--cpus", "2", "--memory", "4096m",
                "--sysctl", "net.core.somaxconn=511", "-p", "127.0.0.1::22",
                "--label", "cpa.managed=true", "-e", "CPA_SSH_USER=cachecloud-open",
                "cpa-dev-vm:ubuntu-22.04");
        assertThat(spec.toString()).doesNotContain("CPA_SSH_USER");

        DockerRunSpec badName = new DockerRunSpec();
        badName.setName("--privileged");
        badName.setImage("cpa-dev-vm:ubuntu-22.04");
        badName.setNetwork("cpa-devnet");
        badName.setCpus(2);
        badName.setMemoryMb(4096);
        assertThatThrownBy(() -> engine.buildRunCommand(badName))
                .isInstanceOf(IllegalArgumentException.class);

        DockerRunSpec badImage = new DockerRunSpec();
        badImage.setName("cpa-vm-102");
        badImage.setImage("ubuntu; rm -rf /");
        badImage.setNetwork("cpa-devnet");
        badImage.setCpus(2);
        badImage.setMemoryMb(4096);
        assertThatThrownBy(() -> engine.buildRunCommand(badImage))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> DockerCliEngine.validateLabelFilter("bad key=true"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DockerCliEngine.validateLabelFilter("cpa.operation=abc\ndef"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void throwsWhenBatchInspectFailsWithNonEmptyOutput() {
        DockerCliEngine stub = new StubCliEngine(cmd -> new DockerCliEngine.ExecResult(1,
                "{\"Id\":\"aaaa\",\"Name\":\"/cpa-vm-1\"}\n", "Error response from daemon: unexpected failure"));

        assertThatThrownBy(() -> stub.inspectAll(Arrays.asList("aaaa", "bbbb"), "cpa-devnet"))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("批量查询容器失败");
    }

    @Test
    public void keepsPartialBatchResultWhenOneContainerIsMissing() {
        DockerCliEngine stub = new StubCliEngine(cmd -> new DockerCliEngine.ExecResult(1,
                "{\"Id\":\"aaaa\",\"Name\":\"/cpa-vm-1\"}\n", "Error: No such object: bbbb"));

        List<DockerInspectInfo> infos = stub.inspectAll(Arrays.asList("aaaa", "bbbb"), "cpa-devnet");

        assertThat(infos).hasSize(1);
        assertThat(infos.get(0).getId()).isEqualTo("aaaa");
    }

    @Test
    public void doesNotTreatNetworkNotFoundAsMissingContainer() {
        DockerCliEngine stub = new StubCliEngine(cmd -> new DockerCliEngine.ExecResult(1, "",
                "Error response from daemon: network cpa-devnet not found"));

        assertThatThrownBy(() -> stub.inspect("aaaa", "cpa-devnet"))
                .isInstanceOf(ProviderException.class);
    }

    @Test
    public void returnsNullWhenContainerDoesNotExist() {
        DockerCliEngine stub = new StubCliEngine(cmd -> new DockerCliEngine.ExecResult(1, "",
                "Error response from daemon: No such container: aaaa"));

        assertThat(stub.inspect("aaaa", "cpa-devnet")).isNull();
    }

    @Test
    public void throwsWhenDockerDaemonIsUnreachableDuringImageCheck() {
        DockerCliEngine stub = new StubCliEngine(cmd -> new DockerCliEngine.ExecResult(1, "",
                "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?"));

        assertThatThrownBy(() -> stub.imageExists("cpa-dev-vm:ubuntu-22.04"))
                .isInstanceOf(ProviderException.class);
    }

    @Test
    public void returnsFalseWhenImageDoesNotExist() {
        DockerCliEngine stub = new StubCliEngine(cmd -> new DockerCliEngine.ExecResult(1, "",
                "Error response from daemon: No such image: cpa-dev-vm:ubuntu-22.04"));

        assertThat(stub.imageExists("cpa-dev-vm:ubuntu-22.04")).isFalse();
    }

    @Test
    public void writesSecretEnvFileWithOwnerOnlyPermissions() throws Exception {
        Path envFile = DockerCliEngine.writeSecretEnvFile(
                Collections.singletonMap("CPA_SSH_PASSWORD", "unit-test-secret"));
        try {
            assertThat(Files.readAllLines(envFile)).containsExactly("CPA_SSH_PASSWORD=unit-test-secret");
            assertThat(Files.getPosixFilePermissions(envFile))
                    .containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
        } finally {
            Files.deleteIfExists(envFile);
        }
    }

    @Test
    public void passesSecretEnvThroughEnvFileInsteadOfCommandLine() throws Exception {
        DockerRunSpec spec = new DockerRunSpec();
        spec.setName("cpa-vm-101");
        spec.setImage("cpa-dev-vm:ubuntu-22.04");
        spec.setNetwork("cpa-devnet");
        spec.setCpus(2);
        spec.setMemoryMb(4096);
        spec.getSecretEnv().put("CPA_SSH_PASSWORD", "unit-test-secret");

        Path envFile = DockerCliEngine.writeSecretEnvFile(spec.getSecretEnv());
        try {
            List<String> cmd = engine.buildRunCommand(spec, envFile);

            assertThat(cmd).contains("--env-file", envFile.toString());
            assertThat(cmd).doesNotContain("unit-test-secret");
            assertThat(cmd).noneMatch(arg -> arg.startsWith("CPA_SSH_PASSWORD"));
        } finally {
            Files.deleteIfExists(envFile);
        }
    }

    @Test
    public void refusesToBuildCommandLineWithSecretEnvAndNoEnvFile() {
        DockerRunSpec spec = new DockerRunSpec();
        spec.setName("cpa-vm-101");
        spec.setImage("cpa-dev-vm:ubuntu-22.04");
        spec.setNetwork("cpa-devnet");
        spec.setCpus(2);
        spec.setMemoryMb(4096);
        spec.getSecretEnv().put("CPA_SSH_PASSWORD", "unit-test-secret");

        assertThatThrownBy(() -> engine.buildRunCommand(spec))
                .isInstanceOf(IllegalStateException.class);
    }

    private String readResource(String path) throws Exception {
        InputStream in = getClass().getResourceAsStream(path);
        assertThat(in).as("fixture %s should exist", path).isNotNull();
        try {
            return StreamUtils.copyToString(in, StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    /**
     * 用固定返回值替换真实进程调用，避免单测依赖本机 docker CLI
     */
    private static class StubCliEngine extends DockerCliEngine {

        private final Function<List<String>, ExecResult> handler;

        StubCliEngine(Function<List<String>, ExecResult> handler) {
            super(30000L);
            this.handler = handler;
        }

        @Override
        protected ExecResult exec(List<String> command) {
            return handler.apply(command);
        }
    }
}
