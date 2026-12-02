package com.sohu.cache.cloud.provider.docker;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * docker inspect 解析后的容器元数据
 */
@Data
public class DockerInspectInfo {
    private String id;
    private String name;
    private String image;
    private String stateStatus;
    private String created;
    private String ipAddress;
    private long nanoCpus;
    private long memoryBytes;
    private Integer debugSshPort;
    private Map<String, String> labels = new LinkedHashMap<String, String>();
}
