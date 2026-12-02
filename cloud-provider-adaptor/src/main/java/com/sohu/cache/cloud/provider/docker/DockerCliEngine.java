package com.sohu.cache.cloud.provider.docker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 基于 docker CLI（ProcessBuilder 固定参数向量，无 shell）的本地容器引擎实现
 */
@Component
@ConditionalOnProperty(prefix = "cpa.docker", name = "enabled", havingValue = "true")
public class DockerCliEngine implements DockerEngine {

    private static final Logger log = LoggerFactory.getLogger(DockerCliEngine.class);

    private static final Pattern SAFE_NAME = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$");
    private static final Pattern SAFE_IMAGE = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9_./:@-]{0,255}$");
    private static final Pattern SAFE_LABEL_KEY = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final Pattern SAFE_ENV_KEY = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final Pattern SAFE_IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern SAFE_CIDR = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}/\\d{1,2}$");

    private final long cliTimeoutMs;
    private final ObjectMapper objectMapper;

    @Autowired
    public DockerCliEngine(CpaProperties properties) {
        this(properties.getDocker().getCliTimeoutMs());
    }

    public DockerCliEngine(long cliTimeoutMs) {
        this.cliTimeoutMs = cliTimeoutMs > 0 ? cliTimeoutMs : 30000L;
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public String run(DockerRunSpec spec) {
        List<String> cmd = buildRunCommand(spec);
        ExecResult res = exec(cmd);
        if (res.exitCode != 0) {
            throw new ProviderException("docker", "DockerRunFailed", "启动本地容器失败: " + res.stderr.trim());
        }
        return res.stdout.trim();
    }

    @Override
    public void stop(String containerId, int timeoutSeconds) {
        requireSafeName("containerId", containerId);
        int grace = Math.max(0, timeoutSeconds);
        ExecResult res = exec(Arrays.asList("docker", "stop", "-t", String.valueOf(grace), containerId));
        if (res.exitCode != 0 && !isNotFoundError(res.stderr)) {
            throw new ProviderException("docker", "DockerStopFailed", "停止本地容器失败: " + res.stderr.trim());
        }
    }

    @Override
    public void start(String containerId) {
        requireSafeName("containerId", containerId);
        ExecResult res = exec(Arrays.asList("docker", "start", containerId));
        if (res.exitCode != 0) {
            throw new ProviderException("docker", "DockerStartFailed", "启动本地容器失败: " + res.stderr.trim());
        }
    }

    @Override
    public void restart(String containerId, int timeoutSeconds) {
        requireSafeName("containerId", containerId);
        int grace = Math.max(0, timeoutSeconds);
        ExecResult res = exec(Arrays.asList("docker", "restart", "-t", String.valueOf(grace), containerId));
        if (res.exitCode != 0) {
            throw new ProviderException("docker", "DockerRestartFailed", "重启本地容器失败: " + res.stderr.trim());
        }
    }

    @Override
    public void rmForce(String containerId) {
        requireSafeName("containerId", containerId);
        ExecResult res = exec(Arrays.asList("docker", "rm", "-f", containerId));
        if (res.exitCode != 0 && !isNotFoundError(res.stderr)) {
            throw new ProviderException("docker", "DockerRmFailed", "删除本地容器失败: " + res.stderr.trim());
        }
    }

    @Override
    public DockerInspectInfo inspect(String containerId, String networkName) {
        requireSafeName("containerId", containerId);
        ExecResult res = exec(Arrays.asList("docker", "inspect", "--format", "{{json .}}", containerId));
        if (res.exitCode != 0) {
            if (isNotFoundError(res.stderr)) {
                return null;
            }
            throw new ProviderException("docker", "DockerInspectFailed", "查询容器详情失败: " + res.stderr.trim());
        }
        String trimmed = res.stdout.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return parseInspectJson(trimmed, networkName);
    }

    @Override
    public List<DockerInspectInfo> inspectAll(List<String> containerIds, String networkName) {
        List<DockerInspectInfo> result = new ArrayList<DockerInspectInfo>();
        if (containerIds == null || containerIds.isEmpty()) {
            return result;
        }
        List<String> cmd = new ArrayList<String>();
        cmd.add("docker");
        cmd.add("inspect");
        cmd.add("--format");
        cmd.add("{{json .}}");
        for (String id : containerIds) {
            requireSafeName("containerId", id);
            cmd.add(id);
        }
        ExecResult res = exec(cmd);
        String[] lines = res.stdout.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && trimmed.startsWith("{")) {
                result.add(parseInspectJson(trimmed, networkName));
            }
        }
        if (res.exitCode != 0 && result.isEmpty() && !isNotFoundError(res.stderr)) {
            throw new ProviderException("docker", "DockerInspectFailed", "批量查询容器失败: " + res.stderr.trim());
        }
        return result;
    }

    @Override
    public List<DockerPsEntry> ps(String labelFilter) {
        List<String> cmd = new ArrayList<String>();
        cmd.add("docker");
        cmd.add("ps");
        cmd.add("-a");
        if (labelFilter != null && !labelFilter.trim().isEmpty()) {
            String trimmed = labelFilter.trim();
            validateLabelFilter(trimmed);
            cmd.add("--filter");
            cmd.add("label=" + trimmed);
        }
        cmd.add("--format");
        cmd.add("{{json .}}");
        ExecResult res = exec(cmd);
        if (res.exitCode != 0) {
            throw new ProviderException("docker", "DockerPsFailed", "列举本地容器失败: " + res.stderr.trim());
        }
        return parsePsOutput(res.stdout);
    }

    @Override
    public DockerNetworkInfo networkInspect(String networkName) {
        requireSafeName("networkName", networkName);
        ExecResult res = exec(Arrays.asList("docker", "network", "inspect", "--format", "{{json .}}", networkName));
        if (res.exitCode != 0) {
            if (isNotFoundError(res.stderr)) {
                return null;
            }
            throw new ProviderException("docker", "DockerNetworkInspectFailed", "查询 Docker 网络失败: " + res.stderr.trim());
        }
        String trimmed = res.stdout.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return parseNetworkInspectJson(trimmed);
    }

    @Override
    public void networkCreate(String networkName, String subnetCidr) {
        requireSafeName("networkName", networkName);
        if (subnetCidr == null || !SAFE_CIDR.matcher(subnetCidr).matches()) {
            throw new IllegalArgumentException("非法的子网 CIDR: " + subnetCidr);
        }
        ExecResult res = exec(Arrays.asList(
                "docker", "network", "create",
                "--driver", "bridge",
                "--subnet", subnetCidr,
                "--label", "cpa.devnet=true",
                networkName
        ));
        if (res.exitCode != 0 && !res.stderr.contains("already exists")) {
            throw new ProviderException("docker", "DockerNetworkCreateFailed", "创建 Docker 网络失败: " + res.stderr.trim());
        }
    }

    @Override
    public boolean imageExists(String imageName) {
        requireSafeImage(imageName);
        ExecResult res = exec(Arrays.asList("docker", "image", "inspect", imageName));
        return res.exitCode == 0;
    }

    @Override
    public String version() {
        ExecResult res = exec(Arrays.asList("docker", "version", "--format", "{{.Client.Version}}"));
        if (res.exitCode != 0) {
            throw new ProviderException("docker", "DockerUnavailable", "Docker CLI 不可用: " + res.stderr.trim());
        }
        return res.stdout.trim();
    }

    /**
     * 构造固定参数向量（禁止通过 shell 拼接命令）
     */
    public List<String> buildRunCommand(DockerRunSpec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("DockerRunSpec 不能为空");
        }
        requireSafeName("name", spec.getName());
        requireSafeImage(spec.getImage());
        requireSafeName("network", spec.getNetwork());
        if (spec.getStaticIp() != null && !SAFE_IPV4.matcher(spec.getStaticIp()).matches()) {
            throw new IllegalArgumentException("非法的静态 IPv4 地址: " + spec.getStaticIp());
        }
        if (spec.getCpus() <= 0 || spec.getMemoryMb() <= 0) {
            throw new IllegalArgumentException("CPU 与内存规格必须为正数");
        }

        List<String> cmd = new ArrayList<String>();
        cmd.add("docker");
        cmd.add("run");
        cmd.add("-d");
        cmd.add("--name");
        cmd.add(spec.getName());
        cmd.add("--network");
        cmd.add(spec.getNetwork());
        if (spec.getStaticIp() != null) {
            cmd.add("--ip");
            cmd.add(spec.getStaticIp());
        }
        cmd.add("--cpus");
        cmd.add(String.valueOf(spec.getCpus()));
        cmd.add("--memory");
        cmd.add(spec.getMemoryMb() + "m");
        cmd.add("--sysctl");
        cmd.add("net.core.somaxconn=511");
        if (spec.isPublishDebugPort()) {
            cmd.add("-p");
            cmd.add("127.0.0.1::22");
        }
        if (spec.getLabels() != null) {
            for (Map.Entry<String, String> entry : spec.getLabels().entrySet()) {
                if (entry.getKey() == null || !SAFE_LABEL_KEY.matcher(entry.getKey()).matches()) {
                    throw new IllegalArgumentException("非法的 Docker 标签名: " + entry.getKey());
                }
                String val = entry.getValue() == null ? "" : entry.getValue();
                if (val.contains("\n") || val.contains("\r")) {
                    throw new IllegalArgumentException("Docker 标签值不能包含换行符");
                }
                cmd.add("--label");
                cmd.add(entry.getKey() + "=" + val);
            }
        }
        if (spec.getEnv() != null) {
            for (Map.Entry<String, String> entry : spec.getEnv().entrySet()) {
                if (entry.getKey() == null || !SAFE_ENV_KEY.matcher(entry.getKey()).matches()) {
                    throw new IllegalArgumentException("非法的环境变量名: " + entry.getKey());
                }
                String val = entry.getValue() == null ? "" : entry.getValue();
                cmd.add("-e");
                cmd.add(entry.getKey() + "=" + val);
            }
        }
        cmd.add(spec.getImage());
        return cmd;
    }

    public DockerInspectInfo parseInspectJson(String json, String networkName) {
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root.isArray() && root.size() > 0) {
                root = root.get(0);
            }
            DockerInspectInfo info = new DockerInspectInfo();
            info.setId(textOrNull(root, "Id"));
            String rawName = textOrNull(root, "Name");
            if (rawName != null && rawName.startsWith("/")) {
                rawName = rawName.substring(1);
            }
            info.setName(rawName);
            info.setCreated(textOrNull(root, "Created"));

            JsonNode state = root.path("State");
            info.setStateStatus(textOrNull(state, "Status"));

            JsonNode config = root.path("Config");
            info.setImage(textOrNull(config, "Image"));
            Map<String, String> labels = new LinkedHashMap<String, String>();
            JsonNode labelsNode = config.path("Labels");
            if (labelsNode.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> fields = labelsNode.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> e = fields.next();
                    labels.put(e.getKey(), e.getValue().asText(""));
                }
            }
            info.setLabels(labels);

            JsonNode hostConfig = root.path("HostConfig");
            info.setNanoCpus(hostConfig.path("NanoCpus").asLong(0L));
            info.setMemoryBytes(hostConfig.path("Memory").asLong(0L));

            JsonNode networkSettings = root.path("NetworkSettings");
            JsonNode networks = networkSettings.path("Networks");
            String ip = null;
            if (networkName != null && networks.has(networkName)) {
                ip = extractIpFromNetworkNode(networks.path(networkName));
            }
            if ((ip == null || ip.isEmpty()) && networks.isObject()) {
                Iterator<JsonNode> elems = networks.elements();
                while (elems.hasNext()) {
                    String candidate = extractIpFromNetworkNode(elems.next());
                    if (candidate != null && !candidate.isEmpty()) {
                        ip = candidate;
                        break;
                    }
                }
            }
            info.setIpAddress(ip);

            JsonNode portBindings = networkSettings.path("Ports").path("22/tcp");
            if (portBindings.isArray() && portBindings.size() > 0) {
                String hostPort = portBindings.get(0).path("HostPort").asText(null);
                if (hostPort != null && !hostPort.isEmpty()) {
                    try {
                        info.setDebugSshPort(Integer.valueOf(hostPort));
                    } catch (NumberFormatException ignored) {
                        // 忽略非数字端口
                    }
                }
            }
            return info;
        } catch (IOException ex) {
            throw new ProviderException("docker", "DockerParseError", "解析 docker inspect JSON 失败: " + ex.getMessage(), null, false, ex);
        }
    }

    public List<DockerPsEntry> parsePsOutput(String output) {
        List<DockerPsEntry> entries = new ArrayList<DockerPsEntry>();
        if (output == null || output.trim().isEmpty()) {
            return entries;
        }
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                DockerPsEntry entry = new DockerPsEntry();
                entry.setId(textOrNull(node, "ID"));
                entry.setNames(textOrNull(node, "Names"));
                entry.setImage(textOrNull(node, "Image"));
                entry.setState(textOrNull(node, "State"));
                entry.setLabels(textOrNull(node, "Labels"));
                entries.add(entry);
            } catch (IOException ex) {
                throw new ProviderException("docker", "DockerParseError", "解析 docker ps JSON 失败: " + ex.getMessage(), null, false, ex);
            }
        }
        return entries;
    }

    public DockerNetworkInfo parseNetworkInspectJson(String json) {
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root.isArray() && root.size() > 0) {
                root = root.get(0);
            }
            DockerNetworkInfo info = new DockerNetworkInfo();
            info.setId(textOrNull(root, "Id"));
            info.setName(textOrNull(root, "Name"));
            JsonNode ipamConfigs = root.path("IPAM").path("Config");
            if (ipamConfigs.isArray() && ipamConfigs.size() > 0) {
                info.setSubnet(textOrNull(ipamConfigs.get(0), "Subnet"));
                info.setGateway(textOrNull(ipamConfigs.get(0), "Gateway"));
            }
            Map<String, String> containerIps = new LinkedHashMap<String, String>();
            JsonNode containers = root.path("Containers");
            if (containers.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> fields = containers.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> e = fields.next();
                    String ipv4 = textOrNull(e.getValue(), "IPv4Address");
                    if (ipv4 != null && !ipv4.isEmpty()) {
                        int slash = ipv4.indexOf('/');
                        containerIps.put(e.getKey(), slash > 0 ? ipv4.substring(0, slash) : ipv4);
                    }
                }
            }
            info.setContainerIps(containerIps);
            return info;
        } catch (IOException ex) {
            throw new ProviderException("docker", "DockerParseError", "解析 docker network inspect JSON 失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private ExecResult exec(List<String> command) {
        ProcessBuilder pb = new ProcessBuilder(command);
        Process process = null;
        try {
            process = pb.start();
            StreamCollector outCollector = new StreamCollector(process.getInputStream());
            StreamCollector errCollector = new StreamCollector(process.getErrorStream());
            Thread tOut = new Thread(outCollector, "cpa-docker-stdout");
            Thread tErr = new Thread(errCollector, "cpa-docker-stderr");
            tOut.setDaemon(true);
            tErr.setDaemon(true);
            tOut.start();
            tErr.start();

            boolean finished = process.waitFor(cliTimeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new ProviderException("docker", "DockerCliTimeout", "执行 docker 命令超时(" + cliTimeoutMs + "ms)");
            }
            tOut.join(2000L);
            tErr.join(2000L);
            return new ExecResult(process.exitValue(), outCollector.getText(), errCollector.getText());
        } catch (ProviderException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            throw new ProviderException("docker", "DockerCliInterrupted", "执行 docker 命令被中断", null, false, ex);
        } catch (IOException ex) {
            log.warn("调用 docker CLI 失败: {}", ex.getMessage());
            throw new ProviderException("docker", "DockerCliError", "调用 docker CLI 失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private static String extractIpFromNetworkNode(JsonNode netNode) {
        String ip = textOrNull(netNode, "IPAddress");
        if (ip != null && !ip.isEmpty()) {
            return ip;
        }
        return textOrNull(netNode.path("IPAMConfig"), "IPv4Address");
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    private static boolean isNotFoundError(String stderr) {
        if (stderr == null) {
            return false;
        }
        String lower = stderr.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("no such") || lower.contains("not found");
    }

    private static void requireSafeName(String field, String value) {
        if (value == null || !SAFE_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException("非法的 Docker " + field + ": " + value);
        }
    }

    private static void requireSafeImage(String image) {
        if (image == null || !SAFE_IMAGE.matcher(image).matches()) {
            throw new IllegalArgumentException("非法的 Docker 镜像名: " + image);
        }
    }

    static void validateLabelFilter(String labelFilter) {
        int eq = labelFilter.indexOf('=');
        String key = eq >= 0 ? labelFilter.substring(0, eq) : labelFilter;
        String val = eq >= 0 ? labelFilter.substring(eq + 1) : "";
        if (!SAFE_LABEL_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("非法的 Docker 标签过滤键: " + key);
        }
        if (val.contains("\n") || val.contains("\r")) {
            throw new IllegalArgumentException("Docker 标签过滤值不能包含换行符");
        }
    }

    private static final class ExecResult {
        private final int exitCode;
        private final String stdout;
        private final String stderr;

        private ExecResult(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }

    private static final class StreamCollector implements Runnable {
        private final InputStream in;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        private StreamCollector(InputStream in) {
            this.in = in;
        }

        @Override
        public void run() {
            byte[] buf = new byte[4096];
            int n;
            try {
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            } catch (IOException ignored) {
                // 进程退出或销毁时忽略流关闭异常
            }
        }

        private String getText() {
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
