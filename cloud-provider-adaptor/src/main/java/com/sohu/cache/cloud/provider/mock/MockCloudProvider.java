package com.sohu.cache.cloud.provider.mock;

import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CloudProvider;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 内存态模拟云厂商实现（受 cpa.mock.enabled=true 控制），用于单测与无 Docker 环境的 API 形态验证
 */
@Component("mockCloudProvider")
@ConditionalOnProperty(prefix = "cpa.mock", name = "enabled", havingValue = "true")
public class MockCloudProvider implements CloudProvider {

    public static final String CODE = "mock";
    public static final String DEFAULT_REGION = "mock-region-1";

    private final Map<String, Vpc> vpcs = new ConcurrentHashMap<String, Vpc>();
    private final Map<String, Subnet> subnets = new ConcurrentHashMap<String, Subnet>();
    private final Map<String, VmInstance> instances = new ConcurrentHashMap<String, VmInstance>();
    private final Map<String, List<String>> clientTokens = new ConcurrentHashMap<String, List<String>>();
    private final AtomicInteger seq = new AtomicInteger(10);
    private final AtomicInteger ipOctet = new AtomicInteger(11);

    public MockCloudProvider() {
        Vpc defaultVpc = new Vpc("vpc-mock-1", "mock-default-vpc", "192.0.2.0/24", true, "Available");
        vpcs.put(defaultVpc.getVpcId(), defaultVpc);
        Subnet subA = new Subnet("subnet-mock-a", "vpc-mock-1", "mock-zone-a", "mock-subnet-a", "192.0.2.0/25", 100);
        Subnet subB = new Subnet("subnet-mock-b", "vpc-mock-1", "mock-zone-b", "mock-subnet-b", "192.0.2.128/25", 100);
        subnets.put(subA.getSubnetId(), subA);
        subnets.put(subB.getSubnetId(), subB);
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "模拟云(Mock)";
    }

    @Override
    public CallerIdentity verifyCredential(CloudCredential credential) {
        if (credential != null && ("INVALID_VERIFY".equals(credential.getAccessKeyId())
                || "INVALID_VERIFY".equals(credential.getAccessKeySecret()))) {
            throw new ProviderException(CODE, "InvalidClientTokenId",
                    "模拟云校验凭证失败：无效的 AccessKey", "mock-req-verify-fail", false);
        }
        return new CallerIdentity("000000000000", "mock-user", "arn:aws:sts::000000000000:assumed-role/mock/mock");
    }

    @Override
    public List<Region> listRegions(CloudCredential credential) {
        return Collections.singletonList(new Region(DEFAULT_REGION, "Mock Region 1"));
    }

    @Override
    public List<Zone> listZones(CloudCredential credential, String regionId) {
        return Arrays.asList(
                new Zone("mock-zone-a", "Mock Zone A", regionId),
                new Zone("mock-zone-b", "Mock Zone B", regionId)
        );
    }

    @Override
    public List<InstanceSpec> listInstanceSpecs(CloudCredential credential, String regionId, String zoneId) {
        return Arrays.asList(
                spec("mock-1vcpu-2gb", 1, 2048, "x86_64", "mock"),
                spec("mock-2vcpu-4gb", 2, 4096, "x86_64", "mock"),
                spec("mock-4vcpu-8gb", 4, 8192, "x86_64", "mock"),
                spec("mock-2vcpu-4gb-arm", 2, 4096, "arm64", "mock-arm")
        );
    }

    @Override
    public List<Image> listImages(CloudCredential credential, String regionId, String osType) {
        List<Image> all = Arrays.asList(
                new Image("img-ubuntu-22", "Ubuntu 22.04 LTS", "ubuntu", "22.04", "x86_64"),
                new Image("img-centos-7", "CentOS 7.9", "centos", "7.9", "x86_64"),
                new Image("img-ubuntu-22-arm", "Ubuntu 22.04 ARM", "ubuntu", "22.04", "arm64")
        );
        if (osType == null || osType.trim().isEmpty()) {
            return all;
        }
        List<Image> filtered = new ArrayList<Image>();
        for (Image img : all) {
            if (osType.equalsIgnoreCase(img.getOsType())) {
                filtered.add(img);
            }
        }
        return filtered;
    }

