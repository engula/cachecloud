package com.sohu.cache.cloud.provider.aliyun;

import com.aliyun.ecs20140526.models.DescribeImagesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstancesResponseBody;
import com.aliyun.sts20150401.models.GetCallerIdentityResponseBody;
import com.aliyun.vpc20160428.models.DescribeVSwitchesResponseBody;
import com.aliyun.vpc20160428.models.DescribeVpcsResponseBody;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AliyunModelMapper 纯逻辑单元测试：覆盖状态表、架构归一化与回退、内存向上取整、限流错误码与实例/网络映射
 */
public class AliyunModelMapperTest {

    @Test
    public void mapsEcsStatusesIncludingDeleteStoppingAmbiguity() {
        assertThat(AliyunModelMapper.toVmStatus("Pending", OperationAction.CREATE_VM)).isEqualTo(VmStatus.PENDING);
        assertThat(AliyunModelMapper.toVmStatus("Starting", OperationAction.START_VM)).isEqualTo(VmStatus.STARTING);
        assertThat(AliyunModelMapper.toVmStatus("Running", OperationAction.CREATE_VM)).isEqualTo(VmStatus.RUNNING);
        assertThat(AliyunModelMapper.toVmStatus("Stopping", OperationAction.STOP_VM)).isEqualTo(VmStatus.STOPPING);
        assertThat(AliyunModelMapper.toVmStatus("Stopping", OperationAction.DELETE_VM)).isEqualTo(VmStatus.TERMINATING);
        assertThat(AliyunModelMapper.toVmStatus("Stopped", OperationAction.STOP_VM)).isEqualTo(VmStatus.STOPPED);
        assertThat(AliyunModelMapper.toVmStatus("Unexpected", null)).isEqualTo(VmStatus.UNKNOWN);
        assertThat(AliyunModelMapper.toVmStatus(null, null)).isEqualTo(VmStatus.UNKNOWN);
    }

    @Test
    public void mapsInstanceSpecArchitectureFamilyMemoryAndCategory() {
        DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType x86 =
                new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType()
                        .setInstanceTypeId("ecs.r7.large")
                        .setInstanceTypeFamily("ecs.r7")
                        .setCpuCoreCount(2)
                        .setMemorySize(16.0f)
                        .setCpuArchitecture("X86");
        InstanceSpec spec1 = AliyunModelMapper.toInstanceSpec(x86, true);
        assertThat(spec1.getInstanceType()).isEqualTo("ecs.r7.large");
        assertThat(spec1.getCpu()).isEqualTo(2);
        assertThat(spec1.getMemoryMb()).isEqualTo(16384);
        assertThat(spec1.getMemoryGb()).isEqualTo(16);
        assertThat(spec1.getArch()).isEqualTo("x86_64");
        assertThat(spec1.getFamily()).isEqualTo("r7");
        assertThat(spec1.getCategory()).isEqualTo("memory");
        assertThat(spec1.isAvailableInZone()).isTrue();

        // CpuArchitecture 缺失时依据倚天 ARM64 规格族名称回退识别 arm64
        DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType arm =
                new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType()
                        .setInstanceTypeId("ecs.g8y.large")
                        .setInstanceTypeFamily("ecs.g8y")
                        .setCpuCoreCount(2)
                        .setMemorySize(8.0f);
        InstanceSpec spec2 = AliyunModelMapper.toInstanceSpec(arm, false);
        assertThat(spec2.getArch()).isEqualTo("arm64");
        assertThat(spec2.getFamily()).isEqualTo("g8y");
        assertThat(spec2.getCategory()).isEqualTo("general");
        assertThat(spec2.isAvailableInZone()).isFalse();

        // 内存 MiB -> GB 向上取整（如 512 MiB -> 1 GB，1536 MiB -> 2 GB）
        assertThat(AliyunModelMapper.ceilMbToGb(512)).isEqualTo(1);
        assertThat(AliyunModelMapper.ceilMbToGb(1536)).isEqualTo(2);
        assertThat(AliyunModelMapper.ceilMbToGb(4096)).isEqualTo(4);
    }

