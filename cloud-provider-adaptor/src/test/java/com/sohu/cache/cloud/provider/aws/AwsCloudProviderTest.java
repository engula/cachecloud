package com.sohu.cache.cloud.provider.aws;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.SecurityGroupSpec;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Zone;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.AuthorizeSecurityGroupIngressRequest;
import software.amazon.awssdk.services.ec2.model.AvailabilityZone;
import software.amazon.awssdk.services.ec2.model.CreateSecurityGroupRequest;
import software.amazon.awssdk.services.ec2.model.CreateSecurityGroupResponse;
import software.amazon.awssdk.services.ec2.model.CreateSubnetRequest;
import software.amazon.awssdk.services.ec2.model.CreateSubnetResponse;
import software.amazon.awssdk.services.ec2.model.CreateTagsRequest;
import software.amazon.awssdk.services.ec2.model.CreateVpcRequest;
import software.amazon.awssdk.services.ec2.model.CreateVpcResponse;
import software.amazon.awssdk.services.ec2.model.DeleteSubnetRequest;
import software.amazon.awssdk.services.ec2.model.DeleteVpcRequest;
import software.amazon.awssdk.services.ec2.model.DescribeAvailabilityZonesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeAvailabilityZonesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeImagesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeImagesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypeOfferingsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypeOfferingsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeKeyPairsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeKeyPairsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsResponse;
import software.amazon.awssdk.services.ec2.model.EbsInstanceBlockDevice;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.ImportKeyPairRequest;
import software.amazon.awssdk.services.ec2.model.ImportKeyPairResponse;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceBlockDeviceMapping;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;
import software.amazon.awssdk.services.ec2.model.InstanceTypeOffering;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.IpRange;
import software.amazon.awssdk.services.ec2.model.KeyPairInfo;
import software.amazon.awssdk.services.ec2.model.MemoryInfo;
import software.amazon.awssdk.services.ec2.model.ModifyInstanceAttributeRequest;
import software.amazon.awssdk.services.ec2.model.RebootInstancesRequest;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.RunInstancesRequest;
import software.amazon.awssdk.services.ec2.model.RunInstancesResponse;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.StartInstancesRequest;
import software.amazon.awssdk.services.ec2.model.StopInstancesRequest;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.TerminateInstancesRequest;
import software.amazon.awssdk.services.ec2.model.VCpuInfo;
import software.amazon.awssdk.services.ec2.model.Vpc;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AwsCloudProvider 单元测试（全 Mock EC2/STS 客户端）：
 * 覆盖身份校验与临时句柄关闭、地域/可用区/规格/镜像、VPC/Subnet 增删查、安全组新建与幂等授权、
 * SSH 密钥对新建/复用/冲突版本化、RunInstances（assignPublicIp 切换 NetworkInterfaces）、分批查询、启停删与限流/网络异常映射
 */
public class AwsCloudProviderTest {

    private AwsClientFactory clientFactory;
    private Ec2Client ec2Client;
    private StsClient stsClient;
    private CpaProperties properties;
    private AwsCloudProvider provider;
    private CloudCredential cred;

    @Before
    public void setUp() {
        clientFactory = mock(AwsClientFactory.class);
        ec2Client = mock(Ec2Client.class);
        stsClient = mock(StsClient.class);
        properties = new CpaProperties();
        when(clientFactory.ec2Client(any(CloudCredential.class), anyString())).thenReturn(ec2Client);
        when(clientFactory.openStsClient(any(CloudCredential.class)))
                .thenAnswer(inv -> {
                    CloudCredential c = inv.getArgument(0);
                    return new AwsClientFactory.StsClientHandle(stsClient, null, null, c != null && c.getId() == null);
                });
        when(clientFactory.defaultRegion()).thenReturn("us-east-1");

        provider = new AwsCloudProvider(clientFactory, properties);
        cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("aws");
        cred.setAuthType(CredentialAuthType.AK_SK);
    }