    @Override
    public List<Vpc> listVpcs(CloudCredential credential, String regionId, Collection<String> vpcIds) {
        List<Vpc> result = new ArrayList<Vpc>();
        for (Vpc vpc : vpcs.values()) {
            if (vpcIds == null || vpcIds.isEmpty() || vpcIds.contains(vpc.getVpcId())) {
                result.add(vpc);
            }
        }
        return result;
    }

    @Override
    public String createVpc(CloudCredential credential, String regionId, String name, String cidr, String description) {
        String id = "vpc-mock-" + seq.getAndIncrement();
        vpcs.put(id, new Vpc(id, name, cidr, false, "Available"));
        return id;
    }

    @Override
    public void deleteVpc(CloudCredential credential, String regionId, String vpcId) {
        vpcs.remove(vpcId);
    }

    @Override
    public List<Subnet> listSubnets(CloudCredential credential, String regionId, String vpcId, String zoneId) {
        List<Subnet> result = new ArrayList<Subnet>();
        for (Subnet subnet : subnets.values()) {
            if (vpcId != null && !vpcId.isEmpty() && !vpcId.equals(subnet.getVpcId())) {
                continue;
            }
            if (zoneId != null && !zoneId.isEmpty() && !zoneId.equals(subnet.getZoneId())) {
                continue;
            }
            result.add(subnet);
        }
        return result;
    }

    @Override
    public String createSubnet(CloudCredential credential, String regionId, String zoneId, String vpcId, String name, String cidr) {
        String id = "subnet-mock-" + seq.getAndIncrement();
        subnets.put(id, new Subnet(id, vpcId, zoneId, name, cidr, 100));
        return id;
    }

    @Override
    public void deleteSubnet(CloudCredential credential, String regionId, String subnetId) {
        subnets.remove(subnetId);
    }