    @Test
    public void mapsVmInstanceVpcSubnetImageCallerIdentityAndThrottlingCodes() {
        DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance inst =
                new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance()
                        .setInstanceId("i-bp123456")
                        .setInstanceName("redis-primary-1")
                        .setInstanceType("ecs.g7.large")
                        .setImageId("ubuntu_22_04_x64")
                        .setZoneId("cn-hangzhou-h")
                        .setStatus("Running")
                        .setCpu(2)
                        .setMemory(8192)
                        .setOSName("Ubuntu 22.04 64 bit")
                        .setInstanceChargeType("PostPaid")
                        .setVpcAttributes(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceVpcAttributes()
                                .setVpcId("vpc-bp1")
                                .setVSwitchId("vsw-bp1")
                                .setPrivateIpAddress(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceVpcAttributesPrivateIpAddress()
                                        .setIpAddress(Collections.singletonList("10.0.1.10"))))
                        .setEipAddress(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceEipAddress()
                                .setIpAddress("47.96.1.1"))
                        .setTags(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTags()
                                .setTag(Arrays.asList(
                                        new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTagsTag()
                                                .setTagKey("cpa:role").setTagValue("primary"),
                                        new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTagsTag()
                                                .setTagKey("cpa:zone").setTagValue("cn-hangzhou-h"))));

        VmInstance vm = AliyunModelMapper.toVmInstance(inst, OperationAction.CREATE_VM);
        assertThat(vm.getInstanceId()).isEqualTo("i-bp123456");
        assertThat(vm.getPrivateIp()).isEqualTo("10.0.1.10");
        assertThat(vm.getPublicIp()).isEqualTo("47.96.1.1");
        assertThat(vm.getVpcId()).isEqualTo("vpc-bp1");
        assertThat(vm.getSubnetId()).isEqualTo("vsw-bp1");
        assertThat(vm.getMemoryGb()).isEqualTo(8);
        assertThat(vm.getOsType()).isEqualTo("ubuntu");
        assertThat(vm.getPlacementRole()).isEqualTo("PRIMARY");
        assertThat(vm.getStatus()).isEqualTo(VmStatus.RUNNING);

        DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage img =
                new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                        .setImageId("ubuntu_22_04_x64")
                        .setImageName("Ubuntu 22.04")
                        .setPlatform("Ubuntu")
                        .setArchitecture("x86_64");
        Image mappedImg = AliyunModelMapper.toImage(img);
        assertThat(mappedImg.getOsType()).isEqualTo("ubuntu");
        assertThat(mappedImg.getArch()).isEqualTo("x86_64");

        Vpc vpc = AliyunModelMapper.toVpc(new DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc()
                .setVpcId("vpc-bp1").setVpcName("prod").setCidrBlock("10.0.0.0/16").setIsDefault(false).setStatus("Available"));
        assertThat(vpc.getVpcId()).isEqualTo("vpc-bp1");
        assertThat(vpc.isDefault()).isFalse();

        // 无名 VPC 回退到 vpcId，避免 cloud_vpc.name 为空
        Vpc unnamedVpc = AliyunModelMapper.toVpc(new DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc()
                .setVpcId("vpc-unnamed").setCidrBlock("10.9.0.0/16").setStatus("Available"));
        assertThat(unnamedVpc.getName()).isEqualTo("vpc-unnamed");

        Subnet sub = AliyunModelMapper.toSubnet(new DescribeVSwitchesResponseBody.DescribeVSwitchesResponseBodyVSwitchesVSwitch()
                .setVSwitchId("vsw-bp1").setVpcId("vpc-bp1").setZoneId("cn-hangzhou-h")
                .setVSwitchName("sub-h").setCidrBlock("10.0.1.0/24").setAvailableIpAddressCount(250L));
        assertThat(sub.getSubnetId()).isEqualTo("vsw-bp1");
        assertThat(sub.getAvailableIpCount()).isEqualTo(250);

        CallerIdentity id = AliyunModelMapper.toCallerIdentity(new GetCallerIdentityResponseBody()
                .setAccountId("1234567890123456").setUserId("20001")
                .setArn("acs:ram::1234567890123456:role/cachecloud-provider/session"));
        assertThat(id.getAccountId()).isEqualTo("1234567890123456");
        assertThat(id.getArn()).contains("cachecloud-provider");

        assertThat(AliyunModelMapper.isThrottlingErrorCode("Throttling")).isTrue();
        assertThat(AliyunModelMapper.isThrottlingErrorCode("Throttling.User")).isTrue();
        assertThat(AliyunModelMapper.isThrottlingErrorCode("RequestLimitExceeded")).isTrue();
        assertThat(AliyunModelMapper.isThrottlingErrorCode("InvalidInstanceType.NotFound")).isFalse();
    }
}
