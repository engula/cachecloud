package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import org.junit.Test;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DockerModelMapper 单元测试
 */
public class DockerModelMapperTest {

    @Test
    public void mapsAllDockerContainerStatesToNormalizedVmStatus() {
        assertThat(DockerModelMapper.toVmStatus("created")).isEqualTo(VmStatus.PENDING);
        assertThat(DockerModelMapper.toVmStatus("running")).isEqualTo(VmStatus.RUNNING);
        assertThat(DockerModelMapper.toVmStatus("paused")).isEqualTo(VmStatus.STOPPED);
        assertThat(DockerModelMapper.toVmStatus("exited")).isEqualTo(VmStatus.STOPPED);
        assertThat(DockerModelMapper.toVmStatus("dead")).isEqualTo(VmStatus.STOPPED);
        assertThat(DockerModelMapper.toVmStatus("restarting")).isEqualTo(VmStatus.REBOOTING);
        assertThat(DockerModelMapper.toVmStatus("removing")).isEqualTo(VmStatus.TERMINATING);
        assertThat(DockerModelMapper.toVmStatus("weird")).isEqualTo(VmStatus.UNKNOWN);
        assertThat(DockerModelMapper.toVmStatus(null)).isEqualTo(VmStatus.UNKNOWN);
    }

    @Test
    public void mapsRecordedInspectFixtureToVmInstance() throws Exception {
        InputStream in = getClass().getResourceAsStream("/docker/inspect-running.json");
        String json = StreamUtils.copyToString(in, StandardCharsets.UTF_8);
        in.close();
        DockerInspectInfo inspect = new DockerCliEngine(30000L).parseInspectJson(json, "cpa-devnet");

        VmInstance vm = DockerModelMapper.toVmInstance(inspect, 40);

        assertThat(vm.getInstanceId()).isEqualTo(inspect.getId());
        assertThat(vm.getName()).isEqualTo("cpa-m13-pwd");
        assertThat(vm.getPrivateIp()).isEqualTo("10.228.0.21");
        assertThat(vm.getStatus()).isEqualTo(VmStatus.RUNNING);
        assertThat(vm.getCpu()).isEqualTo(2);
        assertThat(vm.getMemoryGb()).isEqualTo(4);
        assertThat(vm.getDiskGb()).isEqualTo(40);
        assertThat(vm.getVpcId()).isEqualTo("vpc-local");
        assertThat(vm.getZoneId()).isEqualTo("devnet-1");
        assertThat(vm.getSubnetId()).isEqualTo("subnet-devnet-1");
        assertThat(vm.getPlacementRole()).isEqualTo("PRIMARY");
        assertThat(vm.getInstanceType()).isEqualTo("dev-2vcpu-4gb");
        assertThat(vm.getOsType()).isEqualTo("ubuntu");
    }

    @Test
    public void parsesCannedSpecsAndImagesFromConfigString() {
        List<InstanceSpec> specs = DockerModelMapper.parseSpecs(
                "dev-1vcpu-2gb(1,2048,x86_64),dev-2vcpu-4gb(2,4096,x86_64),dev-2vcpu-4gb-arm(2,4096,arm64)");
        assertThat(specs).hasSize(3);
        assertThat(specs.get(0).getCpu()).isEqualTo(1);
        assertThat(specs.get(0).getMemoryGb()).isEqualTo(2);
        assertThat(specs.get(2).getArch()).isEqualTo("arm64");

        List<Image> images = DockerModelMapper.parseImages(
                "cpa-dev-vm:ubuntu-22.04(ubuntu),cpa-dev-vm:debian-12(debian)");
        assertThat(images).hasSize(2);
        assertThat(images.get(0).getImageId()).isEqualTo("cpa-dev-vm:ubuntu-22.04");
        assertThat(images.get(0).getOsType()).isEqualTo("ubuntu");
        assertThat(images.get(1).getOsType()).isEqualTo("debian");
    }
}
