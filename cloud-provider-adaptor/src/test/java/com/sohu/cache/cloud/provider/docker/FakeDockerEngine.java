package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.provider.ProviderException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 内存态 FakeDockerEngine（测试专用），严格镜像 DockerEngine 接口行为
 */
public class FakeDockerEngine implements DockerEngine {

    private final Map<String, DockerInspectInfo> containers = new LinkedHashMap<String, DockerInspectInfo>();
    private final Map<String, DockerRunSpec> specs = new LinkedHashMap<String, DockerRunSpec>();
    private final Map<String, DockerNetworkInfo> networks = new LinkedHashMap<String, DockerNetworkInfo>();
    private final Set<String> images = new HashSet<String>();
    private final AtomicInteger seq = new AtomicInteger(1);
    private String clientVersion = "29.0.0-fake";

    public void addImage(String imageName) {
        images.add(imageName);
    }

    public void addNetwork(DockerNetworkInfo network) {
        networks.put(network.getName(), network);
    }

    public DockerRunSpec getLastRunSpec(String containerId) {
        return specs.get(containerId);
    }

    public int containerCount() {
        return containers.size();
    }

    @Override
    public String run(DockerRunSpec spec) {
        for (DockerInspectInfo existing : containers.values()) {
            if (spec.getName() != null && spec.getName().equals(existing.getName())) {
                // 与真实 docker 一致：同名容器会导致启动失败
                throw new ProviderException("docker", "DockerRunFailed",
                        "Conflict. The container name \"" + spec.getName() + "\" is already in use");
            }
        }
        String id = String.format("fake-cid-%04d", seq.getAndIncrement());
        DockerInspectInfo info = new DockerInspectInfo();
        info.setId(id);
        info.setName(spec.getName());
        info.setImage(spec.getImage());
        info.setStateStatus("running");
        info.setCreated("2026-12-01T10:00:00Z");
        info.setIpAddress(spec.getStaticIp());
        info.setNanoCpus(spec.getCpus() * 1_000_000_000L);
        info.setMemoryBytes(spec.getMemoryMb() * 1024L * 1024L);
        info.setLabels(new LinkedHashMap<String, String>(spec.getLabels()));
        containers.put(id, info);
        specs.put(id, spec);

        DockerNetworkInfo net = networks.get(spec.getNetwork());
        if (net != null && spec.getStaticIp() != null) {
            net.getContainerIps().put(id, spec.getStaticIp());
        }
        return id;
    }

    @Override
    public void stop(String containerId, int timeoutSeconds) {
        DockerInspectInfo info = containers.get(containerId);
        if (info != null) {
            info.setStateStatus("exited");
        }
    }

    @Override
    public void start(String containerId) {
        DockerInspectInfo info = containers.get(containerId);
        if (info != null) {
            info.setStateStatus("running");
        }
    }

    @Override
    public void restart(String containerId, int timeoutSeconds) {
        DockerInspectInfo info = containers.get(containerId);
        if (info != null) {
            info.setStateStatus("running");
        }
    }

    @Override
    public void rmForce(String containerId) {
        containers.remove(containerId);
        for (DockerNetworkInfo net : networks.values()) {
            net.getContainerIps().remove(containerId);
        }
    }

    @Override
    public DockerInspectInfo inspect(String containerId, String networkName) {
        return containers.get(containerId);
    }

    @Override
    public DockerInspectInfo inspectByName(String containerName, String networkName) {
        for (DockerInspectInfo info : containers.values()) {
            if (containerName.equals(info.getName())) {
                return info;
            }
        }
        return null;
    }

    @Override
    public List<DockerInspectInfo> inspectAll(List<String> containerIds, String networkName) {
        List<DockerInspectInfo> list = new ArrayList<DockerInspectInfo>();
        for (String id : containerIds) {
            DockerInspectInfo info = containers.get(id);
            if (info != null) {
                list.add(info);
            }
        }
        return list;
    }

    @Override
    public List<DockerPsEntry> ps(String labelFilter) {
        List<DockerPsEntry> result = new ArrayList<DockerPsEntry>();
        String filterKey = null;
        String filterVal = null;
        if (labelFilter != null && labelFilter.contains("=")) {
            int idx = labelFilter.indexOf('=');
            filterKey = labelFilter.substring(0, idx);
            filterVal = labelFilter.substring(idx + 1);
        } else if (labelFilter != null && !labelFilter.isEmpty()) {
            filterKey = labelFilter;
        }
        for (DockerInspectInfo info : containers.values()) {
            if (filterKey != null) {
                if (!info.getLabels().containsKey(filterKey)) {
                    continue;
                }
                if (filterVal != null && !filterVal.equals(info.getLabels().get(filterKey))) {
                    continue;
                }
            }
            DockerPsEntry entry = new DockerPsEntry();
            entry.setId(info.getId());
            entry.setNames(info.getName());
            entry.setImage(info.getImage());
            entry.setState(info.getStateStatus());
            result.add(entry);
        }
        return result;
    }

    @Override
    public DockerNetworkInfo networkInspect(String networkName) {
        return networks.get(networkName);
    }

    @Override
    public void networkCreate(String networkName, String subnetCidr) {
        DockerNetworkInfo info = new DockerNetworkInfo();
        info.setId("net-" + networkName);
        info.setName(networkName);
        info.setSubnet(subnetCidr);
        int slash = subnetCidr.indexOf('/');
        String base = slash > 0 ? subnetCidr.substring(0, slash) : subnetCidr;
        info.setGateway(base.substring(0, base.lastIndexOf('.') + 1) + "1");
        info.setContainerIps(new LinkedHashMap<String, String>());
        networks.put(networkName, info);
    }

    @Override
    public boolean imageExists(String imageName) {
        return images.contains(imageName);
    }

    @Override
    public String version() {
        return clientVersion;
    }

    public Set<String> networkNames() {
        return Collections.unmodifiableSet(networks.keySet());
    }
}
