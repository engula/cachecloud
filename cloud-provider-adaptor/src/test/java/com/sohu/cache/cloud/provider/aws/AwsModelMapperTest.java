package com.sohu.cache.cloud.provider.aws;

import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import org.junit.Test;
import software.amazon.awssdk.services.ec2.model.ArchitectureType;
import software.amazon.awssdk.services.ec2.model.CpuOptions;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;
import software.amazon.awssdk.services.ec2.model.MemoryInfo;
import software.amazon.awssdk.services.ec2.model.Placement;
import software.amazon.awssdk.services.ec2.model.ProcessorInfo;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.VCpuInfo;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AwsModelMapper 纯逻辑单元测试：覆盖 pending/shutting-down 消歧、规格/架构、实例/VPC/子网/镜像/身份映射与限流判定
 */
public class AwsModelMapperTest {

    @Test
    public void mapsEc2StatesIncludingPendingDisambiguation() {
        assertThat(AwsModelMapper.toVmStatus("pending", OperationAction.CREATE_VM)).isEqualTo(VmStatus.PENDING);
        assertThat(AwsModelMapper.toVmStatus("pending", null)).isEqualTo(VmStatus.PENDING);
        assertThat(AwsModelMapper.toVmStatus("pending", OperationAction.START_VM)).isEqualTo(VmStatus.STARTING);
        assertThat(AwsModelMapper.toVmStatus("running", OperationAction.CREATE_VM)).isEqualTo(VmStatus.RUNNING);
        assertThat(AwsModelMapper.toVmStatus("stopping", OperationAction.STOP_VM)).isEqualTo(VmStatus.STOPPING);
        assertThat(AwsModelMapper.toVmStatus("shutting-down", OperationAction.DELETE_VM)).isEqualTo(VmStatus.TERMINATING);
        assertThat(AwsModelMapper.toVmStatus("stopped", OperationAction.STOP_VM)).isEqualTo(VmStatus.STOPPED);
        assertThat(AwsModelMapper.toVmStatus("terminated", OperationAction.DELETE_VM)).isEqualTo(VmStatus.TERMINATED);
        assertThat(AwsModelMapper.toVmStatus("weird", null)).isEqualTo(VmStatus.UNKNOWN);
    }

    @Test
    public void mapsInstanceTypeInfoArchFamilyAndCategory() {
        InstanceTypeInfo r6i = InstanceTypeInfo.builder()
                .instanceType("r6i.large")
                .vCpuInfo(VCpuInfo.builder().defaultVCpus(2).build())
                .memoryInfo(MemoryInfo.builder().sizeInMiB(16384L).build())
                .processorInfo(ProcessorInfo.builder().supportedArchitectures(ArchitectureType.X86_64).build())
                .build();
        InstanceSpec s1 = AwsModelMapper.toInstanceSpec(r6i, true);
        assertThat(s1.getInstanceType()).isEqualTo("r6i.large");
        assertThat(s1.getCpu()).isEqualTo(2);
        assertThat(s1.getMemoryMb()).isEqualTo(16384);
        assertThat(s1.getMemoryGb()).isEqualTo(16);
        assertThat(s1.getArch()).isEqualTo("x86_64");
        assertThat(s1.getFamily()).isEqualTo("r6i");
        assertThat(s1.getCategory()).isEqualTo("memory");

        // Graviton ARM64（无 processorInfo 时通过名称回退）
        InstanceTypeInfo m6g = InstanceTypeInfo.builder()
                .instanceType("m6g.large")
                .vCpuInfo(VCpuInfo.builder().defaultVCpus(2).build())
                .memoryInfo(MemoryInfo.builder().sizeInMiB(8192L).build())
                .build();
        InstanceSpec s2 = AwsModelMapper.toInstanceSpec(m6g, false);
        assertThat(s2.getArch()).isEqualTo("arm64");
        assertThat(s2.getFamily()).isEqualTo("m6g");
        assertThat(s2.getCategory()).isEqualTo("general");
        assertThat(s2.isAvailableInZone()).isFalse();
    }

    @Test
    public void classifiesStorageOptimizedFamiliesAsLocal() {
        assertThat(AwsModelMapper.classifyCategory("i3")).isEqualTo("local");
        assertThat(AwsModelMapper.classifyCategory("i3.large")).isEqualTo("local");
        assertThat(AwsModelMapper.classifyCategory("i4i.large")).isEqualTo("local");
        assertThat(AwsModelMapper.classifyCategory("r6i")).isEqualTo("memory");
        assertThat(AwsModelMapper.classifyCategory("c6i")).isEqualTo("compute");
        assertThat(AwsModelMapper.classifyCategory("m6i")).isEqualTo("general");
    }