    @Test
    public void verifiesCredentialAndListsRegionsZonesSpecsAndImages() {
        when(stsClient.getCallerIdentity()).thenReturn(GetCallerIdentityResponse.builder()
                .account("112233445566").userId("AIDA123").arn("arn:aws:iam::112233445566:user/cpa").build());

        CloudCredential transientCred = new CloudCredential();
        transientCred.setProviderCode("aws");
        transientCred.setAuthType(CredentialAuthType.AK_SK);
        CallerIdentity id = provider.verifyCredential(transientCred);
        assertThat(id.getAccountId()).isEqualTo("112233445566");
        verify(stsClient).close();

        // 地域与可用区
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(DescribeRegionsResponse.builder()
                        .regions(software.amazon.awssdk.services.ec2.model.Region.builder()
                                .regionName("us-east-1").endpoint("ec2.us-east-1.amazonaws.com").build())
                        .build());
        List<Region> regions = provider.listRegions(cred);
        assertThat(regions).extracting(Region::getRegionId).containsExactly("us-east-1");

        when(ec2Client.describeAvailabilityZones(any(DescribeAvailabilityZonesRequest.class)))
                .thenReturn(DescribeAvailabilityZonesResponse.builder()
                        .availabilityZones(AvailabilityZone.builder().zoneName("us-east-1a").state("available").build())
                        .build());
        List<Zone> zones = provider.listZones(cred, "us-east-1");
        assertThat(zones).extracting(Zone::getZoneId).containsExactly("us-east-1a");

        // 可用区规格查询：DescribeInstanceTypeOfferings -> DescribeInstanceTypes
        when(ec2Client.describeInstanceTypeOfferings(any(DescribeInstanceTypeOfferingsRequest.class)))
                .thenReturn(DescribeInstanceTypeOfferingsResponse.builder()
                        .instanceTypeOfferings(Collections.singletonList(
                                InstanceTypeOffering.builder().instanceType("m6i.large").build()))
                        .build());
        when(ec2Client.describeInstanceTypes(any(DescribeInstanceTypesRequest.class)))
                .thenReturn(DescribeInstanceTypesResponse.builder()
                        .instanceTypes(Collections.singletonList(InstanceTypeInfo.builder()
                                .instanceType("m6i.large")
                                .vCpuInfo(VCpuInfo.builder().defaultVCpus(2).build())
                                .memoryInfo(MemoryInfo.builder().sizeInMiB(8192L).build())
                                .build()))
                        .build());
        List<InstanceSpec> zoneSpecs = provider.listInstanceSpecs(cred, "us-east-1", "us-east-1a");
        assertThat(zoneSpecs).extracting(InstanceSpec::getInstanceType).containsExactly("m6i.large");

        // 无 zoneId 时直接分页 DescribeInstanceTypes
        List<InstanceSpec> regionSpecs = provider.listInstanceSpecs(cred, "us-east-1", null);
        assertThat(regionSpecs).extracting(InstanceSpec::getInstanceType).containsExactly("m6i.large");

        // 镜像过滤
        when(ec2Client.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(DescribeImagesResponse.builder()
                        .images(Arrays.asList(
                                software.amazon.awssdk.services.ec2.model.Image.builder()
                                        .imageId("ami-ub").name("ubuntu-jammy-22.04").architecture("x86_64").build(),
                                software.amazon.awssdk.services.ec2.model.Image.builder()
                                        .imageId("ami-al").name("al2023-ami").architecture("x86_64").build()))
                        .build());
        List<Image> imgs = provider.listImages(cred, "us-east-1", "ubuntu");
        assertThat(imgs).extracting(Image::getImageId).containsExactly("ami-ub");
    }

    @Test
    public void ensuresSecurityGroupCreateAndIdempotentReuseAndHandlesSshKeyPairs() {
        // 1. 已有安全组含 tcp/22 -> 仅补充 Redis(6379-65535) 和子网内全通(-1)
        SecurityGroup existingSg = SecurityGroup.builder()
                .groupId("sg-aws-1")
                .groupName("cachecloud-redis-sg")
                .ipPermissions(Collections.singletonList(IpPermission.builder()
                        .ipProtocol("tcp").fromPort(22).toPort(22)
                        .ipRanges(IpRange.builder().cidrIp("10.0.0.1/32").build()).build()))
                .build();
        when(ec2Client.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(DescribeSecurityGroupsResponse.builder().securityGroups(existingSg).build());

        SecurityGroupSpec sgSpec = new SecurityGroupSpec("cachecloud-redis-sg",
                Collections.singletonList("10.0.0.1/32"),
                Collections.singletonList("10.0.0.1/32"),
                Collections.singletonList("10.0.1.0/24"));
        String sgId = provider.ensureSecurityGroup(cred, "us-east-1", "vpc-aws-1", sgSpec);
        assertThat(sgId).isEqualTo("sg-aws-1");
        verify(ec2Client, never()).createSecurityGroup(any(CreateSecurityGroupRequest.class));

        ArgumentCaptor<AuthorizeSecurityGroupIngressRequest> authCap =
                ArgumentCaptor.forClass(AuthorizeSecurityGroupIngressRequest.class);
        verify(ec2Client).authorizeSecurityGroupIngress(authCap.capture());
        assertThat(authCap.getValue().ipPermissions()).hasSize(2);

        // 2. 新建安全组分支（含 InvalidGroup.Duplicate 并发竞态回退 + InvalidPermission.Duplicate 批授权回退逐条幂等）
        when(ec2Client.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(DescribeSecurityGroupsResponse.builder().securityGroups(Collections.<SecurityGroup>emptyList()).build())
                .thenReturn(DescribeSecurityGroupsResponse.builder().securityGroups(
                        SecurityGroup.builder().groupId("sg-aws-raced").groupName("cachecloud-redis-sg")
                                .ipPermissions(Collections.singletonList(IpPermission.builder()
                                        .ipProtocol("-1").fromPort(-1).toPort(-1)
                                        .ipRanges(IpRange.builder().cidrIp("10.0.1.0/24").build()).build()))
                                .build()).build());
        when(ec2Client.createSecurityGroup(any(CreateSecurityGroupRequest.class)))
                .thenThrow(ec2Exception("InvalidGroup.Duplicate", "Already exists", 400));
        when(ec2Client.authorizeSecurityGroupIngress(any(AuthorizeSecurityGroupIngressRequest.class)))
                .thenThrow(ec2Exception("InvalidPermission.Duplicate", "Rule already exists", 400))
                .thenThrow(ec2Exception("InvalidPermission.Duplicate", "Rule already exists", 400))
                .thenReturn(null);
        assertThat(provider.ensureSecurityGroup(cred, "us-east-1", "vpc-aws-1", sgSpec)).isEqualTo("sg-aws-raced");
        verify(ec2Client).createSecurityGroup(any(CreateSecurityGroupRequest.class));

        // 3. SSH 密钥对：同名不同指纹 -> 派生版本后缀导入
        String pubKey = "ssh-rsa " + Base64.getEncoder().encodeToString("aws-test-rsa".getBytes(StandardCharsets.UTF_8)) + " ops@cc";
        when(ec2Client.describeKeyPairs(any(DescribeKeyPairsRequest.class)))
                .thenReturn(DescribeKeyPairsResponse.builder()
                        .keyPairs(KeyPairInfo.builder().keyName("cachecloud-web").keyFingerprint("11:22:33:44").build())
                        .build())
                .thenThrow(ec2Exception("InvalidKeyPair.NotFound", "Not found", 400));
        when(ec2Client.importKeyPair(any(ImportKeyPairRequest.class)))
                .thenReturn(ImportKeyPairResponse.builder().keyFingerprint("aa:bb:cc:dd").build());

        SshKeyPairRef kpVersioned = provider.ensureSshKeyPair(cred, "us-east-1", "cachecloud-web", pubKey);
        assertThat(kpVersioned.getName()).startsWith("cachecloud-web-");
        assertThat(kpVersioned.isImported()).isTrue();

        // 4. SSH 密钥对：指纹一致直接复用，不重复导入
        String md5 = AwsCloudProvider.sshPublicKeyMd5Hex(pubKey);
        when(ec2Client.describeKeyPairs(any(DescribeKeyPairsRequest.class)))
                .thenReturn(DescribeKeyPairsResponse.builder()
                        .keyPairs(KeyPairInfo.builder().keyName("cachecloud-web").keyFingerprint(md5).build())
                        .build());
        SshKeyPairRef kpReused = provider.ensureSshKeyPair(cred, "us-east-1", "cachecloud-web", pubKey);
        assertThat(kpReused.getName()).isEqualTo("cachecloud-web");
        assertThat(kpReused.isImported()).isFalse();

        // 5. SSH 密钥对：不存在时直接按原名导入
        when(ec2Client.describeKeyPairs(any(DescribeKeyPairsRequest.class)))
                .thenThrow(ec2Exception("InvalidKeyPair.NotFound", "Not found", 400));
        SshKeyPairRef kpFresh = provider.ensureSshKeyPair(cred, "us-east-1", "cachecloud-fresh", pubKey);
        assertThat(kpFresh.getName()).isEqualTo("cachecloud-fresh");
        assertThat(kpFresh.isImported()).isTrue();
    }

    @Test
    public void ensuresSecurityGroupAuthorizesOneIntraRulePerSubnetCidr() {
        when(ec2Client.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(DescribeSecurityGroupsResponse.builder().securityGroups(SecurityGroup.builder()
                        .groupId("sg-aws-1").groupName("cachecloud-redis-sg").build()).build());

        SecurityGroupSpec sgSpec = new SecurityGroupSpec("cachecloud-redis-sg",
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Arrays.asList("10.0.1.0/24", "10.0.2.0/24"));

        provider.ensureSecurityGroup(cred, "us-east-1", "vpc-aws-1", sgSpec);

        ArgumentCaptor<AuthorizeSecurityGroupIngressRequest> authCap =
                ArgumentCaptor.forClass(AuthorizeSecurityGroupIngressRequest.class);
        verify(ec2Client).authorizeSecurityGroupIngress(authCap.capture());
        assertThat(authCap.getValue().ipPermissions()).hasSize(2);
        assertThat(authCap.getValue().ipPermissions())
                .extracting(perm -> perm.ipRanges().get(0).cidrIp())
                .containsExactly("10.0.1.0/24", "10.0.2.0/24");
    }

    @Test
    public void runInstancesTagsEveryInstanceWithItsOwnUniqueName() {
        when(ec2Client.runInstances(any(RunInstancesRequest.class)))
                .thenReturn(RunInstancesResponse.builder()
                        .instances(Arrays.asList(
                                Instance.builder().instanceId("i-aws-1").build(),
                                Instance.builder().instanceId("i-aws-2").build()))
                        .build());

        RunVmRequest req = new RunVmRequest();
        req.setRegionId("us-east-1");
        req.setInstanceType("m6i.large");
        req.setImageId("ami-123");
        req.setCount(2);
        req.setNamePrefix("redis-ha-");

        provider.runInstances(cred, req, "cpa-op-9-g1");

        ArgumentCaptor<CreateTagsRequest> tagCap = ArgumentCaptor.forClass(CreateTagsRequest.class);
        verify(ec2Client, times(2)).createTags(tagCap.capture());
        List<CreateTagsRequest> tagRequests = tagCap.getAllValues();
        assertThat(tagRequests.get(0).resources()).containsExactly("i-aws-1");
        assertThat(tagRequests.get(1).resources()).containsExactly("i-aws-2");
        String name1 = tagRequests.get(0).tags().get(0).value();
        String name2 = tagRequests.get(1).tags().get(0).value();
        assertThat(name1).startsWith("redis-ha-").doesNotContain("redis-ha--");
        assertThat(name2).startsWith("redis-ha-");
        assertThat(name1).isNotEqualTo(name2);
        assertThat(name1).matches("redis-ha-[0-9a-f]{8}-1");
        assertThat(name2).matches("redis-ha-[0-9a-f]{8}-2");
    }

    @Test
    public void runInstancesSwitchesToNetworkInterfacesWhenAssignPublicIpAndHandlesNetworkAndLifecycle() {
        when(ec2Client.runInstances(any(RunInstancesRequest.class)))
                .thenReturn(RunInstancesResponse.builder()
                        .instances(Arrays.asList(
                                Instance.builder().instanceId("i-aws-1").build(),
                                Instance.builder().instanceId("i-aws-2").build()))
                        .build());

        // 1. assignPublicIp = true -> 使用 NetworkInterfaces，绝不设置顶层 subnetId / securityGroupIds
        RunVmRequest pubReq = new RunVmRequest();
        pubReq.setRegionId("us-east-1");
        pubReq.setZoneId("us-east-1a");
        pubReq.setSubnetId("subnet-1");
        pubReq.setSecurityGroupId("sg-1");
        pubReq.setInstanceType("m6i.large");
        pubReq.setImageId("ami-123");
        pubReq.setCount(2);
        pubReq.setNamePrefix("redis-ha-");
        pubReq.setSystemDiskGb(50);
        pubReq.setDataDiskGb(100);
        pubReq.setOsType("ubuntu");
        pubReq.setAssignPublicIp(true);
        pubReq.setSshKeyPairName("cachecloud-web");
        pubReq.setUserData("I2Nsb3VkLWNvbmZpZw==");
        Map<String, String> tags = new LinkedHashMap<String, String>();
        tags.put("cpa:zone", "us-east-1a");
        tags.put("cpa:role", "primary");
        pubReq.setTags(tags);

        List<String> ids = provider.runInstances(cred, pubReq, "cpa-op-9-g1");
        assertThat(ids).containsExactly("i-aws-1", "i-aws-2");

        ArgumentCaptor<RunInstancesRequest> cap1 = ArgumentCaptor.forClass(RunInstancesRequest.class);
        verify(ec2Client).runInstances(cap1.capture());
        RunInstancesRequest sentPub = cap1.getValue();
        assertThat(sentPub.subnetId()).isNull();
        assertThat(sentPub.securityGroupIds()).isEmpty();
        assertThat(sentPub.networkInterfaces()).hasSize(1);
        assertThat(sentPub.networkInterfaces().get(0).associatePublicIpAddress()).isTrue();
        assertThat(sentPub.networkInterfaces().get(0).subnetId()).isEqualTo("subnet-1");
        assertThat(sentPub.networkInterfaces().get(0).groups()).containsExactly("sg-1");
        assertThat(sentPub.userData()).isEqualTo("I2Nsb3VkLWNvbmZpZw==");
        assertThat(sentPub.blockDeviceMappings()).hasSize(2);
        assertThat(sentPub.blockDeviceMappings().get(0).deviceName()).isEqualTo("/dev/sda1");
        // Name 标签不再随批次下发（tagSpecification 对整批生效会导致同名），改为逐实例打标签
        assertThat(sentPub.tagSpecifications().get(0).tags()).extracting(Tag::key)
                .contains("cpa:zone", "cpa:role")
                .doesNotContain("Name");

        // 2. assignPublicIp = false -> 使用顶层 subnetId / securityGroupIds
        RunVmRequest privReq = new RunVmRequest();
        privReq.setRegionId("us-east-1");
        privReq.setSubnetId("subnet-1");
        privReq.setSecurityGroupId("sg-1");
        privReq.setInstanceType("m6i.large");
        privReq.setImageId("ami-123");
        privReq.setCount(1);
        privReq.setAssignPublicIp(false);
        provider.runInstances(cred, privReq, "cpa-op-10-g1");

        ArgumentCaptor<RunInstancesRequest> cap2 = ArgumentCaptor.forClass(RunInstancesRequest.class);
        verify(ec2Client, times(2)).runInstances(cap2.capture());
        RunInstancesRequest sentPriv = cap2.getAllValues().get(1);
        assertThat(sentPriv.subnetId()).isEqualTo("subnet-1");
        assertThat(sentPriv.securityGroupIds()).containsExactly("sg-1");
        assertThat(sentPriv.networkInterfaces()).isEmpty();

        // 3. 启停重启销毁 & VPC/Subnet 增删查
        provider.startInstance(cred, "us-east-1", "i-aws-1");
        verify(ec2Client).startInstances(any(StartInstancesRequest.class));
        provider.stopInstance(cred, "us-east-1", "i-aws-1", true);
        verify(ec2Client).stopInstances(any(StopInstancesRequest.class));
        provider.rebootInstance(cred, "us-east-1", "i-aws-1", false);
        verify(ec2Client).rebootInstances(any(RebootInstancesRequest.class));
        provider.deleteInstance(cred, "us-east-1", "i-aws-1", true, true);
        verify(ec2Client).terminateInstances(any(TerminateInstancesRequest.class));

        when(ec2Client.describeVpcs(any(DescribeVpcsRequest.class)))
                .thenReturn(DescribeVpcsResponse.builder()
                        .vpcs(Vpc.builder().vpcId("vpc-1").cidrBlock("10.0.0.0/16").state("available").build())
                        .build());
        assertThat(provider.listVpcs(cred, "us-east-1", Collections.singletonList("vpc-1"))).hasSize(1);

        when(ec2Client.createVpc(any(CreateVpcRequest.class)))
                .thenReturn(CreateVpcResponse.builder().vpc(Vpc.builder().vpcId("vpc-new").build()).build());
        assertThat(provider.createVpc(cred, "us-east-1", "my-vpc", "10.0.0.0/16", null)).isEqualTo("vpc-new");
        provider.deleteVpc(cred, "us-east-1", "vpc-new");
        verify(ec2Client).deleteVpc(any(DeleteVpcRequest.class));

        when(ec2Client.describeSubnets(any(DescribeSubnetsRequest.class)))
                .thenReturn(DescribeSubnetsResponse.builder()
                        .subnets(Subnet.builder().subnetId("sub-1").vpcId("vpc-1")
                                .availabilityZone("us-east-1a").cidrBlock("10.0.1.0/24").build())
                        .build());
        assertThat(provider.listSubnets(cred, "us-east-1", "vpc-1", "us-east-1a")).hasSize(1);

        when(ec2Client.createSubnet(any(CreateSubnetRequest.class)))
                .thenReturn(CreateSubnetResponse.builder().subnet(Subnet.builder().subnetId("sub-new").build()).build());
        assertThat(provider.createSubnet(cred, "us-east-1", "us-east-1a", "vpc-new", "my-sub", "10.0.1.0/24")).isEqualTo("sub-new");
        provider.deleteSubnet(cred, "us-east-1", "sub-new");
        verify(ec2Client).deleteSubnet(any(DeleteSubnetRequest.class));
        // VPC 与子网各打一个 Name 标签（实例的 Name 标签另由逐实例打标签逻辑产生）
        ArgumentCaptor<CreateTagsRequest> netTagCap = ArgumentCaptor.forClass(CreateTagsRequest.class);
        verify(ec2Client, times(6)).createTags(netTagCap.capture());
        assertThat(netTagCap.getAllValues().get(4).resources()).containsExactly("vpc-new");
        assertThat(netTagCap.getAllValues().get(5).resources()).containsExactly("sub-new");
    }

    @Test
    public void deleteInstanceKeepsEbsVolumesWhenReleaseDisksDisabled() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder().reservations(Reservation.builder().instances(
                        Instance.builder().instanceId("i-aws-1")
                                .blockDeviceMappings(InstanceBlockDeviceMapping.builder()
                                        .deviceName("/dev/sda1")
                                        .ebs(EbsInstanceBlockDevice.builder()
                                                .volumeId("vol-1")
                                                .deleteOnTermination(true)
                                                .build())
                                        .build())
                                .build()).build()).build());

        provider.deleteInstance(cred, "us-east-1", "i-aws-1", false, true);

        // releaseDisks=false：先清掉 deleteOnTermination，磁盘才能在实例终止后存活
        ArgumentCaptor<ModifyInstanceAttributeRequest> modCap =
                ArgumentCaptor.forClass(ModifyInstanceAttributeRequest.class);
        verify(ec2Client).modifyInstanceAttribute(modCap.capture());
        assertThat(modCap.getValue().blockDeviceMappings()).hasSize(1);
        assertThat(modCap.getValue().blockDeviceMappings().get(0).ebs().deleteOnTermination()).isFalse();
        verify(ec2Client).terminateInstances(any(TerminateInstancesRequest.class));
    }

    @Test
    public void deleteInstanceDeletesEbsVolumesWhenReleaseDisksEnabled() {
        provider.deleteInstance(cred, "us-east-1", "i-aws-1", true, true);

        verify(ec2Client, never()).modifyInstanceAttribute(any(ModifyInstanceAttributeRequest.class));
        verify(ec2Client).terminateInstances(any(TerminateInstancesRequest.class));
    }

    @Test
    public void chunksLargeListInstancesAndMapsThrottlingAndSdkClientExceptions() {
        List<String> ids = new ArrayList<String>(120);
        for (int i = 0; i < 120; i++) {
            ids.add("i-chunk-" + i);
        }
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder()
                        .reservations(Reservation.builder().instances(
                                Instance.builder().instanceId("i-chunk-0")
                                        .state(InstanceState.builder().name("running").build())
                                        .tags(Tag.builder().key("cpa:role").value("primary").build()).build()).build())
                        .build())
                .thenReturn(DescribeInstancesResponse.builder()
                        .reservations(Reservation.builder().instances(
                                Instance.builder().instanceId("i-chunk-105")
                                        .state(InstanceState.builder().name("running").build())
                                        .tags(Tag.builder().key("cpa:role").value("replica").build()).build()).build())
                        .build());

        VmFilter filter = new VmFilter();
        filter.setInstanceIds(ids);
        filter.setPlacementRole("PRIMARY");
        List<VmInstance> result = provider.listInstances(cred, "us-east-1", filter);
        assertThat(result).extracting(VmInstance::getInstanceId).containsExactly("i-chunk-0");
        ArgumentCaptor<DescribeInstancesRequest> descCap = ArgumentCaptor.forClass(DescribeInstancesRequest.class);
        verify(ec2Client, times(2)).describeInstances(descCap.capture());
        // 严格按 §3.9/§3.10 使用 instance-id Filter 而非顶层 instanceIds，避免单实例消失拖垮整批轮询
        for (DescribeInstancesRequest sent : descCap.getAllValues()) {
            assertThat(sent.instanceIds()).isEmpty();
            assertThat(sent.filters()).anyMatch(f -> "instance-id".equals(f.name()) && !f.values().isEmpty());
        }

        // InvalidInstanceID.NotFound -> getInstance 返回 null
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(ec2Exception("InvalidInstanceID.NotFound", "Not found", 400));
        assertThat(provider.getInstance(cred, "us-east-1", "i-gone")).isNull();

        // RequestLimitExceeded -> ProviderException(throttling=true)
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(ec2Exception("RequestLimitExceeded", "Rate exceeded", 503));
        assertThatThrownBy(() -> provider.listInstances(cred, "us-east-1", null))
                .isInstanceOf(ProviderException.class)
                .matches(e -> {
                    ProviderException pe = (ProviderException) e;
                    return "aws".equals(pe.getProviderCode())
                            && "RequestLimitExceeded".equals(pe.getProviderErrorCode())
                            && pe.isThrottling();
                });

        // SdkClientException -> ProviderException(SdkClientError, throttling=false)
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(SdkClientException.create("Unable to execute HTTP request: connect timed out"));
        assertThatThrownBy(() -> provider.listInstances(cred, "us-east-1", null))
                .isInstanceOf(ProviderException.class)
                .matches(e -> {
                    ProviderException pe = (ProviderException) e;
                    return "aws".equals(pe.getProviderCode())
                            && "SdkClientError".equals(pe.getProviderErrorCode())
                            && !pe.isThrottling();
                });
    }

    @Test
    public void mapsPendingInstanceToStartingWhenFilterCarriesStartAction() {
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder().reservations(Reservation.builder().instances(
                        Instance.builder().instanceId("i-pending")
                                .state(InstanceState.builder().name("pending").build()).build())
                        .build()).build());

        VmFilter filter = new VmFilter();
        filter.setInstanceIds(Collections.singletonList("i-pending"));
        filter.setAction(OperationAction.START_VM);

        List<VmInstance> listed = provider.listInstances(cred, "us-east-1", filter);

        assertThat(listed).extracting(VmInstance::getStatus).containsExactly(VmStatus.STARTING);
    }

