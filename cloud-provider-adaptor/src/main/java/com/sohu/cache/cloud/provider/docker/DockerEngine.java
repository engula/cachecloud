package com.sohu.cache.cloud.provider.docker;

import java.util.List;

/**
 * 本地 Docker 引擎抽象接口（生产/本地由 DockerCliEngine 通过 ProcessBuilder 实现，单测由 FakeDockerEngine 实现）
 */
public interface DockerEngine {

    String run(DockerRunSpec spec);

    void stop(String containerId, int timeoutSeconds);

    void start(String containerId);

    void restart(String containerId, int timeoutSeconds);

    void rmForce(String containerId);

    DockerInspectInfo inspect(String containerId, String networkName);

    /**
     * 按容器名查找容器（用于回收名字确定但 ID 未知的孤儿容器）；不存在时返回 null
     */
    DockerInspectInfo inspectByName(String containerName, String networkName);

    List<DockerInspectInfo> inspectAll(List<String> containerIds, String networkName);

    List<DockerPsEntry> ps(String labelFilter);

    DockerNetworkInfo networkInspect(String networkName);

    void networkCreate(String networkName, String subnetCidr);

    boolean imageExists(String imageName);

    String version();
}
