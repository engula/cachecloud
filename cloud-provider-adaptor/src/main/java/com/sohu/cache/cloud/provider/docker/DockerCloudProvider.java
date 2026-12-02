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

/**
 * 本地开发模式 Docker 云厂商实现（仅允许在 local* profile 下启用），将容器模拟为带静态 IP 与 SSH 的云主机
 */
@Component("dockerCloudProvider")
@ConditionalOnProperty(prefix = "cpa.docker", name = "enabled", havingValue = "true")
public class DockerCloudProvider implements CloudProvider {

    public static final String CODE = "docker";
    public static final String REGION_ID = "local";
    public static final String VPC_ID = "vpc-local";

    private final DockerEngine dockerEngine;
    private final CpaProperties properties;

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

        List<Subnet> result = new ArrayList<Subnet>();
        for (String z : configuredZones()) {
            if (zoneId != null && !zoneId.isEmpty() && !zoneId.equals(z)) {
                continue;
            }
            String subId = "subnet-" + z;
            result.add(new Subnet(subId, VPC_ID, z, subId, cidr, available));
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
    public synchronized List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken) {
        CpaProperties.Docker docker = properties.getDocker();

        // 按 clientToken 幂等检查是否已创建对应托管容器
        if (clientToken != null && !clientToken.trim().isEmpty()) {
            List<DockerPsEntry> existing = dockerEngine.ps(DockerModelMapper.LABEL_OPERATION + "=" + clientToken.trim());
            if (!existing.isEmpty()) {
                List<String> candidateIds = new ArrayList<String>(existing.size());
                for (DockerPsEntry e : existing) {
                    if (e.getId() != null) {
                        candidateIds.add(e.getId());
                    }
                }
                List<DockerInspectInfo> inspected = dockerEngine.inspectAll(candidateIds, docker.getNetwork());
                List<String> managedIds = new ArrayList<String>();
                for (DockerInspectInfo info : inspected) {
                    if (isManaged(info)) {
                        managedIds.add(info.getId());
                    }
                }
                if (!managedIds.isEmpty()) {
                    return managedIds;
                }
            }
        }

        String image = resolveImage(request.getImageId());
        if (!dockerEngine.imageExists(image)) {
            throw new ProviderException(CODE, "ImageNotFound",
                    "镜像不存在, 请先构建: docker build -t " + image + " cloud-provider-adaptor/docker/dev-vm");
        }

        DockerNetworkInfo network = ensureNetwork();
        String subnetCidr = (network != null && network.getSubnet() != null) ? network.getSubnet() : docker.getSubnetCidr();
        Set<String> usedIps = new HashSet<String>();
        if (network != null && network.getContainerIps() != null) {
            usedIps.addAll(network.getContainerIps().values());
        }
        // 同时收集已停止但保留静态 IP 配置的托管容器，避免 IP 冲突
        for (VmInstance existingVm : listInstances(credential, regionIdOrLocal(request.getRegionId()), null)) {
            if (existingVm.getPrivateIp() != null && !existingVm.getPrivateIp().isEmpty()) {
                usedIps.add(existingVm.getPrivateIp());
            }
        }

        InstanceSpec spec = resolveSpec(request.getInstanceType());
        String zoneId = resolveZone(request.getZoneId());
        String subnetId = resolveSubnet(request.getSubnetId(), zoneId);
        String role = (request.getPlacementRole() == null || request.getPlacementRole().trim().isEmpty())
                ? "ANY" : request.getPlacementRole().trim();
        String osType = resolveOsType(image, request.getOsType());
        int count = Math.max(1, request.getCount());
        Map<String, String> bootstrapEnv = DockerBootstrap.buildEnv(properties.getBootstrap());

        // 预先分配全部静态 IP，避免批量创建中途因 IP 耗尽残留孤儿容器
        List<String> allocatedIps = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            String ip = IpAllocator.allocate(subnetCidr, docker.getIpStart(), usedIps);
            usedIps.add(ip);
            allocatedIps.add(ip);
        }

        List<String> createdIds = new ArrayList<String>(count);
        try {
            for (int i = 0; i < count; i++) {
                Long vmId = (request.getVmIds() != null && i < request.getVmIds().size()) ? request.getVmIds().get(i) : null;
                String containerName = buildContainerName(vmId, request.getNamePrefix(), i);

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
                runSpec.setLabels(labels);
                runSpec.setEnv(bootstrapEnv);

                String containerId = dockerEngine.run(runSpec);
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
            throw ex;
        }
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
    public void deleteInstance(CloudCredential credential, String regionId, String instanceId) {
        DockerInspectInfo info = dockerEngine.inspect(instanceId, properties.getDocker().getNetwork());
        if (info == null) {
            return;
        }
        if (!isManaged(info)) {
            throw new ProviderException(CODE, "InstanceNotManaged", "拒绝操作非适配器托管容器: " + instanceId);
        }
        dockerEngine.rmForce(instanceId);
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
