package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CloudProvider;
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
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 本地开发模式 Docker 云厂商实现（仅允许在 local* profile 下启用），将容器模拟为带静态 IP 与 SSH 的云主机
 */
@Component("dockerCloudProvider")
@ConditionalOnProperty(prefix = "cpa.docker", name = "enabled", havingValue = "true")
public class DockerCloudProvider implements CloudProvider {

    public static final String CODE = "docker";
    public static final String REGION_ID = "local";
    public static final String VPC_ID = "vpc-local";

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DockerCloudProvider.class);

    private final DockerEngine dockerEngine;
    private final CpaProperties properties;

    /** 按凭证维度的启动锁：不同凭证的启动请求互不阻塞（幂等由 clientToken 保证） */
    private final ConcurrentMap<String, Object> launchLocks = new ConcurrentHashMap<String, Object>();
    /** 静态 IP 分配锁：保证同一 JVM 内不会分配出重复地址 */
    private final Object ipAllocationLock = new Object();
    /** 已被启动流程预留的静态 IP（容器创建完成前对外不可见） */
    private final Set<String> reservedIps = new HashSet<String>();

    public DockerCloudProvider(DockerEngine dockerEngine, CpaProperties properties) {
        this.dockerEngine = dockerEngine;
        this.properties = properties;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "本地Docker(开发)";
    }

    @Override
    public List<CredentialAuthType> supportedAuthTypes() {
        return Collections.singletonList(CredentialAuthType.RUNTIME_IDENTITY);
    }

    @Override
    public CallerIdentity verifyCredential(CloudCredential credential) {
        return new CallerIdentity("local", "docker", "arn:local:docker:dev");
    }

    @Override
    public List<Region> listRegions(CloudCredential credential) {
        return Collections.singletonList(new Region(REGION_ID, "本地Docker"));
    }

    @Override
    public List<Zone> listZones(CloudCredential credential, String regionId) {
        List<Zone> zones = new ArrayList<Zone>();
        for (String z : configuredZones()) {
            zones.add(new Zone(z, "本地可用区 " + z, REGION_ID));
        }
        return zones;
    }

    @Override
    public List<InstanceSpec> listInstanceSpecs(CloudCredential credential, String regionId, String zoneId) {
        return DockerModelMapper.parseSpecs(properties.getDocker().getInstanceSpecs());
    }

    @Override
    public List<Image> listImages(CloudCredential credential, String regionId, String osType) {
        List<Image> all = DockerModelMapper.parseImages(properties.getDocker().getImages());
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
        if (vpcIds != null && !vpcIds.isEmpty() && !vpcIds.contains(VPC_ID)) {
            return Collections.emptyList();
        }
        CpaProperties.Docker docker = properties.getDocker();
        DockerNetworkInfo net = dockerEngine.networkInspect(docker.getNetwork());
        String cidr = (net != null && net.getSubnet() != null) ? net.getSubnet() : docker.getSubnetCidr();
        return Collections.singletonList(new Vpc(VPC_ID, docker.getNetwork(), cidr, true, "Available"));
    }

    @Override
    public String createVpc(CloudCredential credential, String regionId, String name, String cidr, String description) {
        throw new ProviderException(CODE, "UnsupportedOperation", "本地 Docker 模式不支持创建额外 VPC，请直接使用 vpc-local");
    }

    @Override
    public void deleteVpc(CloudCredential credential, String regionId, String vpcId) {
        throw new ProviderException(CODE, "UnsupportedOperation", "本地 Docker 模式不允许删除 vpc-local");
    }

    @Override
    public List<Subnet> listSubnets(CloudCredential credential, String regionId, String vpcId, String zoneId) {
        if (vpcId != null && !vpcId.isEmpty() && !VPC_ID.equals(vpcId)) {
            return Collections.emptyList();
        }
        CpaProperties.Docker docker = properties.getDocker();
        DockerNetworkInfo net = dockerEngine.networkInspect(docker.getNetwork());
        String cidr = (net != null && net.getSubnet() != null) ? net.getSubnet() : docker.getSubnetCidr();
        int used = (net != null && net.getContainerIps() != null) ? net.getContainerIps().size() : 0;
        int available = Math.max(0, IpAllocator.capacity(cidr) - used);
        // 所有逻辑可用区共用同一个 docker bridge 网络：按可用区平分地址池，避免调用方按可用区求和时重复计算
        int zoneCount = configuredZones().size();
        int availablePerZone = zoneCount > 0 ? available / zoneCount : available;

        List<Subnet> result = new ArrayList<Subnet>();
        for (String z : configuredZones()) {
            if (zoneId != null && !zoneId.isEmpty() && !zoneId.equals(z)) {
                continue;
            }
            String subId = "subnet-" + z;
            result.add(new Subnet(subId, VPC_ID, z, subId, cidr, availablePerZone));
        }
        return result;
    }

    @Override
    public String createSubnet(CloudCredential credential, String regionId, String zoneId, String vpcId, String name, String cidr) {
        throw new ProviderException(CODE, "UnsupportedOperation", "本地 Docker 模式不支持创建额外子网，请使用预设子网");
    }

    @Override
    public void deleteSubnet(CloudCredential credential, String regionId, String subnetId) {
        throw new ProviderException(CODE, "UnsupportedOperation", "本地 Docker 模式不允许删除预设子网");
    }

    @Override
    public String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, SecurityGroupSpec spec) {
        return "sg-local";
    }

    @Override
    public SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId, String keyPairName, String publicKeyBody) {
        String name = (keyPairName == null || keyPairName.trim().isEmpty()) ? "local-docker" : keyPairName;
        return new SshKeyPairRef(name, "local-docker", false);
    }

    public DockerNetworkInfo ensureNetwork() {
        CpaProperties.Docker docker = properties.getDocker();
        DockerNetworkInfo net = dockerEngine.networkInspect(docker.getNetwork());
        if (net == null) {
            dockerEngine.networkCreate(docker.getNetwork(), docker.getSubnetCidr());
            net = dockerEngine.networkInspect(docker.getNetwork());
        }
        return net;
    }

    @Override
    public List<VmInstance> listInstances(CloudCredential credential, String regionId, VmFilter filter) {
        List<DockerPsEntry> psEntries = dockerEngine.ps(DockerModelMapper.LABEL_MANAGED + "=true");
        if (psEntries.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> ids = new ArrayList<String>(psEntries.size());
        for (DockerPsEntry entry : psEntries) {
            if (entry.getId() != null) {
                ids.add(entry.getId());
            }
        }
        List<DockerInspectInfo> inspected = dockerEngine.inspectAll(ids, properties.getDocker().getNetwork());
        List<VmInstance> result = new ArrayList<VmInstance>();
        for (DockerInspectInfo info : inspected) {
            if (!isManaged(info)) {
                continue;
            }
            VmInstance vm = DockerModelMapper.toVmInstance(info, properties.getDocker().getDiskGb());
            if (matches(vm, filter)) {
                result.add(vm);
            }
        }
        return result;
    }

    @Override
    public VmInstance getInstance(CloudCredential credential, String regionId, String instanceId) {
        DockerInspectInfo info = dockerEngine.inspect(instanceId, properties.getDocker().getNetwork());
        if (!isManaged(info)) {
            return null;
        }
        return DockerModelMapper.toVmInstance(info, properties.getDocker().getDiskGb());
    }

    @Override
    public List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken) {
        CpaProperties.Docker docker = properties.getDocker();

        String image = resolveImage(request.getImageId());
        InstanceSpec spec = resolveSpec(request.getInstanceType());
        String zoneId = resolveZone(request.getZoneId());
        String subnetId = resolveSubnet(request.getSubnetId(), zoneId);
        String role = (request.getPlacementRole() == null || request.getPlacementRole().trim().isEmpty())
                ? "ANY" : request.getPlacementRole().trim();
        String osType = resolveOsType(image, request.getOsType());
        int count = Math.max(1, request.getCount());

        synchronized (launchLock(credential)) {
            // 按 clientToken 幂等检查：必须命中完整分组身份（可用区/子网/角色/机型/数量）
            List<String> existing = findIdempotentGroup(clientToken, zoneId, subnetId, role,
                    spec.getInstanceType(), count);
            if (existing != null) {
                return existing;
            }

            if (!dockerEngine.imageExists(image)) {
                throw new ProviderException(CODE, "ImageNotFound",
                        "镜像不存在, 请先构建: docker build -t " + image + " cloud-provider-adaptor/docker/dev-vm");
            }

            // 引导凭据缺失时立刻失败，不要先占用静态 IP 再报错
            Map<String, String> bootstrapEnv = DockerBootstrap.buildEnv(properties.getBootstrap());
            Map<String, String> bootstrapSecretEnv = DockerBootstrap.buildSecretEnv(properties.getBootstrap());

            DockerNetworkInfo network = ensureNetwork();
            String subnetCidr = (network != null && network.getSubnet() != null) ? network.getSubnet() : docker.getSubnetCidr();

            List<String> allocatedIps = allocateIps(credential, request.getRegionId(), subnetCidr,
                    docker.getIpStart(), count);
            warnUnsupportedRequestFields(request);

            List<String> createdIds = new ArrayList<String>(count);
            try {
                for (int i = 0; i < count; i++) {
                    Long vmId = (request.getVmIds() != null && i < request.getVmIds().size()) ? request.getVmIds().get(i) : null;
                    String containerName = buildContainerName(vmId, request.getNamePrefix(), i);

                    // 清掉同名遗留容器（上次超时/中断留下的孤儿），否则重试会被名字冲突永久阻塞
                    removeContainerByName(containerName, true);

                    DockerRunSpec runSpec = new DockerRunSpec();
                    runSpec.setName(containerName);
                    runSpec.setImage(image);
                    runSpec.setNetwork(docker.getNetwork());
                    runSpec.setStaticIp(allocatedIps.get(i));
                    runSpec.setCpus(spec.getCpu());
                    runSpec.setMemoryMb(spec.getMemoryMb());
                    runSpec.setPublishDebugPort(docker.isPublishDebugPorts());

                    Map<String, String> labels = new LinkedHashMap<String, String>();
                    labels.put(DockerModelMapper.LABEL_MANAGED, "true");
                    if (vmId != null) {
                        labels.put(DockerModelMapper.LABEL_VM_ID, String.valueOf(vmId));
                    }
                    if (clientToken != null && !clientToken.trim().isEmpty()) {
                        labels.put(DockerModelMapper.LABEL_OPERATION, clientToken.trim());
                    }
                    labels.put(DockerModelMapper.LABEL_ZONE, zoneId);
                    labels.put(DockerModelMapper.LABEL_ROLE, role);
                    if (request.getAffinityGroup() != null && !request.getAffinityGroup().trim().isEmpty()) {
                        labels.put(DockerModelMapper.LABEL_AFFINITY_GROUP, request.getAffinityGroup().trim());
                    }
                    labels.put(DockerModelMapper.LABEL_SUBNET_ID, subnetId);
                    labels.put(DockerModelMapper.LABEL_INSTANCE_TYPE, spec.getInstanceType());
                    labels.put(DockerModelMapper.LABEL_OS_TYPE, osType);
                    if (request.getSystemDiskGb() != null && request.getSystemDiskGb() > 0) {
                        // 开发容器没有真实卷，磁盘容量以标签形式记录并原样上报
                        labels.put(DockerModelMapper.LABEL_DISK_GB, String.valueOf(request.getSystemDiskGb()));
                    }
                    runSpec.setLabels(labels);
                    runSpec.setEnv(bootstrapEnv);
                    runSpec.setSecretEnv(bootstrapSecretEnv);

                    String containerId;
                    try {
                        containerId = dockerEngine.run(runSpec);
                    } catch (RuntimeException ex) {
                        // daemon 可能已创建容器但 CLI 未回传 ID：按确定性名字回收孤儿
                        removeContainerByName(containerName, true);
                        throw ex;
                    }
                    createdIds.add(containerId);
                }
                return createdIds;
            } catch (RuntimeException ex) {
                for (String createdId : createdIds) {
                    try {
                        dockerEngine.rmForce(createdId);
                    } catch (RuntimeException ignored) {
                        // 回滚尽力清理已创建容器
                    }
                }
                releaseReservedIps(allocatedIps);
                throw ex;
            }
        }
    }

    /**
     * 幂等检查：命中同一 clientToken 且分组身份（可用区/子网/角色/机型）完全一致的受管容器；
     * 数量不一致视为不完整分组，直接报错而不是把残缺结果当成成功
     */
    private List<String> findIdempotentGroup(String clientToken, String zoneId, String subnetId,
                                             String role, String instanceType, int count) {
        if (clientToken == null || clientToken.trim().isEmpty()) {
            return null;
        }
        List<DockerPsEntry> existing = dockerEngine.ps(DockerModelMapper.LABEL_OPERATION + "=" + clientToken.trim());
        if (existing.isEmpty()) {
            return null;
        }
        List<String> candidateIds = new ArrayList<String>(existing.size());
        for (DockerPsEntry e : existing) {
            if (e.getId() != null) {
                candidateIds.add(e.getId());
            }
        }
        List<DockerInspectInfo> inspected = dockerEngine.inspectAll(candidateIds, properties.getDocker().getNetwork());
        List<String> matched = new ArrayList<String>();
        for (DockerInspectInfo info : inspected) {
            if (!isManaged(info)) {
                continue;
            }
            Map<String, String> labels = info.getLabels();
            if (!zoneId.equals(labels.get(DockerModelMapper.LABEL_ZONE))) {
                continue;
            }
            if (!subnetId.equals(labels.get(DockerModelMapper.LABEL_SUBNET_ID))) {
                continue;
            }
            if (!role.equals(labels.get(DockerModelMapper.LABEL_ROLE))) {
                continue;
            }
            if (!instanceType.equals(labels.get(DockerModelMapper.LABEL_INSTANCE_TYPE))) {
                continue;
            }
            matched.add(info.getId());
        }
        if (matched.isEmpty()) {
            return null;
        }
        if (matched.size() != count) {
            throw new ProviderException(CODE, "PartialLaunchGroup",
                    "检测到不完整的启动分组: 期望 " + count + " 个容器，实际 " + matched.size()
                            + " 个（clientToken=" + clientToken.trim() + "）");
        }
        return matched;
    }

    /**
     * 分配静态 IP：串行分配并预留，避免并发启动拿到同一个地址
     */
    private List<String> allocateIps(CloudCredential credential, String regionId, String subnetCidr,
                                     String ipStart, int count) {
        synchronized (ipAllocationLock) {
            Set<String> usedIps = collectUsedIps(credential, regionId);
            usedIps.addAll(reservedIps);
            List<String> allocated = new ArrayList<String>(count);
            for (int i = 0; i < count; i++) {
                String ip = IpAllocator.allocate(subnetCidr, ipStart, usedIps);
                usedIps.add(ip);
                allocated.add(ip);
            }
            reservedIps.addAll(allocated);
            return allocated;
        }
    }

    private Set<String> collectUsedIps(CloudCredential credential, String regionId) {
        Set<String> usedIps = new HashSet<String>();
        DockerNetworkInfo net = dockerEngine.networkInspect(properties.getDocker().getNetwork());
        if (net != null && net.getContainerIps() != null) {
            usedIps.addAll(net.getContainerIps().values());
        }
        // 同时收集已停止但保留静态 IP 配置的托管容器，避免 IP 冲突
        for (VmInstance existingVm : listInstances(credential, regionIdOrLocal(regionId), null)) {
            if (existingVm.getPrivateIp() != null && !existingVm.getPrivateIp().isEmpty()) {
                usedIps.add(existingVm.getPrivateIp());
            }
        }
        return usedIps;
    }

    private void releaseReservedIps(List<String> ips) {
        if (ips == null || ips.isEmpty()) {
            return;
        }
        synchronized (ipAllocationLock) {
            reservedIps.removeAll(ips);
        }
    }

    /**
     * 按名字回收容器：docker run 超时/失败时 daemon 可能已创建容器但 CLI 未回传 ID，
     * 容器名由 cloud_vm.id 派生，确定性名字相同即属于同一台虚机
     */
    private void removeContainerByName(String containerName, boolean managedOnly) {
        try {
            DockerInspectInfo leftover = dockerEngine.inspectByName(containerName, properties.getDocker().getNetwork());
            if (leftover == null || leftover.getId() == null) {
                return;
            }
            if (managedOnly && !isManaged(leftover)) {
                log.warn("同名容器存在但不是适配器托管的容器，放弃回收: name={}, id={}",
                        containerName, leftover.getId());
                return;
            }
            log.warn("回收同名遗留容器: name={}, id={}", containerName, leftover.getId());
            dockerEngine.rmForce(leftover.getId());
        } catch (RuntimeException ex) {
            log.warn("回收同名遗留容器失败: name={}, reason={}", containerName, ex.getMessage());
        }
    }

    /**
     * 开发模式不支持的启动参数必须显式告警，不能静默丢弃
     */
    private void warnUnsupportedRequestFields(RunVmRequest request) {
        if (request.getUserData() != null && !request.getUserData().trim().isEmpty()) {
            log.warn("本地 Docker 模式忽略启动请求的 user-data（开发镜像不消费 cloud-init 载荷），SSH 凭据来自 cpa.bootstrap.*");
        }
        if (request.getDataDiskGb() != null && request.getDataDiskGb() > 0) {
            log.warn("本地 Docker 模式不支持独立数据盘，已忽略: dataDiskGb={}", request.getDataDiskGb());
        }
        if (request.isAssignPublicIp()) {
            log.warn("本地 Docker 模式不支持公网 IP，已忽略: assignPublicIp=true");
        }
    }

    private Object launchLock(CloudCredential credential) {
        String key = (credential != null && credential.getId() != null) ? String.valueOf(credential.getId()) : "anonymous";
        Object lock = launchLocks.get(key);
        if (lock == null) {
            Object created = new Object();
            lock = launchLocks.putIfAbsent(key, created);
            if (lock == null) {
                lock = created;
            }
        }
        return lock;
    }

    @Override
    public void startInstance(CloudCredential credential, String regionId, String instanceId) {
        requireManagedContainer(instanceId);
        dockerEngine.start(instanceId);
    }

    @Override
    public void stopInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        requireManagedContainer(instanceId);
        int grace = force ? 0 : properties.getDocker().getStopTimeoutSeconds();
        dockerEngine.stop(instanceId, grace);
    }

    @Override
    public void rebootInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        requireManagedContainer(instanceId);
        int grace = force ? 0 : properties.getDocker().getStopTimeoutSeconds();
        dockerEngine.restart(instanceId, grace);
    }

    @Override
    public void deleteInstance(CloudCredential credential, String regionId, String instanceId,
                               boolean releaseDisks, boolean force) {
        // Docker 容器没有独立磁盘，releaseDisks 被忽略；force 语义与 stopInstance 一致（无优雅停止等待）
        DockerInspectInfo info = dockerEngine.inspect(instanceId, properties.getDocker().getNetwork());
        if (info == null) {
            return;
        }
        if (!isManaged(info)) {
            throw new ProviderException(CODE, "InstanceNotManaged", "拒绝操作非适配器托管容器: " + instanceId);
        }
        dockerEngine.rmForce(instanceId);
        releaseReservedIps(Collections.singletonList(info.getIpAddress()));
    }

    private void requireManagedContainer(String instanceId) {
        DockerInspectInfo info = dockerEngine.inspect(instanceId, properties.getDocker().getNetwork());
        if (info == null) {
            throw new ProviderException(CODE, "InstanceNotFound", "本地容器不存在: " + instanceId);
        }
        if (!isManaged(info)) {
            throw new ProviderException(CODE, "InstanceNotManaged", "拒绝操作非适配器托管容器: " + instanceId);
        }
    }

    public List<String> configuredZones() {
        String raw = properties.getDocker().getZones();
        List<String> zones = new ArrayList<String>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String part : raw.split(",")) {
                String z = part.trim();
                if (!z.isEmpty()) {
                    zones.add(z);
                }
            }
        }
        if (zones.isEmpty()) {
            zones.add("devnet-1");
        }
        return zones;
    }

    private String resolveZone(String zoneId) {
        if (zoneId != null && !zoneId.trim().isEmpty()) {
            return zoneId.trim();
        }
        return configuredZones().get(0);
    }

    private String resolveSubnet(String subnetId, String zoneId) {
        if (subnetId == null || subnetId.trim().isEmpty() || "subnet-devnet".equals(subnetId.trim())) {
            return "subnet-" + zoneId;
        }
        return subnetId.trim();
    }

    private String resolveImage(String requestedImage) {
        if (requestedImage != null && !requestedImage.trim().isEmpty()) {
            return requestedImage.trim();
        }
        List<Image> images = DockerModelMapper.parseImages(properties.getDocker().getImages());
        return images.isEmpty() ? "cpa-dev-vm:ubuntu-22.04" : images.get(0).getImageId();
    }

    private String resolveOsType(String imageId, String requestedOsType) {
        if (requestedOsType != null && !requestedOsType.trim().isEmpty()) {
            return requestedOsType.trim();
        }
        for (Image img : DockerModelMapper.parseImages(properties.getDocker().getImages())) {
            if (imageId.equals(img.getImageId())) {
                return img.getOsType();
            }
        }
        return "ubuntu";
    }

    private InstanceSpec resolveSpec(String instanceType) {
        List<InstanceSpec> specs = DockerModelMapper.parseSpecs(properties.getDocker().getInstanceSpecs());
        if (instanceType != null && !instanceType.trim().isEmpty()) {
            for (InstanceSpec s : specs) {
                if (instanceType.trim().equals(s.getInstanceType())) {
                    return s;
                }
            }
            throw new ProviderException(CODE, "InvalidInstanceType", "本地 Docker 模式不支持该实例规格: " + instanceType);
        }
        String defaultType = properties.getVm().getDefaultInstanceType().get(CODE);
        if (defaultType != null) {
            for (InstanceSpec s : specs) {
                if (defaultType.equals(s.getInstanceType())) {
                    return s;
                }
            }
        }
        if (!specs.isEmpty()) {
            return specs.get(0);
        }
        InstanceSpec fallback = new InstanceSpec();
        fallback.setInstanceType("dev-2vcpu-4gb");
        fallback.setCpu(2);
        fallback.setMemoryMb(4096);
        fallback.setMemoryGb(4);
        fallback.setArch("x86_64");
        return fallback;
    }

    private static String buildContainerName(Long vmId, String namePrefix, int index) {
        if (vmId != null) {
            return "cpa-vm-" + vmId;
        }
        String prefix = (namePrefix == null || namePrefix.trim().isEmpty()) ? "cpa-vm-" : namePrefix.trim();
        String sanitized = prefix.replaceAll("[^a-zA-Z0-9_.-]", "-");
        if (!Character.isLetterOrDigit(sanitized.charAt(0))) {
            sanitized = "cpa-" + sanitized;
        }
        String suffix = UUID.randomUUID().toString().substring(0, 8) + "-" + index;
        String name = sanitized + suffix;
        return name.length() > 64 ? name.substring(0, 64) : name;
    }

    private static boolean isManaged(DockerInspectInfo info) {
        return info != null && info.getLabels() != null && "true".equals(info.getLabels().get(DockerModelMapper.LABEL_MANAGED));
    }

    private static String regionIdOrLocal(String regionId) {
        return (regionId == null || regionId.trim().isEmpty()) ? REGION_ID : regionId;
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
        if (filter.getSubnetId() != null) {
            String normalizedFilterSubnet = "subnet-devnet".equals(filter.getSubnetId())
                    ? "subnet-" + configuredZones().get(0) : filter.getSubnetId();
            if (!normalizedFilterSubnet.equals(vm.getSubnetId())) {
                return false;
            }
        }
        if (filter.getZoneId() != null && !filter.getZoneId().equals(vm.getZoneId())) {
            return false;
        }
        if (filter.getPlacementRole() != null && !filter.getPlacementRole().equals(vm.getPlacementRole())) {
            return false;
        }
        return true;
    }
}