    @Test
    public void usesAmiRootDeviceNameForRootBlockDeviceMapping() {
        when(ec2Client.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(DescribeImagesResponse.builder().images(Collections.singletonList(
                        software.amazon.awssdk.services.ec2.model.Image.builder()
                                .imageId("ami-123").rootDeviceName("/dev/xvda").build())).build());
        when(ec2Client.runInstances(any(RunInstancesRequest.class)))
                .thenReturn(RunInstancesResponse.builder().instances(Collections.singletonList(
                        Instance.builder().instanceId("i-aws-root").build())).build());

        RunVmRequest req = new RunVmRequest();
        req.setRegionId("us-east-1");
        req.setInstanceType("m6i.large");
        req.setImageId("ami-123");
        req.setCount(1);
        req.setSystemDiskGb(50);
        req.setOsType("ubuntu");

        provider.runInstances(cred, req, "cpa-op-root-dev");

        ArgumentCaptor<RunInstancesRequest> cap = ArgumentCaptor.forClass(RunInstancesRequest.class);
        verify(ec2Client).runInstances(cap.capture());
        assertThat(cap.getValue().blockDeviceMappings().get(0).deviceName()).isEqualTo("/dev/xvda");
    }

    @Test
    public void fallsBackToDefaultRootDeviceNameWhenAmiReportsNone() {
        when(ec2Client.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(DescribeImagesResponse.builder().images(Collections.singletonList(
                        software.amazon.awssdk.services.ec2.model.Image.builder()
                                .imageId("ami-123").build())).build());
        when(ec2Client.runInstances(any(RunInstancesRequest.class)))
                .thenReturn(RunInstancesResponse.builder().instances(Collections.singletonList(
                        Instance.builder().instanceId("i-aws-root").build())).build());

        RunVmRequest req = new RunVmRequest();
        req.setRegionId("us-east-1");
        req.setInstanceType("m6i.large");
        req.setImageId("ami-123");
        req.setCount(1);
        req.setSystemDiskGb(50);

        provider.runInstances(cred, req, "cpa-op-root-fallback");

        ArgumentCaptor<RunInstancesRequest> cap = ArgumentCaptor.forClass(RunInstancesRequest.class);
        verify(ec2Client).runInstances(cap.capture());
        assertThat(cap.getValue().blockDeviceMappings().get(0).deviceName()).isEqualTo("/dev/sda1");
    }

    @Test
    public void listsImagesFollowingNextTokenUntilExhausted() {
        when(ec2Client.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(DescribeImagesResponse.builder().nextToken("img-tok-2").images(Collections.singletonList(
                        software.amazon.awssdk.services.ec2.model.Image.builder()
                                .imageId("ami-page1").name("ubuntu-a").build())).build())
                .thenReturn(DescribeImagesResponse.builder().images(Collections.singletonList(
                        software.amazon.awssdk.services.ec2.model.Image.builder()
                                .imageId("ami-page2").name("ubuntu-b").build())).build());

        List<Image> imgs = provider.listImages(cred, "us-east-1", null);
        assertThat(imgs).extracting(Image::getImageId).containsExactly("ami-page1", "ami-page2");
        verify(ec2Client, times(2)).describeImages(any(DescribeImagesRequest.class));
    }

    @Test
    public void listsVpcsAndSubnetsFollowingNextTokenUntilExhausted() {
        when(ec2Client.describeVpcs(any(DescribeVpcsRequest.class)))
                .thenReturn(DescribeVpcsResponse.builder().nextToken("vpc-tok-2").vpcs(Collections.singletonList(
                        Vpc.builder().vpcId("vpc-page1").cidrBlock("10.0.0.0/16").build())).build())
                .thenReturn(DescribeVpcsResponse.builder().vpcs(Collections.singletonList(
                        Vpc.builder().vpcId("vpc-page2").cidrBlock("10.1.0.0/16").build())).build());
        assertThat(provider.listVpcs(cred, "us-east-1", null)).extracting("vpcId")
                .containsExactly("vpc-page1", "vpc-page2");
        verify(ec2Client, times(2)).describeVpcs(any(DescribeVpcsRequest.class));

        when(ec2Client.describeSubnets(any(DescribeSubnetsRequest.class)))
                .thenReturn(DescribeSubnetsResponse.builder().nextToken("sub-tok-2").subnets(Collections.singletonList(
                        Subnet.builder().subnetId("subnet-page1").vpcId("vpc-page1").build())).build())
                .thenReturn(DescribeSubnetsResponse.builder().subnets(Collections.singletonList(
                        Subnet.builder().subnetId("subnet-page2").vpcId("vpc-page1").build())).build());
        assertThat(provider.listSubnets(cred, "us-east-1", "vpc-page1", null)).extracting("subnetId")
                .containsExactly("subnet-page1", "subnet-page2");
        verify(ec2Client, times(2)).describeSubnets(any(DescribeSubnetsRequest.class));
    }

    @Test
    public void queriesInstanceIdsAndPrivateIpsWithSeparateFilters() {
        List<String> ids = new ArrayList<String>(120);
        List<String> ips = new ArrayList<String>(120);
        for (int i = 0; i < 120; i++) {
            ids.add("i-union-" + i);
            ips.add("192.0.2." + (i + 1));
        }
        when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(DescribeInstancesResponse.builder().reservations(Reservation.builder().instances(
                        Instance.builder().instanceId("i-union-id").state(InstanceState.builder().name("running").build()).build())
                        .build()).build())
                .thenReturn(DescribeInstancesResponse.builder().reservations(Reservation.builder().instances(
                        Instance.builder().instanceId("i-union-id2").state(InstanceState.builder().name("running").build()).build())
                        .build()).build())
                .thenReturn(DescribeInstancesResponse.builder().reservations(Reservation.builder().instances(
                        Instance.builder().instanceId("i-union-ip").state(InstanceState.builder().name("running").build()).build())
                        .build()).build())
                .thenReturn(DescribeInstancesResponse.builder().reservations(Reservation.builder().instances(
                        Instance.builder().instanceId("i-union-ip2").state(InstanceState.builder().name("running").build()).build())
                        .build()).build());

        VmFilter filter = new VmFilter();
        filter.setInstanceIds(ids);
        filter.setPrivateIps(ips);
        List<VmInstance> result = provider.listInstances(cred, "us-east-1", filter);
        assertThat(result).extracting(VmInstance::getInstanceId)
                .containsExactly("i-union-id", "i-union-id2", "i-union-ip", "i-union-ip2");

        ArgumentCaptor<DescribeInstancesRequest> descCap = ArgumentCaptor.forClass(DescribeInstancesRequest.class);
        verify(ec2Client, times(4)).describeInstances(descCap.capture());
        for (DescribeInstancesRequest sent : descCap.getAllValues()) {
            boolean hasIdFilter = sent.filters().stream().anyMatch(f -> "instance-id".equals(f.name()));
            boolean hasIpFilter = sent.filters().stream().anyMatch(f -> "private-ip-address".equals(f.name()));
            assertThat(hasIdFilter && hasIpFilter).isFalse();
        }
    }

    @Test
    public void warnsWhenInstanceListPageCapIsReached() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AwsCloudProvider.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            when(ec2Client.describeInstances(any(DescribeInstancesRequest.class)))
                    .thenReturn(DescribeInstancesResponse.builder().nextToken("always-more")
                            .reservations(Reservation.builder().instances(Instance.builder()
                                    .instanceId("i-cap").state(InstanceState.builder().name("running").build()).build())
                                    .build()).build());
            provider.listInstances(cred, "us-east-1", null);
            assertThat(appender.list).anyMatch(e -> e.getLevel().toString().equals("WARN")
                    && e.getFormattedMessage().contains("DescribeInstances"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static Ec2Exception ec2Exception(String code, String msg, int statusCode) {
        return (Ec2Exception) Ec2Exception.builder()
                .statusCode(statusCode)
                .requestId("aws-req-1")
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).errorMessage(msg).build())
                .build();
    }
}
