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
import java.util.Set;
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
    /** 实例 ID -> 已分配的私网 IP（实例被删除后仍保留，重建时复用同一个地址） */
    private final Map<String, String> instanceIps = new ConcurrentHashMap<String, String>();
    /** 已发放的私网 IP，任何地址都不会发放两次 */
    private final Set<String> usedIps = ConcurrentHashMap.newKeySet();
    /** 重启倒计时：重启后先报告 REBOOTING，下一次轮询才回到运行态 */
    private final Map<String, Integer> rebootCountdowns = new ConcurrentHashMap<String, Integer>();
    private final AtomicInteger seq = new AtomicInteger(10);

    /** 未指定/未知子网时使用的默认子网网段 */
    private static final String DEFAULT_SUBNET_CIDR = "192.0.2.0/25";
    /** 重启后处于 REBOOTING 的可观测轮询次数 */
    private static final int REBOOT_OBSERVABLE_POLLS = 2;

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
        int count = Math.max(1, request.getCount());
        if (clientToken != null) {
            List<String> recorded = clientTokens.get(clientToken);
            if (recorded != null) {
                // 幂等重试：必须返回同一批实例 ID；若实例记录已被清理则按原 ID 重建，
                // 否则重试会拿到已不存在的实例 ID
                for (String id : recorded) {
                    if (!instances.containsKey(id)) {
                        instances.put(id, newInstance(id, request));
                    }
                }
                return new ArrayList<String>(recorded);
            }
        }
        List<String> ids = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            int n = seq.getAndIncrement();
            String id = String.format("i-mock-%04d", n);
            instances.put(id, newInstance(id, request));
            ids.add(id);
        }
        if (clientToken != null) {
            clientTokens.put(clientToken, new ArrayList<String>(ids));
        }
        return ids;
    }

    private VmInstance newInstance(String id, RunVmRequest request) {
        VmInstance vm = new VmInstance();
        vm.setInstanceId(id);
        vm.setName((request.getNamePrefix() == null ? "mock-vm-" : request.getNamePrefix()) + id);
        vm.setInstanceType(request.getInstanceType() == null ? "mock-2vcpu-4gb" : request.getInstanceType());
        vm.setImageId(request.getImageId());
        vm.setVpcId(request.getVpcId());
        vm.setSubnetId(request.getSubnetId());
        vm.setZoneId(request.getZoneId());
        vm.setPrivateIp(allocatePrivateIp(request.getSubnetId(), id));
        vm.setStatus(VmStatus.PENDING);
        vm.setCpu(2);
        vm.setMemoryGb(4);
        vm.setDiskGb((request.getSystemDiskGb() == null ? 40 : request.getSystemDiskGb())
                + (request.getDataDiskGb() == null ? 0 : request.getDataDiskGb()));
        vm.setOsType(request.getOsType() == null ? "ubuntu" : request.getOsType());
        vm.setChargeType(request.getChargeType() == null ? "PostPaid" : request.getChargeType());
        vm.setPlacementRole(request.getPlacementRole() == null ? "ANY" : request.getPlacementRole());
        vm.setTags(request.getTags() == null ? new HashMap<String, String>() : new LinkedHashMap<String, String>(request.getTags()));
        return vm;
    }

    /**
     * 按请求子网的 CIDR 分配私网 IP：地址必须落在该子网内，且同一个地址不会发放两次
     */
    private String allocatePrivateIp(String subnetId, String instanceId) {
        String existing = instanceIps.get(instanceId);
        if (existing != null) {
            return existing;
        }
        Subnet subnet = subnetId == null ? null : subnets.get(subnetId);
        String cidr = (subnet != null && subnet.getCidrBlock() != null && !subnet.getCidrBlock().trim().isEmpty())
                ? subnet.getCidrBlock().trim() : DEFAULT_SUBNET_CIDR;
        long[] range = usableHostRange(cidr);
        for (long candidate = range[0]; candidate <= range[1]; candidate++) {
            String ip = longToIpv4(candidate);
            if (usedIps.add(ip)) {
                instanceIps.put(instanceId, ip);
                return ip;
            }
        }
        throw new ProviderException(CODE, "IpExhausted", "模拟云子网 " + cidr + " 可用 IP 已耗尽");
    }

    /**
     * 计算子网内可用主机地址区间（不含网络号与广播地址）
     */
    private static long[] usableHostRange(String cidr) {
        if (cidr == null || !cidr.contains("/")) {
            throw new ProviderException(CODE, "InvalidSubnetCidr", "非法的子网 CIDR: " + cidr);
        }
        String[] parts = cidr.trim().split("/");
        long networkIp = ipv4ToLong(parts[0]);
        int prefix = Integer.parseInt(parts[1]);
        if (prefix < 8 || prefix > 30) {
            throw new ProviderException(CODE, "InvalidSubnetCidr", "不支持的子网掩码位数: " + prefix);
        }
        long mask = (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long network = networkIp & mask;
        long broadcast = network | (~mask & 0xFFFFFFFFL);
        return new long[]{network + 1L, broadcast - 1L};
    }

    private static long ipv4ToLong(String ip) {
        String[] octets = ip.split("\\.");
        if (octets.length != 4) {
            throw new ProviderException(CODE, "InvalidSubnetCidr", "非法的 IPv4 地址: " + ip);
        }
        long value = 0L;
        for (int i = 0; i < 4; i++) {
            int o = Integer.parseInt(octets[i]);
            if (o < 0 || o > 255) {
                throw new ProviderException(CODE, "InvalidSubnetCidr", "非法的 IPv4 地址: " + ip);
            }
            value = (value << 8) | (o & 0xFFL);
        }
        return value;
    }

    private static String longToIpv4(long value) {
        return ((value >> 24) & 0xFF) + "."
                + ((value >> 16) & 0xFF) + "."
                + ((value >> 8) & 0xFF) + "."
                + (value & 0xFF);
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
        VmInstance vm = requireInstance(instanceId);
        // 与真实 provider 一致：重启先进入 REBOOTING，下一次轮询才回到运行态
        rebootCountdowns.put(instanceId, REBOOT_OBSERVABLE_POLLS);
        vm.setStatus(VmStatus.REBOOTING);
    }

    @Override
    public synchronized void deleteInstance(CloudCredential credential, String regionId, String instanceId,
                                            boolean releaseDisks, boolean force) {
        // 模拟云没有独立磁盘，releaseDisks / force 均被忽略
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
        } else if (vm.getStatus() == VmStatus.REBOOTING) {
            Integer countdown = rebootCountdowns.get(vm.getInstanceId());
            if (countdown != null && countdown > 1) {
                rebootCountdowns.put(vm.getInstanceId(), countdown - 1);
            } else {
                rebootCountdowns.remove(vm.getInstanceId());
                vm.setStatus(VmStatus.RUNNING);
            }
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
