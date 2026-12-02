package com.sohu.cache.cloud.provider.docker;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * docker network inspect 解析后的网络元数据
 */
@Data
public class DockerNetworkInfo {
    private String id;
    private String name;
    private String subnet;
    private String gateway;
    /** containerId -> ipv4（不含 /prefix） */
    private Map<String, String> containerIps = new LinkedHashMap<String, String>();
}
