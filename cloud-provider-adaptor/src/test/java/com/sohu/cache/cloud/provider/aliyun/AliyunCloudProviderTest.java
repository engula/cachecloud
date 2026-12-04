package com.sohu.cache.cloud.provider.aliyun;

import com.aliyun.ecs20140526.models.AuthorizeSecurityGroupRequest;
import com.aliyun.teaopenapi.models.OpenApiRequest;
import com.aliyun.teaopenapi.models.Params;
import com.aliyun.teautil.models.RuntimeOptions;
import com.aliyun.ecs20140526.models.CreateSecurityGroupRequest;
import com.aliyun.ecs20140526.models.CreateSecurityGroupResponse;
import com.aliyun.ecs20140526.models.CreateSecurityGroupResponseBody;
import com.aliyun.ecs20140526.models.DeleteInstanceRequest;
import com.aliyun.ecs20140526.models.DescribeAvailableResourceRequest;
import com.aliyun.ecs20140526.models.DescribeAvailableResourceResponse;
import com.aliyun.ecs20140526.models.DescribeAvailableResourceResponseBody;
import com.aliyun.ecs20140526.models.DescribeImagesRequest;
import com.aliyun.ecs20140526.models.DescribeImagesResponse;
import com.aliyun.ecs20140526.models.DescribeImagesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesRequest;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesResponse;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstancesRequest;
import com.aliyun.ecs20140526.models.DescribeInstancesResponse;
import com.aliyun.ecs20140526.models.DescribeInstancesResponseBody;
import com.aliyun.ecs20140526.models.DescribeKeyPairsRequest;
import com.aliyun.ecs20140526.models.DescribeKeyPairsResponse;
import com.aliyun.ecs20140526.models.DescribeKeyPairsResponseBody;
import com.aliyun.ecs20140526.models.DescribeRegionsRequest;
import com.aliyun.ecs20140526.models.DescribeRegionsResponse;
import com.aliyun.ecs20140526.models.DescribeRegionsResponseBody;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupAttributeRequest;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupAttributeResponse;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupAttributeResponseBody;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupsRequest;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupsResponse;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupsResponseBody;
import com.aliyun.ecs20140526.models.DescribeZonesRequest;
import com.aliyun.ecs20140526.models.DescribeZonesResponse;
import com.aliyun.ecs20140526.models.DescribeZonesResponseBody;
import com.aliyun.ecs20140526.models.ImportKeyPairRequest;
import com.aliyun.ecs20140526.models.ImportKeyPairResponse;
import com.aliyun.ecs20140526.models.ImportKeyPairResponseBody;
import com.aliyun.ecs20140526.models.RebootInstanceRequest;
import com.aliyun.ecs20140526.models.RunInstancesRequest;
import com.aliyun.ecs20140526.models.RunInstancesResponse;
import com.aliyun.ecs20140526.models.RunInstancesResponseBody;
import com.aliyun.ecs20140526.models.StartInstanceRequest;
import com.aliyun.ecs20140526.models.StopInstanceRequest;
import com.aliyun.sts20150401.models.GetCallerIdentityResponse;
import com.aliyun.sts20150401.models.GetCallerIdentityResponseBody;
import com.aliyun.tea.TeaException;
import com.aliyun.tea.TeaUnretryableException;
import com.aliyun.vpc20160428.models.CreateVSwitchRequest;
import com.aliyun.vpc20160428.models.CreateVSwitchResponse;
import com.aliyun.vpc20160428.models.CreateVSwitchResponseBody;
import com.aliyun.vpc20160428.models.CreateVpcRequest;
import com.aliyun.vpc20160428.models.CreateVpcResponse;
import com.aliyun.vpc20160428.models.CreateVpcResponseBody;
import com.aliyun.vpc20160428.models.DeleteVSwitchRequest;
import com.aliyun.vpc20160428.models.DeleteVpcRequest;
import com.aliyun.vpc20160428.models.DescribeVSwitchesRequest;
import com.aliyun.vpc20160428.models.DescribeVSwitchesResponse;
import com.aliyun.vpc20160428.models.DescribeVSwitchesResponseBody;
import com.aliyun.vpc20160428.models.DescribeVpcsRequest;
import com.aliyun.vpc20160428.models.DescribeVpcsResponse;
import com.aliyun.vpc20160428.models.DescribeVpcsResponseBody;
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
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AliyunCloudProvider 单元测试（全 Mock SDK 客户端）：
 * 覆盖 STS/回退校验、可用区规格、VPC/vSwitch、安全组幂等授权、SSH 密钥对复用与版本后缀防覆盖、
 * RunInstances 显式凭据规则（KeyPairName vs 一次性随机 Password）、启停删与限流异常映射
 */
public class AliyunCloudProviderTest {

    private AliyunClientFactory clientFactory;
    private com.aliyun.ecs20140526.Client ecsClient;
    private com.aliyun.vpc20160428.Client vpcClient;
    private com.aliyun.sts20150401.Client stsClient;
    private AliyunCloudProvider provider;
    private CloudCredential cred;

    @Before
    public void setUp() {
        clientFactory = mock(AliyunClientFactory.class);
        ecsClient = mock(com.aliyun.ecs20140526.Client.class);
        vpcClient = mock(com.aliyun.vpc20160428.Client.class);
        stsClient = mock(com.aliyun.sts20150401.Client.class);
        when(clientFactory.ecsClient(any(CloudCredential.class), anyString())).thenReturn(ecsClient);
        when(clientFactory.vpcClient(any(CloudCredential.class), anyString())).thenReturn(vpcClient);
        when(clientFactory.stsClient(any(CloudCredential.class))).thenReturn(stsClient);

        provider = new AliyunCloudProvider(clientFactory);
        cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("aliyun");
        cred.setAuthType(CredentialAuthType.AK_SK);
    }

