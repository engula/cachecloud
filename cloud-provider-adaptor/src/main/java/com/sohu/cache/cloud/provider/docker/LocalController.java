package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.model.Image;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地 Docker 开发模式辅助接口：查看前提条件状态与一键清理托管容器
 */
@RestController
@RequestMapping("/v1/local")
@ConditionalOnProperty(prefix = "cpa.docker", name = "enabled", havingValue = "true")
public class LocalController {

    private final DockerEngine dockerEngine;
    private final CpaProperties properties;
    private JdbcTemplate jdbcTemplate;

    public LocalController(DockerEngine dockerEngine, CpaProperties properties) {
        this.dockerEngine = dockerEngine;
        this.properties = properties;
    }

    /**
     * JdbcTemplate 为可选依赖：构造器参数上的 required=false 不被 Spring 支持，
     * 可选依赖必须用字段/Setter 注入
     */
    @Autowired(required = false)
    public void setJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        CpaProperties.Docker docker = properties.getDocker();
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("dockerVersion", dockerEngine.version());

        DockerNetworkInfo net = dockerEngine.networkInspect(docker.getNetwork());
        Map<String, Object> netInfo = new LinkedHashMap<String, Object>();
        netInfo.put("name", docker.getNetwork());
        netInfo.put("exists", net != null);
        netInfo.put("subnet", net != null ? net.getSubnet() : docker.getSubnetCidr());
        netInfo.put("gateway", net != null ? net.getGateway() : null);
        netInfo.put("usedIps", net != null && net.getContainerIps() != null
                ? new ArrayList<String>(net.getContainerIps().values())
                : Collections.<String>emptyList());
        result.put("network", netInfo);

        List<Map<String, Object>> images = new ArrayList<Map<String, Object>>();
        for (Image img : DockerModelMapper.parseImages(docker.getImages())) {
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("imageId", img.getImageId());
            entry.put("osType", img.getOsType());
            entry.put("exists", dockerEngine.imageExists(img.getImageId()));
            images.add(entry);
        }
        result.put("images", images);

        List<DockerPsEntry> managed = dockerEngine.ps(DockerModelMapper.LABEL_MANAGED + "=true");
        result.put("managedContainers", managed.size());
        return ApiResponse.ok(result);
    }

    @PostMapping("/reset")
    public ApiResponse<Map<String, Object>> reset() {
        List<DockerPsEntry> managed = dockerEngine.ps(DockerModelMapper.LABEL_MANAGED + "=true");
        List<String> removedIds = new ArrayList<String>(managed.size());
        for (DockerPsEntry entry : managed) {
            if (entry.getId() != null) {
                dockerEngine.rmForce(entry.getId());
                removedIds.add(entry.getId());
            }
        }
        int updatedVmRows = 0;
        if (jdbcTemplate != null) {
            updatedVmRows = jdbcTemplate.update(
                    "UPDATE cloud_vm SET status = 'TERMINATED', target_status = NULL WHERE provider_code = ? AND status <> 'TERMINATED'",
                    DockerCloudProvider.CODE);
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("removedContainers", removedIds.size());
        data.put("removedIds", removedIds);
        data.put("terminatedVmRows", updatedVmRows);
        return ApiResponse.ok(data);
    }
}
