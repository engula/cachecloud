package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GcpCloudProvider 单元测试（Mock GcpComputeClient）：
 * 覆盖凭证校验、区域/可用区/规格/镜像、VPC/子网、防火墙幂等与 409 竞态、SSH 密钥引用、
 * runInstances（user-data 解码明文、公网 NAT、磁盘、标签、确定性 requestId）、列表过滤与启停删
 */
public class GcpCloudProviderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private GcpClientFactory clientFactory;
    private GcpComputeClient computeClient;
    private CpaProperties properties;
    private GcpCloudProvider provider;
    private CloudCredential cred;

    @Before
    public void setUp() {
        clientFactory = mock(GcpClientFactory.class);
        computeClient = mock(GcpComputeClient.class);
        properties = new CpaProperties();
        when(clientFactory.computeClient(any(CloudCredential.class))).thenReturn(computeClient);
        when(clientFactory.defaultRegion()).thenReturn("us-central1");
        when(computeClient.getProjectId()).thenReturn("my-gcp-proj");
        when(computeClient.getPrincipalEmail()).thenReturn("cpa@my-gcp-proj.iam.gserviceaccount.com");

        provider = new GcpCloudProvider(clientFactory, properties);
        cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("gcp");
        cred.setAuthType(CredentialAuthType.AK_SK);
    }

    @Test
    public void verifiesCredentialAndListsRegionsZonesSpecsAndImages() throws Exception {
        when(computeClient.get("/projects/my-gcp-proj"))
                .thenReturn(mapper.readTree("{\"name\":\"my-gcp-proj\"}"));
        CallerIdentity id = provider.verifyCredential(cred);
        assertThat(id.getAccountId()).isEqualTo("my-gcp-proj");
        assertThat(id.getArn()).isEqualTo("gcp:project:my-gcp-proj:sa:cpa@my-gcp-proj.iam.gserviceaccount.com");

        when(computeClient.getPaginatedItems(eq("/projects/my-gcp-proj/regions"), anyInt()))
                .thenReturn(Arrays.asList(
                        mapper.readTree("{\"name\":\"us-central1\",\"status\":\"UP\"}"),
                        mapper.readTree("{\"name\":\"down-region\",\"status\":\"DOWN\"}")));
        List<Region> regions = provider.listRegions(cred);
        assertThat(regions).extracting(Region::getRegionId).containsExactly("us-central1");

        when(computeClient.getPaginatedItems(eq("/projects/my-gcp-proj/zones"), anyInt()))
                .thenReturn(Arrays.asList(
                        mapper.readTree("{\"name\":\"us-central1-a\",\"region\":\".../regions/us-central1\",\"status\":\"UP\"}"),
                        mapper.readTree("{\"name\":\"us-west1-a\",\"region\":\".../regions/us-west1\",\"status\":\"UP\"}")));
        List<Zone> zones = provider.listZones(cred, "us-central1");
        assertThat(zones).extracting(Zone::getZoneId).containsExactly("us-central1-a");

        when(computeClient.getPaginatedItems(eq("/projects/my-gcp-proj/zones/us-central1-a/machineTypes"), anyInt()))
                .thenReturn(Collections.singletonList(
                        mapper.readTree("{\"name\":\"e2-standard-2\",\"guestCpus\":2,\"memoryMb\":8192}")));
        List<InstanceSpec> specs = provider.listInstanceSpecs(cred, "us-central1", "us-central1-a");
        assertThat(specs).extracting(InstanceSpec::getInstanceType).containsExactly("e2-standard-2");

        properties.getProvider().getGcp().setImageProjects("ubuntu-os-cloud");
        when(computeClient.getPaginatedItems(contains("/projects/ubuntu-os-cloud/global/images"), anyInt()))
                .thenReturn(Arrays.asList(
                        mapper.readTree("{\"name\":\"ubuntu-2204-lts\",\"architecture\":\"X86_64\"}"),
                        mapper.readTree("{\"name\":\"ubuntu-old\",\"deprecated\":{\"state\":\"DEPRECATED\"}}")));
        List<Image> imgs = provider.listImages(cred, "us-central1", "ubuntu");
        assertThat(imgs).extracting(Image::getImageId)
                .containsExactly("projects/ubuntu-os-cloud/global/images/ubuntu-2204-lts");
    }

    @Test
    public void ensuresFirewallRulesIdempotentlyWith409FallbackAndReturnsSshKeyRef() throws Exception {
        // SSH 规则已存在且包含目标 CIDR -> 跳过；Redis 规则新建遇到 409 -> 先读再合并 patch；Intra 规则新建成功
        when(computeClient.getOrNull(endsWith("-ssh")))
                .thenReturn(mapper.readTree("{\"name\":\"fw-ssh\",\"sourceRanges\":[\"10.0.0.1/32\"]}"));
        when(computeClient.getOrNull(endsWith("-redis")))
                .thenReturn(null)
                .thenReturn(mapper.readTree("{\"name\":\"fw-redis\",\"sourceRanges\":[\"10.99.0.0/16\"]}"));
        when(computeClient.getOrNull(endsWith("-intra"))).thenReturn(null);

        when(computeClient.post(eq("/projects/my-gcp-proj/global/firewalls"), any()))
                .thenThrow(new ProviderException("gcp", "alreadyExists", "Already exists"))
                .thenReturn(mapper.createObjectNode());

        SecurityGroupSpec spec = new SecurityGroupSpec("cachecloud-redis-sg",
                Collections.singletonList("10.0.0.1/32"),
                Collections.singletonList("10.0.0.0/16"),
                Collections.singletonList("10.128.0.0/20"));
        String sgTag = provider.ensureSecurityGroup(cred, "us-central1", "prod-vpc", spec);
        assertThat(sgTag).isEqualTo("cachecloud-redis-sg");
        verify(computeClient, times(2)).post(eq("/projects/my-gcp-proj/global/firewalls"), any());
        ArgumentCaptor<Object> patchCap = ArgumentCaptor.forClass(Object.class);
        verify(computeClient, times(1)).patch(endsWith("-redis"), patchCap.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> mergedPatch = (Map<String, Object>) patchCap.getValue();
        @SuppressWarnings("unchecked")
        List<String> mergedRanges = (List<String>) mergedPatch.get("sourceRanges");
        assertThat(mergedRanges).containsExactlyInAnyOrder("10.99.0.0/16", "10.0.0.0/16");

        SshKeyPairRef ref = provider.ensureSshKeyPair(cred, "us-central1", "cachecloud-web", "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQtest ops@cc");
        assertThat(ref.getName()).isEqualTo("cachecloud-web");
        assertThat(ref.getFingerprint()).isNotBlank();
        assertThat(ref.isImported()).isFalse();
    }

    @Test
    public void ensureSecurityGroupPutsEverySubnetCidrIntoIntraFirewallRule() throws Exception {
        when(computeClient.getOrNull(endsWith("-intra"))).thenReturn(null);

        SecurityGroupSpec spec = new SecurityGroupSpec("cachecloud-redis-sg",
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Arrays.asList("10.0.1.0/24", "10.0.2.0/24"));

        provider.ensureSecurityGroup(cred, "us-central1", "prod-vpc", spec);

        ArgumentCaptor<Object> bodyCap = ArgumentCaptor.forClass(Object.class);
        verify(computeClient).post(eq("/projects/my-gcp-proj/global/firewalls"), bodyCap.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) bodyCap.getValue();
        @SuppressWarnings("unchecked")
        List<String> sourceRanges = (List<String>) body.get("sourceRanges");
        // 防火墙规则的 sourceRanges 必须包含全部子网 CIDR
        assertThat(sourceRanges).containsExactly("10.0.1.0/24", "10.0.2.0/24");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void runInstancesDecodesUserDataAttachesNatAndHandlesVpcSubnetAndLifecycle() throws Exception {
        properties.getBootstrap().setSshMode("keypair");
        properties.getBootstrap().setSshUser("cachecloud-open");
        properties.getBootstrap().setSshPublicKey("ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQunit");

        RunVmRequest req = new RunVmRequest();
        req.setRegionId("us-central1");
        req.setZoneId("us-central1-a");
        req.setVpcId("prod-vpc");
        req.setSubnetId("sub-central");
        req.setSecurityGroupId("cachecloud-redis-sg");
        req.setInstanceType("e2-standard-2");
        req.setImageId("projects/ubuntu-os-cloud/global/images/ubuntu-2204-lts");
        req.setCount(2);
        req.setNamePrefix("redis-ha-");
        req.setSystemDiskGb(50);
        req.setDataDiskGb(100);
        req.setAssignPublicIp(true);
        String rawCloudInit = "#cloud-config\nusers:\n  - name: cachecloud-open\n";
        req.setUserData(Base64.getEncoder().encodeToString(rawCloudInit.getBytes(StandardCharsets.UTF_8)));
        Map<String, String> tags = new LinkedHashMap<String, String>();
        tags.put("cpa:role", "PRIMARY");
        tags.put("cpa:zone", "us-central1-a");
        req.setTags(tags);

        List<String> ids = provider.runInstances(cred, req, "cpa-op-42-g1");
        assertThat(ids).hasSize(2);
        assertThat(ids.get(0)).startsWith("us-central1-a/redis-ha-").endsWith("-1");
        assertThat(ids.get(1)).startsWith("us-central1-a/redis-ha-").endsWith("-2");

        ArgumentCaptor<String> pathCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> bodyCap = ArgumentCaptor.forClass(Object.class);
        verify(computeClient, times(2)).post(pathCap.capture(), bodyCap.capture());
        assertThat(pathCap.getAllValues().get(0)).contains("/zones/us-central1-a/instances?requestId=");

        Map<String, Object> body0 = (Map<String, Object>) bodyCap.getAllValues().get(0);
        assertThat(body0.get("machineType")).isEqualTo("zones/us-central1-a/machineTypes/e2-standard-2");
        List<Map<String, Object>> disks = (List<Map<String, Object>>) body0.get("disks");
        assertThat(disks).hasSize(2);
        List<Map<String, Object>> nics = (List<Map<String, Object>>) body0.get("networkInterfaces");
        assertThat(nics.get(0)).containsKey("accessConfigs");
        Map<String, Object> metadata = (Map<String, Object>) body0.get("metadata");
        List<Map<String, String>> metaItems = (List<Map<String, String>>) metadata.get("items");
        // user-data 已从 Base64 解码为原始 #cloud-config 文本
        assertThat(metaItems).anyMatch(m -> "user-data".equals(m.get("key")) && m.get("value").startsWith("#cloud-config"));
        assertThat(metaItems).anyMatch(m -> "ssh-keys".equals(m.get("key")) && m.get("value").startsWith("cachecloud-open:ssh-rsa "));
        Map<String, String> labels = (Map<String, String>) body0.get("labels");
        assertThat(labels).containsEntry("cpa-role", "primary").containsEntry("cpa-zone", "us-central1-a");

        // VPC / Subnet 创建与删除
        assertThat(provider.createVpc(cred, "us-central1", "My_VPC", null, "desc")).isEqualTo("my-vpc");
        provider.deleteVpc(cred, "us-central1", "my-vpc");
        assertThat(provider.createSubnet(cred, "us-central1", "us-central1-a", "my-vpc", "Sub_1", "10.128.0.0/24")).isEqualTo("sub-1");
        provider.deleteSubnet(cred, "us-central1", "sub-1");

        // 列表过滤 + 启停重启销毁（404 幂等）
        Map<String, List<JsonNode>> agg = Collections.singletonMap("zones/us-central1-a", Collections.singletonList(
                mapper.readTree("{\"name\":\"redis-ha-1\",\"zone\":\"zones/us-central1-a\",\"status\":\"RUNNING\","
                        + "\"networkInterfaces\":[{\"network\":\".../networks/prod-vpc\",\"subnetwork\":\".../subnetworks/sub-central\",\"networkIP\":\"10.128.0.11\"}],"
                        + "\"labels\":{\"cpa-role\":\"primary\"}}")));
        when(computeClient.getAggregatedItems(startsWith("/projects/my-gcp-proj/aggregated/instances"), eq("instances"), anyInt()))
                .thenReturn(agg);
        VmFilter f = new VmFilter();
        f.setPlacementRole("PRIMARY");
        f.setVpcId("prod-vpc");
        List<VmInstance> listed = provider.listInstances(cred, "us-central1", f);
        assertThat(listed).extracting(VmInstance::getInstanceId).containsExactly("us-central1-a/redis-ha-1");

        provider.startInstance(cred, "us-central1", "us-central1-a/redis-ha-1");
        provider.stopInstance(cred, "us-central1", "us-central1-a/redis-ha-1", true);
        provider.rebootInstance(cred, "us-central1", "us-central1-a/redis-ha-1", false);
        when(computeClient.delete("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1"))
                .thenThrow(new ProviderException("gcp", "notFound", "Already deleted"));
        provider.deleteInstance(cred, "us-central1", "us-central1-a/redis-ha-1", true, true);

        verify(computeClient).post("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1/start", null);
        verify(computeClient).post("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1/stop", null);
        verify(computeClient).post("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1/reset", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void deleteInstanceKeepsDisksWhenReleaseDisksDisabled() throws Exception {
        when(computeClient.getOrNull("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1"))
                .thenReturn(mapper.readTree("{\"name\":\"redis-ha-1\",\"disks\":["
                        + "{\"source\":\"https://www.googleapis.com/compute/v1/projects/my-gcp-proj/zones/us-central1-a/disks/disk-1\",\"autoDelete\":true}]}"));

        provider.deleteInstance(cred, "us-central1", "us-central1-a/redis-ha-1", false, true);

        // releaseDisks=false：先把实例磁盘的 autoDelete 置为 false，磁盘才能在实例销毁后存活
        ArgumentCaptor<Object> patchCap = ArgumentCaptor.forClass(Object.class);
        verify(computeClient).patch(eq("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1"), patchCap.capture());
        Map<String, Object> body = (Map<String, Object>) patchCap.getValue();
        List<Map<String, Object>> disks = (List<Map<String, Object>>) body.get("disks");
        assertThat(disks).hasSize(1);
        assertThat(disks.get(0).get("autoDelete")).isEqualTo(Boolean.FALSE);
        verify(computeClient).delete("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1");
    }

    @Test
    public void deleteInstanceDeletesDisksWhenReleaseDisksEnabled() throws Exception {
        provider.deleteInstance(cred, "us-central1", "us-central1-a/redis-ha-1", true, true);

        verify(computeClient, never()).patch(anyString(), any());
        verify(computeClient).delete("/projects/my-gcp-proj/zones/us-central1-a/instances/redis-ha-1");
    }

    @Test
    public void mapsStoppingInstanceToTerminatingWhenFilterCarriesDeleteAction() throws Exception {
        Map<String, List<JsonNode>> agg = Collections.singletonMap("zones/us-central1-a", Collections.singletonList(
                mapper.readTree("{\"name\":\"redis-ha-1\",\"zone\":\"zones/us-central1-a\",\"status\":\"STOPPING\","
                        + "\"networkInterfaces\":[{\"network\":\".../networks/prod-vpc\",\"subnetwork\":\".../subnetworks/sub-central\",\"networkIP\":\"10.128.0.11\"}]}")));
        when(computeClient.getAggregatedItems(anyString(), eq("instances"), anyInt())).thenReturn(agg);

        VmFilter filter = new VmFilter();
        filter.setInstanceIds(Collections.singletonList("us-central1-a/redis-ha-1"));
        filter.setAction(OperationAction.DELETE_VM);

        List<VmInstance> listed = provider.listInstances(cred, "us-central1", filter);

        assertThat(listed).extracting(VmInstance::getStatus).containsExactly(VmStatus.TERMINATING);
    }

    @Test
    public void pushesServerSideFilterIntoAggregatedInstancesQuery() throws Exception {
        Map<String, List<JsonNode>> agg = Collections.singletonMap("zones/us-central1-a", Collections.singletonList(
                mapper.readTree("{\"name\":\"redis-ha-1\",\"zone\":\"zones/us-central1-a\",\"status\":\"RUNNING\","
                        + "\"networkInterfaces\":[{\"network\":\".../networks/prod-vpc\",\"subnetwork\":\".../subnetworks/sub-central\",\"networkIP\":\"10.128.0.11\"}],"
                        + "\"labels\":{\"cpa-role\":\"primary\"}}")));
        when(computeClient.getAggregatedItems(anyString(), eq("instances"), anyInt())).thenReturn(agg);

        VmFilter f = new VmFilter();
        f.setInstanceIds(Collections.singletonList("us-central1-a/redis-ha-1"));
        f.setPlacementRole("PRIMARY");
        List<VmInstance> listed = provider.listInstances(cred, "us-central1", f);
        assertThat(listed).extracting(VmInstance::getInstanceId).containsExactly("us-central1-a/redis-ha-1");

        ArgumentCaptor<String> pathCap = ArgumentCaptor.forClass(String.class);
        verify(computeClient).getAggregatedItems(pathCap.capture(), eq("instances"), anyInt());
        String decoded = java.net.URLDecoder.decode(pathCap.getValue(), "UTF-8");
        assertThat(decoded).contains("filter=");
        assertThat(decoded).contains("name eq \"redis-ha-1\"");
        assertThat(decoded).contains("labels.cpa-role eq \"primary\"");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void usesDistinctFirewallRuleNamesForLongSecurityGroupName() throws Exception {
        when(computeClient.getOrNull(anyString())).thenReturn(null);
        SecurityGroupSpec spec = new SecurityGroupSpec(
                "a-very-long-cachecloud-redis-security-group-name-that-gets-truncated-to-63-chars",
                Collections.singletonList("10.0.0.1/32"),
                Collections.singletonList("10.0.0.0/16"),
                Collections.singletonList("10.128.0.0/20"));
        provider.ensureSecurityGroup(cred, "us-central1", "prod-vpc", spec);

        ArgumentCaptor<Object> bodyCap = ArgumentCaptor.forClass(Object.class);
        verify(computeClient, times(3)).post(eq("/projects/my-gcp-proj/global/firewalls"), bodyCap.capture());
        java.util.Set<String> names = new java.util.HashSet<String>();
        for (Object body : bodyCap.getAllValues()) {
            String name = String.valueOf(((Map<String, Object>) body).get("name"));
            assertThat(name).hasSizeLessThanOrEqualTo(63);
            names.add(name);
        }
        assertThat(names).hasSize(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void coversPrivateOnlyRunDeterministicRequestIdMidBatchRollbackRegionSpecsAndGetInstance() throws Exception {
        // 1. assignPublicIp=false -> 不含 accessConfigs，重复相同 clientToken 生成相同 requestId UUID
        RunVmRequest privReq = new RunVmRequest();
        privReq.setRegionId("us-central1");
        privReq.setZoneId("us-central1-a");
        privReq.setVpcId("prod-vpc");
        privReq.setSubnetId("sub-central");
        privReq.setInstanceType("e2-standard-2");
        privReq.setImageId("projects/ubuntu-os-cloud/global/images/u22");
        privReq.setCount(1);
        privReq.setAssignPublicIp(false);

        provider.runInstances(cred, privReq, "same-token-1");
        provider.runInstances(cred, privReq, "same-token-1");
        ArgumentCaptor<String> pCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> bCap = ArgumentCaptor.forClass(Object.class);
        verify(computeClient, times(2)).post(pCap.capture(), bCap.capture());
        assertThat(pCap.getAllValues().get(0)).isEqualTo(pCap.getAllValues().get(1));
        Map<String, Object> body = (Map<String, Object>) bCap.getAllValues().get(0);
        List<Map<String, Object>> nics = (List<Map<String, Object>>) body.get("networkInterfaces");
        assertThat(nics.get(0)).doesNotContainKey("accessConfigs");

        // 2. 批内第 2 台失败 -> 回滚删除第 1 台已建实例，避免孤儿计费
        RunVmRequest batchReq = new RunVmRequest();
        batchReq.setRegionId("us-central1");
        batchReq.setZoneId("us-central1-a");
        batchReq.setInstanceType("e2-standard-2");
        batchReq.setImageId("projects/ubuntu-os-cloud/global/images/u22");
        batchReq.setCount(2);
        batchReq.setNamePrefix("rb-");
        when(computeClient.post(contains("/zones/us-central1-a/instances?requestId="), any()))
                .thenReturn(mapper.createObjectNode())
                .thenThrow(new ProviderException("gcp", "quotaExceeded", "Quota exceeded"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.runInstances(cred, batchReq, "batch-rb"))
                .isInstanceOf(ProviderException.class);
        verify(computeClient, times(1)).delete(contains("/zones/us-central1-a/instances/rb-"));

        // 3. listInstanceSpecs(zoneId=null) 区域聚合去重 + getInstance 404/裸名回退
        Map<String, List<JsonNode>> specAgg = new LinkedHashMap<String, List<JsonNode>>();
        specAgg.put("zones/us-central1-a", Collections.singletonList(
                mapper.readTree("{\"name\":\"e2-standard-2\",\"guestCpus\":2,\"memoryMb\":8192}")));
        specAgg.put("zones/us-central1-b", Collections.singletonList(
                mapper.readTree("{\"name\":\"e2-standard-2\",\"guestCpus\":2,\"memoryMb\":8192}")));
        specAgg.put("zones/us-west1-a", Collections.singletonList(
                mapper.readTree("{\"name\":\"n2-standard-4\",\"guestCpus\":4,\"memoryMb\":16384}")));
        when(computeClient.getAggregatedItems(eq("/projects/my-gcp-proj/aggregated/machineTypes"), eq("machineTypes"), anyInt()))
                .thenReturn(specAgg);
        List<InstanceSpec> regionSpecs = provider.listInstanceSpecs(cred, "us-central1", null);
        assertThat(regionSpecs).extracting(InstanceSpec::getInstanceType).containsExactly("e2-standard-2");

        when(computeClient.getOrNull("/projects/my-gcp-proj/zones/us-central1-a/instances/gone")).thenReturn(null);
        assertThat(provider.getInstance(cred, "us-central1", "us-central1-a/gone")).isNull();
    }
}