    @Test
    public void classifiesDenseStorageFamiliesAsLocal() {
        // d3/d3en/d4 是本地 HDD 密集存储优化型，不是内存优化型
        assertThat(AwsModelMapper.classifyCategory("d3")).isEqualTo("local");
        assertThat(AwsModelMapper.classifyCategory("d3en")).isEqualTo("local");
        assertThat(AwsModelMapper.classifyCategory("d4")).isEqualTo("local");
    }

    @Test
    public void mapsInstanceVpcSubnetImageCallerIdentityAndThrottling() {
        Instance inst = Instance.builder()
                .instanceId("i-0abc12345")
                .instanceType("m6i.large")
                .imageId("ami-123456")
                .vpcId("vpc-001")
                .subnetId("subnet-001")
                .placement(Placement.builder().availabilityZone("us-east-1a").build())
                .privateIpAddress("10.0.1.20")
                .publicIpAddress("54.1.2.3")
                .state(InstanceState.builder().name("running").build())
                .cpuOptions(CpuOptions.builder().coreCount(1).threadsPerCore(2).build())
                .platformDetails("Linux/UNIX")
                .tags(Arrays.asList(
                        Tag.builder().key("Name").value("redis-node-1").build(),
                        Tag.builder().key("cpa:role").value("replica").build()))
                .build();

        VmInstance vm = AwsModelMapper.toVmInstance(inst, OperationAction.CREATE_VM);
        assertThat(vm.getInstanceId()).isEqualTo("i-0abc12345");
        assertThat(vm.getName()).isEqualTo("redis-node-1");
        assertThat(vm.getPrivateIp()).isEqualTo("10.0.1.20");
        assertThat(vm.getPublicIp()).isEqualTo("54.1.2.3");
        assertThat(vm.getCpu()).isEqualTo(2);
        assertThat(vm.getZoneId()).isEqualTo("us-east-1a");
        assertThat(vm.getPlacementRole()).isEqualTo("REPLICA");
        assertThat(vm.getStatus()).isEqualTo(VmStatus.RUNNING);

        Image img = AwsModelMapper.toImage(software.amazon.awssdk.services.ec2.model.Image.builder()
                .imageId("ami-ubuntu").name("ubuntu/images/hvm-ssd/ubuntu-jammy-22.04-amd64-server")
                .architecture("x86_64").build());
        assertThat(img.getOsType()).isEqualTo("ubuntu");
        assertThat(img.getArch()).isEqualTo("x86_64");

        // AMI 自带的根设备名必须原样透传（AWS 依赖它绑定根卷）
        Image imgWithRoot = AwsModelMapper.toImage(software.amazon.awssdk.services.ec2.model.Image.builder()
                .imageId("ami-ubuntu").name("ubuntu/images/hvm-ssd/ubuntu-jammy-22.04-amd64-server")
                .architecture("x86_64").rootDeviceName("/dev/sda1").build());
        assertThat(imgWithRoot.getRootDeviceName()).isEqualTo("/dev/sda1");

        Vpc vpc = AwsModelMapper.toVpc(software.amazon.awssdk.services.ec2.model.Vpc.builder()
                .vpcId("vpc-001").cidrBlock("10.0.0.0/16").isDefault(false).state("available")
                .tags(Collections.singletonList(Tag.builder().key("Name").value("prod-vpc").build())).build());
        assertThat(vpc.getName()).isEqualTo("prod-vpc");

        Subnet sub = AwsModelMapper.toSubnet(software.amazon.awssdk.services.ec2.model.Subnet.builder()
                .subnetId("subnet-001").vpcId("vpc-001").availabilityZone("us-east-1a")
                .cidrBlock("10.0.1.0/24").availableIpAddressCount(251)
                .tags(Collections.singletonList(Tag.builder().key("Name").value("sub-a").build())).build());
        assertThat(sub.getName()).isEqualTo("sub-a");
        assertThat(sub.getAvailableIpCount()).isEqualTo(251);

        CallerIdentity id = AwsModelMapper.toCallerIdentity(GetCallerIdentityResponse.builder()
                .account("112233445566").userId("AROAXYZ").arn("arn:aws:sts::112233445566:assumed-role/cpa/sess").build());
        assertThat(id.getAccountId()).isEqualTo("112233445566");

        assertThat(AwsModelMapper.isThrottlingError("RequestLimitExceeded", 400)).isTrue();
        assertThat(AwsModelMapper.isThrottlingError("TooManyRequestsException", 429)).isTrue();
        assertThat(AwsModelMapper.isThrottlingError("InvalidAMIID.NotFound", 400)).isFalse();
    }
}
