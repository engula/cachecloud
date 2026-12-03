package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GcpModelMapper 单元测试：验证 GCE TERMINATED->STOPPED 语义、PROVISIONING/STAGING 消歧、
 * 机型架构/分类、镜像去重弃用、VPC/子网/实例映射与 RFC1035/Label 清洗
 */
public class GcpModelMapperTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    public void mapsGceStatusesIncludingTerminatedAsStoppedAndPendingDisambiguation() {
        assertThat(GcpModelMapper.toVmStatus("PROVISIONING", OperationAction.CREATE_VM)).isEqualTo(VmStatus.PENDING);
        assertThat(GcpModelMapper.toVmStatus("STAGING", OperationAction.START_VM)).isEqualTo(VmStatus.STARTING);
        assertThat(GcpModelMapper.toVmStatus("RUNNING", OperationAction.CREATE_VM)).isEqualTo(VmStatus.RUNNING);
        assertThat(GcpModelMapper.toVmStatus("STOPPING", OperationAction.STOP_VM)).isEqualTo(VmStatus.STOPPING);
        assertThat(GcpModelMapper.toVmStatus("STOPPING", OperationAction.DELETE_VM)).isEqualTo(VmStatus.TERMINATING);
        // GCE 中 TERMINATED 表示已关机而非销毁
        assertThat(GcpModelMapper.toVmStatus("TERMINATED", OperationAction.STOP_VM)).isEqualTo(VmStatus.STOPPED);
        assertThat(GcpModelMapper.toVmStatus("SUSPENDED", null)).isEqualTo(VmStatus.STOPPED);
        assertThat(GcpModelMapper.toVmStatus("WEIRD", null)).isEqualTo(VmStatus.UNKNOWN);
    }

    @Test
    public void normalizesLabelValueWithLeadingLetterRule() {
        // GCP label 值必须以小写字母开头，数字开头会被 API 拒绝（400）
        assertThat(GcpModelMapper.normalizeLabelValue("1prod")).isEqualTo("v-1prod");
        assertThat(GcpModelMapper.normalizeLabelValue("prod")).isEqualTo("prod");
        assertThat(GcpModelMapper.normalizeLabelValue("2")).isEqualTo("v-2");
        assertThat(GcpModelMapper.normalizeLabelValue("Prod Env!")).isEqualTo("prod-env-");
        assertThat(GcpModelMapper.normalizeLabelValue(null)).isEmpty();
    }

    @Test
    public void classifiesGeneralPurposeM1StandardAsGeneral() throws Exception {
        InstanceSpec m1 = GcpModelMapper.toInstanceSpec(
                mapper.readTree("{\"name\":\"m1-standard-2\",\"guestCpus\":2,\"memoryMb\":8192}"), true);
        assertThat(m1.getCategory()).isEqualTo("general");
        InstanceSpec m1Ultra = GcpModelMapper.toInstanceSpec(
                mapper.readTree("{\"name\":\"m1-ultramem-40\",\"guestCpus\":40,\"memoryMb\":281600}"), true);
        assertThat(m1Ultra.getCategory()).isEqualTo("memory");
    }

    @Test
    public void buildsCollisionFreeFirewallRuleNames() {
        // 安全组名超长时会被截断到 63 字符，三条规则名必须仍然彼此可区分（否则 SSH 规则会被 Redis 规则覆盖）
        String tag = GcpModelMapper.sanitizeRfc1035Name(
                "a-very-long-cachecloud-redis-security-group-name-that-is-truncated-to-63-chars", "cachecloud-redis-sg");
        assertThat(tag).hasSize(63);
        String ssh = GcpModelMapper.buildFirewallRuleName(tag, "abc123", "ssh");
        String redis = GcpModelMapper.buildFirewallRuleName(tag, "abc123", "redis");
        String intra = GcpModelMapper.buildFirewallRuleName(tag, "abc123", "intra");
        assertThat(ssh).isNotEqualTo(redis);
        assertThat(redis).isNotEqualTo(intra);
        assertThat(ssh).hasSizeLessThanOrEqualTo(63);
        assertThat(ssh).endsWith("-ssh");
        assertThat(redis).endsWith("-redis");
        assertThat(intra).endsWith("-intra");
    }

    @Test
    public void mapsSpecsImagesVpcsSubnetsInstancesAndNormalizesNames() throws Exception {
        InstanceSpec s1 = GcpModelMapper.toInstanceSpec(
                mapper.readTree("{\"name\":\"n2-highmem-4\",\"guestCpus\":4,\"memoryMb\":32768}"), true);
        assertThat(s1.getInstanceType()).isEqualTo("n2-highmem-4");
        assertThat(s1.getCpu()).isEqualTo(4);
        assertThat(s1.getMemoryGb()).isEqualTo(32);
        assertThat(s1.getArch()).isEqualTo("x86_64");
        assertThat(s1.getFamily()).isEqualTo("n2-highmem");
        assertThat(s1.getCategory()).isEqualTo("memory");

        InstanceSpec arm = GcpModelMapper.toInstanceSpec(
                mapper.readTree("{\"name\":\"t2a-standard-2\",\"guestCpus\":2,\"memoryMb\":8192}"), true);
        assertThat(arm.getArch()).isEqualTo("arm64");
        assertThat(arm.getCategory()).isEqualTo("general");

        Image activeImg = GcpModelMapper.toImage("ubuntu-os-cloud",
                mapper.readTree("{\"name\":\"ubuntu-2204-jammy-v202401\",\"family\":\"ubuntu-2204-lts\",\"architecture\":\"X86_64\"}"));
        assertThat(activeImg.getImageId()).isEqualTo("projects/ubuntu-os-cloud/global/images/ubuntu-2204-jammy-v202401");
        assertThat(activeImg.getOsType()).isEqualTo("ubuntu");
        assertThat(activeImg.getArch()).isEqualTo("x86_64");

        // 已弃用镜像返回 null
        assertThat(GcpModelMapper.toImage("ubuntu-os-cloud",
                mapper.readTree("{\"name\":\"old-img\",\"deprecated\":{\"state\":\"DEPRECATED\"}}"))).isNull();

        Zone z = GcpModelMapper.toZone(null,
                mapper.readTree("{\"name\":\"us-central1-a\",\"region\":\"https://compute.googleapis.com/.../regions/us-central1\",\"status\":\"UP\"}"));
        assertThat(z.getRegionId()).isEqualTo("us-central1");
        assertThat(z.getZoneId()).isEqualTo("us-central1-a");

        Vpc vpc = GcpModelMapper.toVpc(mapper.readTree("{\"name\":\"prod-vpc\"}"));
        assertThat(vpc.getVpcId()).isEqualTo("prod-vpc");
        assertThat(vpc.isDefault()).isFalse();

        Subnet sub = GcpModelMapper.toSubnet(mapper.readTree(
                "{\"name\":\"sub-central\",\"network\":\"projects/p1/global/networks/prod-vpc\",\"ipCidrRange\":\"10.128.0.0/24\"}"));
        assertThat(sub.getVpcId()).isEqualTo("prod-vpc");
        assertThat(sub.getAvailableIpCount()).isEqualTo(252);

        VmInstance vm = GcpModelMapper.toVmInstance(mapper.readTree(
                "{\"name\":\"redis-node-1\","
                        + "\"zone\":\"projects/p1/zones/us-central1-a\","
                        + "\"machineType\":\"zones/us-central1-a/machineTypes/e2-standard-2\","
                        + "\"status\":\"RUNNING\","
                        + "\"networkInterfaces\":[{\"network\":\"projects/p1/global/networks/prod-vpc\","
                        + "\"subnetwork\":\"projects/p1/regions/us-central1/subnetworks/sub-central\","
                        + "\"networkIP\":\"10.128.0.15\","
                        + "\"accessConfigs\":[{\"natIP\":\"34.1.2.3\"}]}],"
                        + "\"disks\":[{\"diskSizeGb\":\"50\"},{\"diskSizeGb\":\"100\"}],"
                        + "\"labels\":{\"cpa-role\":\"replica\",\"env\":\"prod\"}}"), OperationAction.CREATE_VM);
        assertThat(vm.getInstanceId()).isEqualTo("us-central1-a/redis-node-1");
        assertThat(vm.getPrivateIp()).isEqualTo("10.128.0.15");
        assertThat(vm.getPublicIp()).isEqualTo("34.1.2.3");
        assertThat(vm.getDiskGb()).isEqualTo(150);
        assertThat(vm.getPlacementRole()).isEqualTo("REPLICA");
        assertThat(vm.getStatus()).isEqualTo(VmStatus.RUNNING);

        assertThat(GcpModelMapper.normalizeLabelKey("cpa:role")).isEqualTo("cpa-role");
        assertThat(GcpModelMapper.sanitizeRfc1035Name("99_My_VM--", "cpa-vm")).isEqualTo("g-99-my-vm");
    }
}
