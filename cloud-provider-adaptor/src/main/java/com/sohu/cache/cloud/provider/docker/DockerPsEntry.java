package com.sohu.cache.cloud.provider.docker;

import lombok.Data;

/**
 * docker ps --format {{json .}} 解析条目
 */
@Data
public class DockerPsEntry {
    private String id;
    private String names;
    private String image;
    private String state;
    private String labels;
}