    @Override
    public String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, SecurityGroupSpec spec) {
        return "sg-mock";
    }

    @Override
    public SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId, String keyPairName, String publicKeyBody) {
        return new SshKeyPairRef(keyPairName == null ? "cachecloud-web" : keyPairName, "mock-fp", true);
    }

    @Override
    public synchronized List<VmInstance> listInstances(CloudCredential credential, String regionId, VmFilter filter) {
        List<VmInstance> result = new ArrayList<VmInstance>();
        List<String> toRemove = new ArrayList<String>();
        for (VmInstance vm : instances.values()) {
            if (!matches(vm, filter)) {
                continue;
            }
            advanceState(vm);
            result.add(copy(vm));
            if (vm.getStatus() == VmStatus.TERMINATED) {
                toRemove.add(vm.getInstanceId());
            }
        }
        for (String id : toRemove) {
            instances.remove(id);
        }
        return result;
    }

    @Override
    public synchronized VmInstance getInstance(CloudCredential credential, String regionId, String instanceId) {
        VmInstance vm = instances.get(instanceId);
        if (vm == null) {
            return null;
        }
        advanceState(vm);
        VmInstance snapshot = copy(vm);
        if (vm.getStatus() == VmStatus.TERMINATED) {
            instances.remove(instanceId);
        }
        return snapshot;
    }

    @Override
    public synchronized List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken) {
        if (clientToken != null && clientTokens.containsKey(clientToken)) {
            return new ArrayList<String>(clientTokens.get(clientToken));
        }
        int count = Math.max(1, request.getCount());
        List<String> ids = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            int n = seq.getAndIncrement();
            String id = String.format("i-mock-%04d", n);
            VmInstance vm = new VmInstance();
            vm.setInstanceId(id);
            vm.setName((request.getNamePrefix() == null ? "mock-vm-" : request.getNamePrefix()) + n);
            vm.setInstanceType(request.getInstanceType() == null ? "mock-2vcpu-4gb" : request.getInstanceType());
            vm.setImageId(request.getImageId());
            vm.setVpcId(request.getVpcId());
            vm.setSubnetId(request.getSubnetId());
            vm.setZoneId(request.getZoneId());
            vm.setPrivateIp("192.0.2." + (ipOctet.getAndIncrement() % 240 + 10));
            vm.setStatus(VmStatus.PENDING);
            vm.setCpu(2);
            vm.setMemoryGb(4);
            vm.setDiskGb((request.getSystemDiskGb() == null ? 40 : request.getSystemDiskGb())
                    + (request.getDataDiskGb() == null ? 0 : request.getDataDiskGb()));
            vm.setOsType(request.getOsType() == null ? "ubuntu" : request.getOsType());
            vm.setChargeType(request.getChargeType() == null ? "PostPaid" : request.getChargeType());
            vm.setPlacementRole(request.getPlacementRole() == null ? "ANY" : request.getPlacementRole());
            vm.setTags(request.getTags() == null ? new HashMap<String, String>() : new LinkedHashMap<String, String>(request.getTags()));
            instances.put(id, vm);
            ids.add(id);
        }
        if (clientToken != null) {
            clientTokens.put(clientToken, new ArrayList<String>(ids));
        }
        return ids;
    }

    @Override
    public synchronized void startInstance(CloudCredential credential, String regionId, String instanceId) {
        VmInstance vm = requireInstance(instanceId);
        vm.setStatus(VmStatus.STARTING);
    }

    @Override
    public synchronized void stopInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        VmInstance vm = requireInstance(instanceId);
        vm.setStatus(VmStatus.STOPPING);
    }

    @Override
    public synchronized void rebootInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        requireInstance(instanceId);
    }

    @Override
    public synchronized void deleteInstance(CloudCredential credential, String regionId, String instanceId) {
        VmInstance vm = requireInstance(instanceId);
        vm.setStatus(VmStatus.TERMINATING);
    }

    private VmInstance requireInstance(String instanceId) {
        VmInstance vm = instances.get(instanceId);
        if (vm == null) {
            throw new ProviderException(CODE, "InstanceNotFound", "模拟实例不存在: " + instanceId);
        }
        return vm;
    }

    private void advanceState(VmInstance vm) {
        if (vm.getStatus() == VmStatus.PENDING) {
            vm.setStatus(VmStatus.STARTING);
        } else if (vm.getStatus() == VmStatus.STARTING) {
            vm.setStatus(VmStatus.RUNNING);
        } else if (vm.getStatus() == VmStatus.STOPPING) {
            vm.setStatus(VmStatus.STOPPED);
        } else if (vm.getStatus() == VmStatus.TERMINATING) {
            vm.setStatus(VmStatus.TERMINATED);
        }
    }

    private boolean matches(VmInstance vm, VmFilter filter) {
        if (filter == null) {
            return true;
        }
        if (filter.getInstanceIds() != null && !filter.getInstanceIds().isEmpty()
                && !filter.getInstanceIds().contains(vm.getInstanceId())) {
            return false;
        }
        if (filter.getPrivateIps() != null && !filter.getPrivateIps().isEmpty()
                && !filter.getPrivateIps().contains(vm.getPrivateIp())) {
            return false;
        }
        if (filter.getVpcId() != null && !filter.getVpcId().equals(vm.getVpcId())) {
            return false;
        }
        if (filter.getSubnetId() != null && !filter.getSubnetId().equals(vm.getSubnetId())) {
            return false;
        }
        if (filter.getZoneId() != null && !filter.getZoneId().equals(vm.getZoneId())) {
            return false;
        }
        if (filter.getPlacementRole() != null && !filter.getPlacementRole().equals(vm.getPlacementRole())) {
            return false;
        }
        return true;
    }

    private static InstanceSpec spec(String type, int cpu, int memMb, String arch, String family) {
        InstanceSpec s = new InstanceSpec();
        s.setInstanceType(type);
        s.setCpu(cpu);
        s.setMemoryMb(memMb);
        s.setMemoryGb((int) Math.ceil(memMb / 1024.0));
        s.setArch(arch);
        s.setFamily(family);
        s.setCategory("general");
        s.setAvailableInZone(true);
        return s;
    }

    private static VmInstance copy(VmInstance src) {
        VmInstance dst = new VmInstance();
        dst.setInstanceId(src.getInstanceId());
        dst.setName(src.getName());
        dst.setInstanceType(src.getInstanceType());
        dst.setImageId(src.getImageId());
        dst.setVpcId(src.getVpcId());
        dst.setSubnetId(src.getSubnetId());
        dst.setZoneId(src.getZoneId());
        dst.setPrivateIp(src.getPrivateIp());
        dst.setPublicIp(src.getPublicIp());
        dst.setStatus(src.getStatus());
        dst.setCpu(src.getCpu());
        dst.setMemoryGb(src.getMemoryGb());
        dst.setDiskGb(src.getDiskGb());
        dst.setOsType(src.getOsType());
        dst.setChargeType(src.getChargeType());
        dst.setPlacementRole(src.getPlacementRole());
        dst.setTags(src.getTags() == null ? null : new LinkedHashMap<String, String>(src.getTags()));
        return dst;
    }
}
