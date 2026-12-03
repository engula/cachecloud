package com.sohu.cache.cloud.provider.docker;

import lombok.Data;
import lombok.ToString;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Docker 容器启动规格（固定参数向量构造输入；toString 排除 env 与 secretEnv 以防 SSH 密码泄露）
 */
@Data
@ToString(exclude = {"env", "secretEnv"})
public class DockerRunSpec {
    private String name;
    private String image;
    private String network;
    private String staticIp;
    private int cpus;
    private int memoryMb;
    private boolean publishDebugPort;
    private Map<String, String> labels = new LinkedHashMap<String, String>();
    private Map<String, String> env = new LinkedHashMap<String, String>();
    /**
     * 敏感环境变量（如 SSH 密码）：只能通过 docker --env-file 传递，禁止出现在命令行
     */
    private Map<String, String> secretEnv = new LinkedHashMap<String, String>();
}