    @Test
    public void verifyCredentialUsesStsAndFallsBackToDescribeRegionsOnNonAuthStsError() throws Exception {
        GetCallerIdentityResponse okResp = new GetCallerIdentityResponse()
                .setBody(new GetCallerIdentityResponseBody()
                        .setAccountId("1234567890123456")
                        .setUserId("u-1")
                        .setArn("acs:ram::1234567890123456:user/cachecloud"));
        when(stsClient.getCallerIdentity()).thenReturn(okResp);

        CallerIdentity id = provider.verifyCredential(cred);
        assertThat(id.getAccountId()).isEqualTo("1234567890123456");
        assertThat(id.getArn()).contains("cachecloud");

        // STS 非鉴权失败（如无 STS 权限）-> 回退 DescribeRegions 成功
        TeaException stsNoPerm = teaException("NoPermission", "No STS permission", "req-sts-1");
        when(stsClient.getCallerIdentity()).thenThrow(stsNoPerm);
        when(ecsClient.describeRegions(any(DescribeRegionsRequest.class))).thenReturn(new DescribeRegionsResponse());
        CallerIdentity fallback = provider.verifyCredential(cred);
        assertThat(fallback).isNotNull();

        // STS 明确鉴权失败（InvalidAccessKeyId）-> 不回退直接抛出 422 ProviderException
        TeaException authErr = teaException("InvalidAccessKeyId.NotFound", "AK invalid", "req-sts-2");
        org.mockito.Mockito.doThrow(authErr).when(stsClient).getCallerIdentity();
        assertThatThrownBy(() -> provider.verifyCredential(cred))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "InvalidAccessKeyId.NotFound".equals(((ProviderException) e).getProviderErrorCode())
                        && !((ProviderException) e).isThrottling());
    }

    @Test
    public void listInstanceSpecsForZoneFiltersByDescribeAvailableResource() throws Exception {
        DescribeAvailableResourceResponse availResp = new DescribeAvailableResourceResponse()
                .setBody(new DescribeAvailableResourceResponseBody()
                        .setAvailableZones(new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZones()
                                .setAvailableZone(Collections.singletonList(
                                        new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZone()
                                                .setAvailableResources(new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResources()
                                                        .setAvailableResource(Collections.singletonList(
                                                                new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResourcesAvailableResource()
                                                                        .setSupportedResources(new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResourcesAvailableResourceSupportedResources()
                                                                                .setSupportedResource(Arrays.asList(
                                                                                        new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResourcesAvailableResourceSupportedResourcesSupportedResource()
                                                                                                .setValue("ecs.g7.large").setStatus("Available").setStatusCategory("WithStock"),
                                                                                        new DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResourcesAvailableResourceSupportedResourcesSupportedResource()
                                                                                                .setValue("ecs.g7.soldout").setStatus("Available").setStatusCategory("WithoutStock")
                                                                                ))))))))));
        when(ecsClient.describeAvailableResource(any(DescribeAvailableResourceRequest.class))).thenReturn(availResp);

        DescribeInstanceTypesResponse typesResp = new DescribeInstanceTypesResponse()
                .setBody(new DescribeInstanceTypesResponseBody()
                        .setInstanceTypes(new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypes()
                                .setInstanceType(Collections.singletonList(
                                        new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType()
                                                .setInstanceTypeId("ecs.g7.large")
                                                .setInstanceTypeFamily("ecs.g7")
                                                .setCpuCoreCount(2)
                                                .setMemorySize(8.0f)
                                                .setCpuArchitecture("X86")))));
        when(ecsClient.describeInstanceTypes(any(DescribeInstanceTypesRequest.class))).thenReturn(typesResp);

        List<InstanceSpec> specs = provider.listInstanceSpecs(cred, "cn-hangzhou", "cn-hangzhou-h");
        assertThat(specs).hasSize(1);
        assertThat(specs.get(0).getInstanceType()).isEqualTo("ecs.g7.large");
        assertThat(specs.get(0).isAvailableInZone()).isTrue();

        ArgumentCaptor<DescribeInstanceTypesRequest> cap = ArgumentCaptor.forClass(DescribeInstanceTypesRequest.class);
        verify(ecsClient).describeInstanceTypes(cap.capture());
        assertThat(cap.getValue().getInstanceTypes()).containsExactly("ecs.g7.large");
    }

    @Test
    public void ensureSecurityGroupIsIdempotentAndAuthorizesOnlyMissingIngressRules() throws Exception {
        when(ecsClient.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(new DescribeSecurityGroupsResponse().setBody(new DescribeSecurityGroupsResponseBody()));
        when(ecsClient.createSecurityGroup(any(CreateSecurityGroupRequest.class)))
                .thenReturn(new CreateSecurityGroupResponse()
                        .setBody(new CreateSecurityGroupResponseBody().setSecurityGroupId("sg-bp1")));

        // 已有 10.0.0.1/32 tcp 22/22 规则，不应重复授权
        DescribeSecurityGroupAttributeResponse attrResp = new DescribeSecurityGroupAttributeResponse()
                .setBody(new DescribeSecurityGroupAttributeResponseBody()
                        .setPermissions(new DescribeSecurityGroupAttributeResponseBody.DescribeSecurityGroupAttributeResponseBodyPermissions()
                                .setPermission(Collections.singletonList(
                                        new DescribeSecurityGroupAttributeResponseBody.DescribeSecurityGroupAttributeResponseBodyPermissionsPermission()
                                                .setIpProtocol("tcp")
                                                .setPortRange("22/22")
                                                .setSourceCidrIp("10.0.0.1/32")
                                                .setPolicy("Accept")))));
        when(ecsClient.describeSecurityGroupAttribute(any(DescribeSecurityGroupAttributeRequest.class))).thenReturn(attrResp);

        SecurityGroupSpec spec = new SecurityGroupSpec(
                "cachecloud-redis-sg",
                Collections.singletonList("10.0.0.1/32"),
                Collections.singletonList("10.0.0.1/32"),
                Collections.singletonList("10.0.1.0/24"));

        String sgId = provider.ensureSecurityGroup(cred, "cn-hangzhou", "vpc-bp1", spec);
        assertThat(sgId).isEqualTo("sg-bp1");

        ArgumentCaptor<AuthorizeSecurityGroupRequest> authCap = ArgumentCaptor.forClass(AuthorizeSecurityGroupRequest.class);
        // 跳过已存在的 SSH 规则，仅授权 Redis(6379/65535) 和 子网内互通(all -1/-1) 共 2 条
        verify(ecsClient, times(2)).authorizeSecurityGroup(authCap.capture());
        assertThat(authCap.getAllValues()).extracting(AuthorizeSecurityGroupRequest::getPortRange)
                .containsExactlyInAnyOrder("6379/65535", "-1/-1");
    }

    @Test
    public void ensureSecurityGroupAuthorizesOneIntraRulePerSubnetCidr() throws Exception {
        when(ecsClient.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(new DescribeSecurityGroupsResponse().setBody(new DescribeSecurityGroupsResponseBody()));
        when(ecsClient.createSecurityGroup(any(CreateSecurityGroupRequest.class)))
                .thenReturn(new CreateSecurityGroupResponse()
                        .setBody(new CreateSecurityGroupResponseBody().setSecurityGroupId("sg-bp1")));
        when(ecsClient.describeSecurityGroupAttribute(any(DescribeSecurityGroupAttributeRequest.class)))
                .thenReturn(new DescribeSecurityGroupAttributeResponse()
                        .setBody(new DescribeSecurityGroupAttributeResponseBody()));

        SecurityGroupSpec spec = new SecurityGroupSpec("cachecloud-redis-sg",
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Arrays.asList("10.0.1.0/24", "10.0.2.0/24"));

        provider.ensureSecurityGroup(cred, "cn-hangzhou", "vpc-bp1", spec);

        ArgumentCaptor<AuthorizeSecurityGroupRequest> authCap = ArgumentCaptor.forClass(AuthorizeSecurityGroupRequest.class);
        // 每个子网一条「放通全部」规则，缺一条副本就无法与主节点通信
        verify(ecsClient, times(2)).authorizeSecurityGroup(authCap.capture());
        assertThat(authCap.getAllValues()).extracting(AuthorizeSecurityGroupRequest::getSourceCidrIp)
                .containsExactly("10.0.1.0/24", "10.0.2.0/24");
        assertThat(authCap.getAllValues()).extracting(AuthorizeSecurityGroupRequest::getPortRange)
                .containsExactly("-1/-1", "-1/-1");
    }

    @Test
    public void ensureSshKeyPairReusesMatchingFingerprintAndVersionsOnCollisionWithoutOverwriting() throws Exception {
        String pubKey = "ssh-rsa " + Base64.getEncoder().encodeToString("unit-test-rsa-key-body".getBytes(StandardCharsets.UTF_8)) + " ops@cachecloud";
        String expectedMd5 = AliyunCloudProvider.sshPublicKeyMd5Hex(pubKey);

        // 1. 同名且指纹匹配 -> 直接复用不导入
        DescribeKeyPairsResponse matchResp = new DescribeKeyPairsResponse()
                .setBody(new DescribeKeyPairsResponseBody()
                        .setKeyPairs(new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairs()
                                .setKeyPair(Collections.singletonList(
                                        new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair()
                                                .setKeyPairName("cachecloud-web")
                                                .setKeyPairFingerPrint(expectedMd5)))));
        when(ecsClient.describeKeyPairs(any(DescribeKeyPairsRequest.class))).thenReturn(matchResp);

        SshKeyPairRef reused = provider.ensureSshKeyPair(cred, "cn-hangzhou", "cachecloud-web", pubKey);
        assertThat(reused.getName()).isEqualTo("cachecloud-web");
        assertThat(reused.isImported()).isFalse();
        verify(ecsClient, never()).importKeyPair(any(ImportKeyPairRequest.class));

        // 2. 同名但指纹不同 -> 派生 cachecloud-web-<fp8> 并导入，绝不覆盖旧密钥
        DescribeKeyPairsResponse conflictResp = new DescribeKeyPairsResponse()
                .setBody(new DescribeKeyPairsResponseBody()
                        .setKeyPairs(new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairs()
                                .setKeyPair(Collections.singletonList(
                                        new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair()
                                                .setKeyPairName("cachecloud-web")
                                                .setKeyPairFingerPrint("00000000000000000000000000000000")))));
        when(ecsClient.describeKeyPairs(any(DescribeKeyPairsRequest.class)))
                .thenReturn(conflictResp)
                .thenReturn(new DescribeKeyPairsResponse().setBody(new DescribeKeyPairsResponseBody()));
        when(ecsClient.importKeyPair(any(ImportKeyPairRequest.class)))
                .thenReturn(new ImportKeyPairResponse().setBody(new ImportKeyPairResponseBody().setKeyPairFingerPrint(expectedMd5)));

        SshKeyPairRef versioned = provider.ensureSshKeyPair(cred, "cn-hangzhou", "cachecloud-web", pubKey);
        assertThat(versioned.getName()).startsWith("cachecloud-web-");
        assertThat(versioned.getName()).isNotEqualTo("cachecloud-web");
        assertThat(versioned.isImported()).isTrue();
    }

    @Test
    public void runInstancesAppliesKeyPairOrDiscardedRandomPasswordAndLifecycleMethodsWork() throws Exception {
        when(ecsClient.runInstances(any(RunInstancesRequest.class)))
                .thenReturn(new RunInstancesResponse()
                        .setBody(new RunInstancesResponseBody()
                                .setInstanceIdSets(new RunInstancesResponseBody.RunInstancesResponseBodyInstanceIdSets()
                                        .setInstanceIdSet(Arrays.asList("i-bp1", "i-bp2")))));

        // 1. 绑定 KeyPairName（不传 Password）
        RunVmRequest withKey = new RunVmRequest();
        withKey.setRegionId("cn-hangzhou");
        withKey.setZoneId("cn-hangzhou-h");
        withKey.setSubnetId("vsw-bp1");
        withKey.setSecurityGroupId("sg-bp1");
        withKey.setInstanceType("ecs.g7.large");
        withKey.setImageId("ubuntu_22_04");
        withKey.setCount(2);
        withKey.setNamePrefix("redis-node-");
        withKey.setSystemDiskGb(40);
        withKey.setDataDiskGb(100);
        withKey.setAssignPublicIp(true);
        withKey.setSshKeyPairName("cachecloud-web");
        withKey.setUserData("I2Nsb3VkLWNvbmZpZw==");
        Map<String, String> tags = new LinkedHashMap<String, String>();
        tags.put("cpa:zone", "cn-hangzhou-h");
        tags.put("cpa:role", "primary");
        withKey.setTags(tags);

        List<String> ids = provider.runInstances(cred, withKey, "cpa-op-1-g1-cn-hangzhou-h-PRIMARY");
        assertThat(ids).containsExactly("i-bp1", "i-bp2");

        ArgumentCaptor<RunInstancesRequest> runCap = ArgumentCaptor.forClass(RunInstancesRequest.class);
        verify(ecsClient).runInstances(runCap.capture());
        RunInstancesRequest sent1 = runCap.getValue();
        assertThat(sent1.getKeyPairName()).isEqualTo("cachecloud-web");
        assertThat(sent1.getPassword()).isNull();
        assertThat(sent1.getSystemDisk().getSize()).isEqualTo("40");
        assertThat(sent1.getDataDisk()).hasSize(1);
        assertThat(sent1.getDataDisk().get(0).getSize()).isEqualTo(100);
        assertThat(sent1.getInternetMaxBandwidthOut()).isEqualTo(5);
        assertThat(sent1.getUserData()).isEqualTo("I2Nsb3VkLWNvbmZpZw==");
        assertThat(sent1.getClientToken()).isEqualTo("cpa-op-1-g1-cn-hangzhou-h-PRIMARY");
        assertThat(sent1.getUniqueSuffix()).isTrue();
        assertThat(sent1.getTag()).hasSize(2);

        // 2. 无 KeyPairName 时按阿里云显式凭据规则生成 24 位随机复杂密码
        RunVmRequest noKey = new RunVmRequest();
        noKey.setRegionId("cn-hangzhou");
        noKey.setZoneId("cn-hangzhou-h");
        noKey.setSubnetId("vsw-bp1");
        noKey.setSecurityGroupId("sg-bp1");
        noKey.setInstanceType("ecs.g7.large");
        noKey.setImageId("ubuntu_22_04");
        noKey.setCount(1);
        provider.runInstances(cred, noKey, "cpa-op-2-g1");

        ArgumentCaptor<RunInstancesRequest> runCap2 = ArgumentCaptor.forClass(RunInstancesRequest.class);
        verify(ecsClient, times(2)).runInstances(runCap2.capture());
        RunInstancesRequest sent2 = runCap2.getAllValues().get(1);
        assertThat(sent2.getKeyPairName()).isNull();
        assertThat(sent2.getPassword()).hasSize(24);
        assertThat(sent2.getPassword()).matches(".*[A-Z].*");
        assertThat(sent2.getPassword()).matches(".*[a-z].*");
        assertThat(sent2.getPassword()).matches(".*[0-9].*");
        assertThat(sent2.getPassword()).matches(".*[!@#%^&*_\\-+=].*");

        // 3. 启停/重启/销毁与 VPC/vSwitch 创建
        provider.startInstance(cred, "cn-hangzhou", "i-bp1");
        verify(ecsClient).startInstance(any(StartInstanceRequest.class));

        provider.stopInstance(cred, "cn-hangzhou", "i-bp1", true);
        ArgumentCaptor<StopInstanceRequest> stopCap = ArgumentCaptor.forClass(StopInstanceRequest.class);
        verify(ecsClient).stopInstance(stopCap.capture());
        assertThat(stopCap.getValue().getForceStop()).isTrue();
        assertThat(stopCap.getValue().getStoppedMode()).isEqualTo("StopCharging");

        provider.rebootInstance(cred, "cn-hangzhou", "i-bp1", false);
        verify(ecsClient).rebootInstance(any(RebootInstanceRequest.class));

        provider.deleteInstance(cred, "cn-hangzhou", "i-bp1", true, true);
        ArgumentCaptor<DeleteInstanceRequest> delCap = ArgumentCaptor.forClass(DeleteInstanceRequest.class);
        verify(ecsClient).deleteInstance(delCap.capture());
        assertThat(delCap.getValue().getForce()).isTrue();

        when(vpcClient.createVpc(any(CreateVpcRequest.class)))
                .thenReturn(new CreateVpcResponse().setBody(new CreateVpcResponseBody().setVpcId("vpc-new")));
        when(vpcClient.createVSwitch(any(CreateVSwitchRequest.class)))
                .thenReturn(new CreateVSwitchResponse().setBody(new CreateVSwitchResponseBody().setVSwitchId("vsw-new")));
        assertThat(provider.createVpc(cred, "cn-hangzhou", "my-vpc", "10.0.0.0/16", "desc")).isEqualTo("vpc-new");
        assertThat(provider.createSubnet(cred, "cn-hangzhou", "cn-hangzhou-h", "vpc-new", "sub-h", "10.0.1.0/24"))
                .isEqualTo("vsw-new");
    }

    @Test
    public void deleteInstanceForwardsReleaseDisksAndForceFlags() throws Exception {
        // releaseDisks=true：走 SDK 生成方法，Force 原样透传
        provider.deleteInstance(cred, "cn-hangzhou", "i-bp1", true, false);

        ArgumentCaptor<DeleteInstanceRequest> delCap = ArgumentCaptor.forClass(DeleteInstanceRequest.class);
        verify(ecsClient).deleteInstance(delCap.capture());
        assertThat(delCap.getValue().getForce()).isFalse();

        // releaseDisks=false：SDK 模型没有 DeleteWithDisks，必须以 OpenAPI RPC 参数下发
        provider.deleteInstance(cred, "cn-hangzhou", "i-bp2", false, true);

        ArgumentCaptor<OpenApiRequest> reqCap = ArgumentCaptor.forClass(OpenApiRequest.class);
        verify(ecsClient).callApi(any(Params.class), reqCap.capture(), any(RuntimeOptions.class));
        assertThat(reqCap.getValue().getQuery()).containsEntry("InstanceId", "i-bp2");
        assertThat(reqCap.getValue().getQuery()).containsEntry("DeleteWithDisks", "false");
        assertThat(reqCap.getValue().getQuery()).containsEntry("Force", "true");
    }

    @Test
    public void mapsStoppingInstanceToTerminatingWhenFilterCarriesDeleteAction() throws Exception {
        when(ecsClient.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(new DescribeInstancesResponse().setBody(new DescribeInstancesResponseBody()
                        .setInstances(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstances()
                                .setInstance(Collections.singletonList(
                                        new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance()
                                                .setInstanceId("i-stopping")
                                                .setStatus("Stopping")
                                                .setRegionId("cn-hangzhou"))))));

        VmFilter filter = new VmFilter();
        filter.setInstanceIds(Collections.singletonList("i-stopping"));
        filter.setAction(OperationAction.DELETE_VM);

        List<VmInstance> listed = provider.listInstances(cred, "cn-hangzhou", filter);

        assertThat(listed).extracting(VmInstance::getStatus).containsExactly(VmStatus.TERMINATING);
    }

    @Test
    public void translatesThrottlingTeaExceptionWithThrottlingTrueAndRequestId() throws Exception {
        when(ecsClient.describeInstances(any(DescribeInstancesRequest.class)))
                .thenThrow(teaException("Throttling.User", "Request was denied due to user flow control", "req-thr-99"));

        assertThatThrownBy(() -> provider.listInstances(cred, "cn-hangzhou", null))
                .isInstanceOf(ProviderException.class)
                .matches(e -> {
                    ProviderException pe = (ProviderException) e;
                    return "aliyun".equals(pe.getProviderCode())
                            && "Throttling.User".equals(pe.getProviderErrorCode())
                            && "req-thr-99".equals(pe.getProviderRequestId())
                            && pe.isThrottling();
                });

        // getInstance 找不到返回 null
        when(ecsClient.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(new DescribeInstancesResponse().setBody(new DescribeInstancesResponseBody()));
        VmInstance missing = provider.getInstance(cred, "cn-hangzhou", "i-gone");
        assertThat(missing).isNull();

        // TeaUnretryableException -> ProviderException(NetworkError)
        org.mockito.Mockito.doThrow(new TeaUnretryableException()).when(ecsClient)
                .describeRegions(any(DescribeRegionsRequest.class));
        assertThatThrownBy(() -> provider.listRegions(cred))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "NetworkError".equals(((ProviderException) e).getProviderErrorCode()));

        // Forbidden.AccessKeyDisabled 为硬鉴权错误，不得回退 DescribeRegions
        org.mockito.Mockito.doThrow(teaException("Forbidden.AccessKeyDisabled", "AK disabled", "req-fb"))
                .when(stsClient).getCallerIdentity();
        assertThatThrownBy(() -> provider.verifyCredential(cred))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "Forbidden.AccessKeyDisabled".equals(((ProviderException) e).getProviderErrorCode()));
    }

    @Test
    public void coversMetadataNetworkChunkedListInstancesAndHostNameSanitization() throws Exception {
        // 1. HostName 清洗（含下划线、连续点、单字符回退）
        assertThat(AliyunCloudProvider.sanitizeHostName("redis_node-", false)).isEqualTo("redis-node");
        assertThat(AliyunCloudProvider.sanitizeHostName("a..b..c.", true)).isEqualTo("a.b.c");
        assertThat(AliyunCloudProvider.sanitizeHostName("a-", false)).isEqualTo("cpa-vm");

        // 2. listRegions / listZones / listImages(osType 过滤) / listInstanceSpecs(NextToken 分页)
        when(ecsClient.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(new DescribeRegionsResponse().setBody(new DescribeRegionsResponseBody()
                        .setRegions(new DescribeRegionsResponseBody.DescribeRegionsResponseBodyRegions()
                                .setRegion(Collections.singletonList(
                                        new DescribeRegionsResponseBody.DescribeRegionsResponseBodyRegionsRegion()
                                                .setRegionId("cn-hangzhou").setLocalName("华东1"))))));
        List<Region> regions = provider.listRegions(cred);
        assertThat(regions).hasSize(1);
        assertThat(regions.get(0).getRegionId()).isEqualTo("cn-hangzhou");

        when(ecsClient.describeZones(any(DescribeZonesRequest.class)))
                .thenReturn(new DescribeZonesResponse().setBody(new DescribeZonesResponseBody()
                        .setZones(new DescribeZonesResponseBody.DescribeZonesResponseBodyZones()
                                .setZone(Collections.singletonList(
                                        new DescribeZonesResponseBody.DescribeZonesResponseBodyZonesZone()
                                                .setZoneId("cn-hangzhou-h").setLocalName("可用区H"))))));
        List<Zone> zones = provider.listZones(cred, "cn-hangzhou");
        assertThat(zones).hasSize(1);

        when(ecsClient.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(new DescribeImagesResponse().setBody(new DescribeImagesResponseBody()
                        .setImages(new DescribeImagesResponseBody.DescribeImagesResponseBodyImages()
                                .setImage(Arrays.asList(
                                        new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                                                .setImageId("img-ubuntu").setPlatform("Ubuntu").setArchitecture("x86_64"),
                                        new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                                                .setImageId("img-centos").setPlatform("CentOS").setArchitecture("x86_64"))))));
        List<Image> ubuntuImgs = provider.listImages(cred, "cn-hangzhou", "ubuntu");
        assertThat(ubuntuImgs).extracting(Image::getImageId).containsExactly("img-ubuntu");

        when(ecsClient.describeInstanceTypes(any(DescribeInstanceTypesRequest.class)))
                .thenReturn(new DescribeInstanceTypesResponse().setBody(new DescribeInstanceTypesResponseBody()
                        .setNextToken("tok-2")
                        .setInstanceTypes(new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypes()
                                .setInstanceType(Collections.singletonList(
                                        new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType()
                                                .setInstanceTypeId("ecs.g7.large").setCpuCoreCount(2).setMemorySize(8.0f))))))
                .thenReturn(new DescribeInstanceTypesResponse().setBody(new DescribeInstanceTypesResponseBody()
                        .setInstanceTypes(new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypes()
                                .setInstanceType(Collections.singletonList(
                                        new DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType()
                                                .setInstanceTypeId("ecs.r7.large").setCpuCoreCount(2).setMemorySize(16.0f))))));
        List<InstanceSpec> allSpecs = provider.listInstanceSpecs(cred, "cn-hangzhou", null);
        assertThat(allSpecs).extracting(InstanceSpec::getInstanceType).containsExactly("ecs.g7.large", "ecs.r7.large");

        // 3. listVpcs / deleteVpc / listSubnets / deleteSubnet
        when(vpcClient.describeVpcs(any(DescribeVpcsRequest.class)))
                .thenReturn(new DescribeVpcsResponse().setBody(new DescribeVpcsResponseBody()
                        .setVpcs(new DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcs()
                                .setVpc(Collections.singletonList(
                                        new DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc()
                                                .setVpcId("vpc-1").setVpcName("prod").setCidrBlock("10.0.0.0/16"))))));
        List<Vpc> vpcs = provider.listVpcs(cred, "cn-hangzhou", Collections.singletonList("vpc-1"));
        assertThat(vpcs).extracting(Vpc::getVpcId).containsExactly("vpc-1");
        provider.deleteVpc(cred, "cn-hangzhou", "vpc-1");
        verify(vpcClient).deleteVpc(any(DeleteVpcRequest.class));

        when(vpcClient.describeVSwitches(any(DescribeVSwitchesRequest.class)))
                .thenReturn(new DescribeVSwitchesResponse().setBody(new DescribeVSwitchesResponseBody()
                        .setVSwitches(new DescribeVSwitchesResponseBody.DescribeVSwitchesResponseBodyVSwitches()
                                .setVSwitch(Collections.singletonList(
                                        new DescribeVSwitchesResponseBody.DescribeVSwitchesResponseBodyVSwitchesVSwitch()
                                                .setVSwitchId("vsw-1").setVpcId("vpc-1").setZoneId("cn-hangzhou-h")
                                                .setCidrBlock("10.0.1.0/24").setAvailableIpAddressCount(200L))))));
        List<Subnet> subs = provider.listSubnets(cred, "cn-hangzhou", "vpc-1", "cn-hangzhou-h");
        assertThat(subs).extracting(Subnet::getSubnetId).containsExactly("vsw-1");
        provider.deleteSubnet(cred, "cn-hangzhou", "vsw-1");
        verify(vpcClient).deleteVSwitch(any(DeleteVSwitchRequest.class));

        // 4. listInstances >100 instanceIds 自动分 2 批调用并按 placementRole 过滤
        java.util.List<String> manyIds = new java.util.ArrayList<String>(120);
        for (int i = 0; i < 120; i++) {
            manyIds.add("i-batch-" + i);
        }
        DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance vmPrimary =
                new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance()
                        .setInstanceId("i-batch-0").setStatus("Running")
                        .setTags(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTags()
                                .setTag(Collections.singletonList(
                                        new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTagsTag()
                                                .setTagKey("cpa:role").setTagValue("primary"))));
        DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance vmReplica =
                new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance()
                        .setInstanceId("i-batch-105").setStatus("Running")
                        .setTags(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTags()
                                .setTag(Collections.singletonList(
                                        new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTagsTag()
                                                .setTagKey("cpa:role").setTagValue("replica"))));
        when(ecsClient.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(new DescribeInstancesResponse().setBody(new DescribeInstancesResponseBody()
                        .setInstances(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstances()
                                .setInstance(Collections.singletonList(vmPrimary)))))
                .thenReturn(new DescribeInstancesResponse().setBody(new DescribeInstancesResponseBody()
                        .setInstances(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstances()
                                .setInstance(Collections.singletonList(vmReplica)))));

        VmFilter f = new VmFilter();
        f.setInstanceIds(manyIds);
        f.setVpcId("vpc-1");
        f.setPlacementRole("PRIMARY");
        List<VmInstance> filtered = provider.listInstances(cred, "cn-hangzhou", f);
        assertThat(filtered).extracting(VmInstance::getInstanceId).containsExactly("i-batch-0");
        verify(ecsClient, times(2)).describeInstances(any(DescribeInstancesRequest.class));

        // 5. ensureSecurityGroup 复用已有安全组（不调用 createSecurityGroup）
        when(ecsClient.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(new DescribeSecurityGroupsResponse().setBody(new DescribeSecurityGroupsResponseBody()
                        .setSecurityGroups(new DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroups()
                                .setSecurityGroup(Collections.singletonList(
                                        new DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup()
                                                .setSecurityGroupId("sg-existing").setSecurityGroupName("cachecloud-redis-sg"))))));
        when(ecsClient.describeSecurityGroupAttribute(any(DescribeSecurityGroupAttributeRequest.class)))
                .thenReturn(new DescribeSecurityGroupAttributeResponse().setBody(new DescribeSecurityGroupAttributeResponseBody()));
        String reusedSg = provider.ensureSecurityGroup(cred, "cn-hangzhou", "vpc-1",
                new SecurityGroupSpec("cachecloud-redis-sg", Collections.<String>emptyList(), Collections.<String>emptyList(), null));
        assertThat(reusedSg).isEqualTo("sg-existing");
        verify(ecsClient, never()).createSecurityGroup(any(CreateSecurityGroupRequest.class));

        // 6. ensureSshKeyPair 不存在时直接以原名导入
        String pubKey = "ssh-rsa " + Base64.getEncoder().encodeToString("fresh-key".getBytes(StandardCharsets.UTF_8)) + " ops@cc";
        when(ecsClient.describeKeyPairs(any(DescribeKeyPairsRequest.class)))
                .thenReturn(new DescribeKeyPairsResponse().setBody(new DescribeKeyPairsResponseBody()));
        when(ecsClient.importKeyPair(any(ImportKeyPairRequest.class)))
                .thenReturn(new ImportKeyPairResponse().setBody(new ImportKeyPairResponseBody().setKeyPairFingerPrint("abc123")));
        SshKeyPairRef freshKp = provider.ensureSshKeyPair(cred, "cn-hangzhou", "cachecloud-web", pubKey);
        assertThat(freshKp.getName()).isEqualTo("cachecloud-web");
        assertThat(freshKp.isImported()).isTrue();
    }

    @Test
    public void passesRequestedOsTypeToDescribeImages() throws Exception {
        when(ecsClient.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(new DescribeImagesResponse().setBody(new DescribeImagesResponseBody()
                        .setImages(new DescribeImagesResponseBody.DescribeImagesResponseBodyImages()
                                .setImage(Arrays.asList(
                                        new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                                                .setImageId("img-ubuntu").setPlatform("Ubuntu"),
                                        new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                                                .setImageId("img-windows").setPlatform("Windows"))))));

        List<Image> windowsImgs = provider.listImages(cred, "cn-hangzhou", "windows");
        assertThat(windowsImgs).extracting(Image::getImageId).containsExactly("img-windows");

        ArgumentCaptor<DescribeImagesRequest> imgCap = ArgumentCaptor.forClass(DescribeImagesRequest.class);
        verify(ecsClient).describeImages(imgCap.capture());
        assertThat(imgCap.getValue().getOSType()).isEqualTo("windows");
    }

    @Test
    public void describesImagesWithoutHardcodedSystemOwnerAlias() throws Exception {
        when(ecsClient.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(new DescribeImagesResponse().setBody(new DescribeImagesResponseBody()
                        .setImages(new DescribeImagesResponseBody.DescribeImagesResponseBodyImages()
                                .setImage(Collections.singletonList(
                                        new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                                                .setImageId("img-custom")
                                                .setPlatform("Ubuntu"))))));

        List<Image> imgs = provider.listImages(cred, "cn-hangzhou", null);

        assertThat(imgs).extracting(Image::getImageId).containsExactly("img-custom");
        ArgumentCaptor<DescribeImagesRequest> imgCap = ArgumentCaptor.forClass(DescribeImagesRequest.class);
        verify(ecsClient).describeImages(imgCap.capture());
        // 不能硬编码 "system"：否则账号自建的私有镜像永远查不到
        assertThat(imgCap.getValue().getImageOwnerAlias()).isNull();
    }

    @Test
    public void describesImagesWithOwnerAliasFromCredentialExtra() throws Exception {
        when(ecsClient.describeImages(any(DescribeImagesRequest.class)))
                .thenReturn(new DescribeImagesResponse().setBody(new DescribeImagesResponseBody()));

        CloudCredential customCred = new CloudCredential();
        customCred.setId(2L);
        customCred.setProviderCode("aliyun");
        customCred.setAuthType(CredentialAuthType.AK_SK);
        Map<String, Object> extra = new LinkedHashMap<String, Object>();
        extra.put("imageOwnerAlias", "my-alias");
        customCred.setExtra(extra);

        provider.listImages(customCred, "cn-hangzhou", null);

        ArgumentCaptor<DescribeImagesRequest> imgCap = ArgumentCaptor.forClass(DescribeImagesRequest.class);
        verify(ecsClient).describeImages(imgCap.capture());
        assertThat(imgCap.getValue().getImageOwnerAlias()).isEqualTo("my-alias");
    }

    @Test
    public void warnsWhenImagePageCapIsReached() throws Exception {
        // 镜像页数上限可配置，达到上限时告警而不是静默截断
        AliyunCloudProvider cappedProvider = new AliyunCloudProvider(clientFactory, 2);
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AliyunCloudProvider.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            when(ecsClient.describeImages(any(DescribeImagesRequest.class)))
                    .thenReturn(new DescribeImagesResponse().setBody(new DescribeImagesResponseBody()
                            .setImages(new DescribeImagesResponseBody.DescribeImagesResponseBodyImages()
                                    .setImage(Collections.nCopies(100,
                                            new DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage()
                                                    .setImageId("img-full").setPlatform("Ubuntu"))))));
            List<Image> capped = cappedProvider.listImages(cred, "cn-hangzhou", null);
            assertThat(capped).hasSize(200);
            verify(ecsClient, times(2)).describeImages(any(DescribeImagesRequest.class));
            assertThat(appender.list).anyMatch(e -> e.getLevel().toString().equals("WARN")
                    && e.getFormattedMessage().contains("DescribeImages"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    public void chunksInstanceIdsAndPrivateIpsIndependently() throws Exception {
        java.util.List<String> manyIds = new java.util.ArrayList<String>(120);
        java.util.List<String> manyIps = new java.util.ArrayList<String>(120);
        for (int i = 0; i < 120; i++) {
            manyIds.add("i-mix-" + i);
            manyIps.add("192.0.2." + (i + 1));
        }
        when(ecsClient.describeInstances(any(DescribeInstancesRequest.class)))
                .thenReturn(new DescribeInstancesResponse().setBody(new DescribeInstancesResponseBody()
                        .setInstances(new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstances()
                                .setInstance(Collections.singletonList(
                                        new DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance()
                                                .setInstanceId("i-mix-0").setStatus("Running"))))));

        VmFilter f = new VmFilter();
        f.setInstanceIds(manyIds);
        f.setPrivateIps(manyIps);
        provider.listInstances(cred, "cn-hangzhou", f);

        ArgumentCaptor<DescribeInstancesRequest> cap = ArgumentCaptor.forClass(DescribeInstancesRequest.class);
        verify(ecsClient, times(4)).describeInstances(cap.capture());
        for (DescribeInstancesRequest sent : cap.getAllValues()) {
            assertThat(sent.getInstanceIds() == null || sent.getPrivateIpAddresses() == null).isTrue();
            assertThat(jsonArraySize(sent.getInstanceIds())).isLessThanOrEqualTo(100);
            assertThat(jsonArraySize(sent.getPrivateIpAddresses())).isLessThanOrEqualTo(100);
        }
    }

    @Test
    public void rejectsNullKeyPairName() {
        assertThatThrownBy(() -> provider.ensureSshKeyPair(cred, "cn-hangzhou", null, "ssh-rsa AAAA"))
                .isInstanceOf(com.sohu.cache.cloud.common.CpaException.class);
    }

    @Test
    public void scansAllSecurityGroupPagesBeforeCreatingDuplicate() throws Exception {
        DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup other =
                new DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup()
                        .setSecurityGroupId("sg-other").setSecurityGroupName("other-sg");
        DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup target =
                new DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup()
                        .setSecurityGroupId("sg-page2").setSecurityGroupName("cachecloud-redis-sg");
        when(ecsClient.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(new DescribeSecurityGroupsResponse().setBody(new DescribeSecurityGroupsResponseBody()
                        .setSecurityGroups(new DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroups()
                                .setSecurityGroup(Collections.nCopies(50, other)))))
                .thenReturn(new DescribeSecurityGroupsResponse().setBody(new DescribeSecurityGroupsResponseBody()
                        .setSecurityGroups(new DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroups()
                                .setSecurityGroup(Collections.singletonList(target)))));
        when(ecsClient.describeSecurityGroupAttribute(any(DescribeSecurityGroupAttributeRequest.class)))
                .thenReturn(new DescribeSecurityGroupAttributeResponse().setBody(new DescribeSecurityGroupAttributeResponseBody()));

        String sgId = provider.ensureSecurityGroup(cred, "cn-hangzhou", "vpc-1",
                new SecurityGroupSpec("cachecloud-redis-sg", Collections.<String>emptyList(), Collections.<String>emptyList(), null));
        assertThat(sgId).isEqualTo("sg-page2");
        verify(ecsClient, never()).createSecurityGroup(any(CreateSecurityGroupRequest.class));
    }

    @Test
    public void scansAllKeyPairPagesBeforeImportingDuplicate() throws Exception {
        String pubKey = "ssh-rsa " + Base64.getEncoder().encodeToString("multi-page-key".getBytes(StandardCharsets.UTF_8)) + " ops@cc";
        String expectedMd5 = AliyunCloudProvider.sshPublicKeyMd5Hex(pubKey);
        DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair other =
                new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair()
                        .setKeyPairName("other-kp");
        DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair target =
                new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair()
                        .setKeyPairName("cachecloud-web").setKeyPairFingerPrint(expectedMd5);
        when(ecsClient.describeKeyPairs(any(DescribeKeyPairsRequest.class)))
                .thenReturn(new DescribeKeyPairsResponse().setBody(new DescribeKeyPairsResponseBody()
                        .setKeyPairs(new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairs()
                                .setKeyPair(Collections.nCopies(50, other)))))
                .thenReturn(new DescribeKeyPairsResponse().setBody(new DescribeKeyPairsResponseBody()
                        .setKeyPairs(new DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairs()
                                .setKeyPair(Collections.singletonList(target)))));

        SshKeyPairRef ref = provider.ensureSshKeyPair(cred, "cn-hangzhou", "cachecloud-web", pubKey);
        assertThat(ref.getName()).isEqualTo("cachecloud-web");
        assertThat(ref.isImported()).isFalse();
        verify(ecsClient, never()).importKeyPair(any(ImportKeyPairRequest.class));
    }

    @Test
    public void refusesSecurityGroupLookupWithoutVpcId() throws Exception {
        SecurityGroupSpec spec = new SecurityGroupSpec("cachecloud-redis-sg",
                Collections.<String>emptyList(), Collections.<String>emptyList(), null);
        assertThatThrownBy(() -> provider.ensureSecurityGroup(cred, "cn-hangzhou", null, spec))
                .isInstanceOf(com.sohu.cache.cloud.common.CpaException.class);
        verify(ecsClient, never()).describeSecurityGroups(any(DescribeSecurityGroupsRequest.class));
    }

    @Test
    public void warnsWhenVpcListPageCapIsReached() throws Exception {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AliyunCloudProvider.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            when(vpcClient.describeVpcs(any(DescribeVpcsRequest.class)))
                    .thenReturn(new DescribeVpcsResponse().setBody(new DescribeVpcsResponseBody()
                            .setVpcs(new DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcs()
                                    .setVpc(Collections.nCopies(50,
                                            new DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc()
                                                    .setVpcId("vpc-full").setVpcName("full"))))));
            provider.listVpcs(cred, "cn-hangzhou", null);
            assertThat(appender.list).anyMatch(e -> e.getLevel().toString().equals("WARN")
                    && e.getFormattedMessage().contains("DescribeVpcs"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static int jsonArraySize(String jsonArray) {
        if (jsonArray == null || jsonArray.isEmpty()) {
            return 0;
        }
        int quotes = 0;
        for (int i = 0; i < jsonArray.length(); i++) {
            if (jsonArray.charAt(i) == '"') {
                quotes++;
            }
        }
        return quotes / 2;
    }

    private static TeaException teaException(String code, String message, String requestId) {
        TeaException ex = new TeaException();
        ex.setCode(code);
        ex.setMessage(message);
        Map<String, Object> data = new HashMap<String, Object>();
        data.put("RequestId", requestId);
        ex.setData(data);
        return ex;
    }
}
