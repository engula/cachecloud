package com.sohu.cache.cloud.provider.aws;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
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
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.security.HmacSigner;
import com.sohu.cache.cloud.vm.SshKeyPairService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.AuthorizeSecurityGroupIngressRequest;
import software.amazon.awssdk.services.ec2.model.AvailabilityZone;
import software.amazon.awssdk.services.ec2.model.BlockDeviceMapping;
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
import software.amazon.awssdk.services.ec2.model.EbsBlockDevice;
import software.amazon.awssdk.services.ec2.model.EbsInstanceBlockDeviceSpecification;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.ImportKeyPairRequest;
import software.amazon.awssdk.services.ec2.model.ImportKeyPairResponse;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceBlockDeviceMapping;
import software.amazon.awssdk.services.ec2.model.InstanceBlockDeviceMappingSpecification;
import software.amazon.awssdk.services.ec2.model.InstanceNetworkInterfaceSpecification;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;
import software.amazon.awssdk.services.ec2.model.ModifyInstanceAttributeRequest;
import software.amazon.awssdk.services.ec2.model.InstanceTypeOffering;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.IpRange;
import software.amazon.awssdk.services.ec2.model.KeyPairInfo;
import software.amazon.awssdk.services.ec2.model.LocationType;
import software.amazon.awssdk.services.ec2.model.Placement;
import software.amazon.awssdk.services.ec2.model.RebootInstancesRequest;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.ResourceType;
import software.amazon.awssdk.services.ec2.model.RunInstancesRequest;
import software.amazon.awssdk.services.ec2.model.RunInstancesResponse;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.StartInstancesRequest;
import software.amazon.awssdk.services.ec2.model.StopInstancesRequest;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.TagSpecification;
import software.amazon.awssdk.services.ec2.model.TerminateInstancesRequest;
import software.amazon.awssdk.services.ec2.model.VolumeType;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * AWS EC2 / VPC / STS 云厂商实现（§3.9, §3.10, §3.14, §3.17）：
 * 所有 SDK v2 调用经 invoke() 将 AwsServiceException / SdkClientException 映射为 ProviderException（含限流标记）。
 */
@Component("awsCloudProvider")
public class AwsCloudProvider implements CloudProvider {

    public static final String CODE = "aws";

    private static final Logger log = LoggerFactory.getLogger(AwsCloudProvider.class);

    private static final int BATCH_SIZE = 100;
    private static final int MAX_SPEC_PAGES = 20;
    private static final int MAX_LIST_PAGES = 50;
    /** DescribeImages 单页最大条数（EC2 上限 1000） */
    private static final int IMAGE_PAGE_SIZE = 1000;
    /**
     * AMI 未上报 RootDeviceName 时的兜底根设备名：项目使用的 Canonical/Debian/CentOS 系 AMI 根设备均为 /dev/sda1。
     * 若实际 AMI 使用其它根设备名，EC2 会直接返回 InvalidBlockDeviceMapping（快速失败），而不是静默挂错根盘。
     */
    static final String DEFAULT_ROOT_DEVICE_NAME = "/dev/sda1";

    private final AwsClientFactory clientFactory;
    private final CpaProperties properties;

    public AwsCloudProvider(AwsClientFactory clientFactory, CpaProperties properties) {
        this.clientFactory = clientFactory;
        this.properties = properties == null ? new CpaProperties() : properties;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "AWS (Amazon Web Services)";
    }

    // ---- 凭证校验与元数据 ----

    @Override
    public CallerIdentity verifyCredential(CloudCredential credential) {
        return invoke(() -> {
            try (AwsClientFactory.StsClientHandle handle = clientFactory.openStsClient(credential)) {
                GetCallerIdentityResponse resp = handle.client().getCallerIdentity();
                return AwsModelMapper.toCallerIdentity(resp);
            }
        });
    }

    @Override
    public List<Region> listRegions(CloudCredential credential) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, clientFactory.defaultRegion());
            DescribeRegionsResponse resp = ec2.describeRegions(
                    DescribeRegionsRequest.builder().allRegions(false).build());
            List<Region> result = new ArrayList<Region>();
            if (resp != null && resp.regions() != null) {
                for (software.amazon.awssdk.services.ec2.model.Region r : resp.regions()) {
                    Region mapped = AwsModelMapper.toRegion(r);
                    if (mapped != null) {
                        result.add(mapped);
                    }
                }
            }
            return result;
        });
    }

    @Override
    public List<Zone> listZones(CloudCredential credential, String regionId) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            DescribeAvailabilityZonesResponse resp = ec2.describeAvailabilityZones(
                    DescribeAvailabilityZonesRequest.builder()
                            .filters(Filter.builder().name("state").values("available").build())
                            .build());
            List<Zone> result = new ArrayList<Zone>();
            if (resp != null && resp.availabilityZones() != null) {
                for (AvailabilityZone az : resp.availabilityZones()) {
                    Zone mapped = AwsModelMapper.toZone(regionId, az);
                    if (mapped != null) {
                        result.add(mapped);
                    }
                }
            }
            return result;
        });
    }

    @Override
    public List<InstanceSpec> listInstanceSpecs(CloudCredential credential, String regionId, String zoneId) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            List<InstanceSpec> result = new ArrayList<InstanceSpec>();
            if (!isBlank(zoneId)) {
                List<String> availableTypes = queryZoneOfferings(ec2, zoneId.trim());
                if (availableTypes.isEmpty()) {
                    return result;
                }
                for (int i = 0; i < availableTypes.size(); i += BATCH_SIZE) {
                    List<String> batch = availableTypes.subList(i, Math.min(availableTypes.size(), i + BATCH_SIZE));
                    DescribeInstanceTypesResponse resp = ec2.describeInstanceTypes(
                            DescribeInstanceTypesRequest.builder().instanceTypesWithStrings(batch).build());
                    appendSpecs(resp, true, result);
                }
                return result;
            }

            String nextToken = null;
            for (int page = 0; page < MAX_SPEC_PAGES; page++) {
                DescribeInstanceTypesRequest.Builder builder = DescribeInstanceTypesRequest.builder()
                        .maxResults(BATCH_SIZE);
                if (!isBlank(nextToken)) {
                    builder.nextToken(nextToken);
                }
                DescribeInstanceTypesResponse resp = ec2.describeInstanceTypes(builder.build());
                appendSpecs(resp, true, result);
                nextToken = resp == null ? null : resp.nextToken();
                if (isBlank(nextToken)) {
                    break;
                }
            }
            return result;
        });
    }

    @Override
    public List<Image> listImages(CloudCredential credential, String regionId, String osType) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            List<String> owners = resolveImageOwners();
            List<Image> result = new ArrayList<Image>();
            String filterOs = isBlank(osType) ? null : osType.trim().toLowerCase(Locale.ROOT);
            String nextToken = null;
            for (int page = 0; page < MAX_LIST_PAGES; page++) {
                DescribeImagesRequest.Builder builder = DescribeImagesRequest.builder()
                        .owners(owners)
                        .maxResults(IMAGE_PAGE_SIZE)
                        .filters(
                                Filter.builder().name("state").values("available").build(),
                                Filter.builder().name("virtualization-type").values("hvm").build(),
                                Filter.builder().name("root-device-type").values("ebs").build());
                if (!isBlank(nextToken)) {
                    builder.nextToken(nextToken);
                }
                DescribeImagesResponse resp = ec2.describeImages(builder.build());
                if (resp != null && resp.images() != null) {
                    for (software.amazon.awssdk.services.ec2.model.Image row : resp.images()) {
                        Image mapped = AwsModelMapper.toImage(row);
                        if (mapped != null && (filterOs == null || filterOs.equalsIgnoreCase(mapped.getOsType()))) {
                            result.add(mapped);
                        }
                    }
                }
                nextToken = resp == null ? null : resp.nextToken();
                if (isBlank(nextToken)) {
                    break;
                }
            }
            if (!isBlank(nextToken)) {
                log.warn("AWS DescribeImages 分页达到上限({} 页)，镜像目录可能被截断", MAX_LIST_PAGES);
            }
            return result;
        });
    }

    private List<String> resolveImageOwners() {
        String rawOwners = properties.getProvider().getAws().getImageOwnerIds();
        List<String> owners = new ArrayList<String>();
        if (!isBlank(rawOwners)) {
            for (String part : rawOwners.split(",")) {
                if (!isBlank(part)) {
                    owners.add(part.trim());
                }
            }
        }
        if (owners.isEmpty()) {
            owners = Arrays.asList("amazon", "099720109477");
        }
        return owners;
    }

    // ---- 网络 ----

    @Override
    public List<Vpc> listVpcs(CloudCredential credential, String regionId, Collection<String> vpcIds) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            List<Vpc> result = new ArrayList<Vpc>();
            String nextToken = null;
            for (int page = 0; page < MAX_LIST_PAGES; page++) {
                DescribeVpcsRequest.Builder builder = DescribeVpcsRequest.builder();
                if (vpcIds != null && !vpcIds.isEmpty()) {
                    builder.vpcIds(new ArrayList<String>(vpcIds));
                }
                if (!isBlank(nextToken)) {
                    builder.nextToken(nextToken);
                }
                DescribeVpcsResponse resp = ec2.describeVpcs(builder.build());
                if (resp != null && resp.vpcs() != null) {
                    for (software.amazon.awssdk.services.ec2.model.Vpc v : resp.vpcs()) {
                        Vpc mapped = AwsModelMapper.toVpc(v);
                        if (mapped != null) {
                            result.add(mapped);
                        }
                    }
                }
                nextToken = resp == null ? null : resp.nextToken();
                if (isBlank(nextToken)) {
                    break;
                }
            }
            if (!isBlank(nextToken)) {
                log.warn("AWS DescribeVpcs 分页达到上限({} 页)，VPC 列表可能被截断", MAX_LIST_PAGES);
            }
            return result;
        });
    }

    @Override
    public String createVpc(CloudCredential credential, String regionId, String name, String cidr, String description) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            CreateVpcResponse resp = ec2.createVpc(CreateVpcRequest.builder().cidrBlock(cidr).build());
            String vpcId = (resp != null && resp.vpc() != null) ? resp.vpc().vpcId() : null;
            if (!isBlank(vpcId) && !isBlank(name)) {
                ec2.createTags(CreateTagsRequest.builder()
                        .resources(vpcId)
                        .tags(Tag.builder().key("Name").value(name.trim()).build())
                        .build());
            }
            return vpcId;
        });
    }

    @Override
    public void deleteVpc(CloudCredential credential, String regionId, String vpcId) {
        invoke(() -> {
            clientFactory.ec2Client(credential, regionId)
                    .deleteVpc(DeleteVpcRequest.builder().vpcId(vpcId).build());
            return null;
        });
    }

    @Override
    public List<Subnet> listSubnets(CloudCredential credential, String regionId, String vpcId, String zoneId) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            List<Filter> filters = new ArrayList<Filter>();
            if (!isBlank(vpcId)) {
                filters.add(Filter.builder().name("vpc-id").values(vpcId.trim()).build());
            }
            if (!isBlank(zoneId)) {
                filters.add(Filter.builder().name("availability-zone").values(zoneId.trim()).build());
            }
            List<Subnet> result = new ArrayList<Subnet>();
            String nextToken = null;
            for (int page = 0; page < MAX_LIST_PAGES; page++) {
                DescribeSubnetsRequest.Builder builder = DescribeSubnetsRequest.builder();
                if (!filters.isEmpty()) {
                    builder.filters(filters);
                }
                if (!isBlank(nextToken)) {
                    builder.nextToken(nextToken);
                }
                DescribeSubnetsResponse resp = ec2.describeSubnets(builder.build());
                if (resp != null && resp.subnets() != null) {
                    for (software.amazon.awssdk.services.ec2.model.Subnet s : resp.subnets()) {
                        Subnet mapped = AwsModelMapper.toSubnet(s);
                        if (mapped != null) {
                            result.add(mapped);
                        }
                    }
                }
                nextToken = resp == null ? null : resp.nextToken();
                if (isBlank(nextToken)) {
                    break;
                }
            }
            if (!isBlank(nextToken)) {
                log.warn("AWS DescribeSubnets 分页达到上限({} 页)，子网列表可能被截断", MAX_LIST_PAGES);
            }
            return result;
        });
    }

    @Override
    public String createSubnet(CloudCredential credential, String regionId, String zoneId, String vpcId, String name, String cidr) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            CreateSubnetResponse resp = ec2.createSubnet(CreateSubnetRequest.builder()
                    .vpcId(vpcId)
                    .availabilityZone(zoneId)
                    .cidrBlock(cidr)
                    .build());
            String subnetId = (resp != null && resp.subnet() != null) ? resp.subnet().subnetId() : null;
            if (!isBlank(subnetId) && !isBlank(name)) {
                ec2.createTags(CreateTagsRequest.builder()
                        .resources(subnetId)
                        .tags(Tag.builder().key("Name").value(name.trim()).build())
                        .build());
            }
            return subnetId;
        });
    }

    @Override
    public void deleteSubnet(CloudCredential credential, String regionId, String subnetId) {
        invoke(() -> {
            clientFactory.ec2Client(credential, regionId)
                    .deleteSubnet(DeleteSubnetRequest.builder().subnetId(subnetId).build());
            return null;
        });
    }

    @Override
    public String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, SecurityGroupSpec spec) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            String sgName = (spec == null || isBlank(spec.getName())) ? "cachecloud-redis-sg" : spec.getName().trim();

            SecurityGroup existingSg = findSecurityGroup(ec2, vpcId, sgName);
            String sgId;
            Set<String> existingRules = new HashSet<String>();
            if (existingSg != null) {
                sgId = existingSg.groupId();
                collectExistingIngressRules(existingSg, existingRules);
            } else {
                try {
                    CreateSecurityGroupResponse created = ec2.createSecurityGroup(CreateSecurityGroupRequest.builder()
                            .vpcId(vpcId)
                            .groupName(sgName)
                            .description("CacheCloud Redis managed security group")
                            .build());
                    sgId = created == null ? null : created.groupId();
                } catch (Ec2Exception ex) {
                    String errCode = ex.awsErrorDetails() == null ? null : ex.awsErrorDetails().errorCode();
                    if ("InvalidGroup.Duplicate".equals(errCode)) {
                        SecurityGroup raced = findSecurityGroup(ec2, vpcId, sgName);
                        sgId = raced == null ? null : raced.groupId();
                        if (raced != null) {
                            collectExistingIngressRules(raced, existingRules);
                        }
                    } else {
                        throw ex;
                    }
                }
            }
            if (isBlank(sgId)) {
                throw new ProviderException(CODE, "SecurityGroupCreateFailed", "未能获取或创建 AWS 安全组 ID");
            }

            List<IpPermission> toAuthorize = new ArrayList<IpPermission>();
            if (spec != null) {
                if (spec.getSshCidrs() != null) {
                    for (String cidr : spec.getSshCidrs()) {
                        addMissingPermission("tcp", 22, 22, cidr, "CacheCloud SSH", existingRules, toAuthorize);
                    }
                }
                if (spec.getRedisCidrs() != null) {
                    for (String cidr : spec.getRedisCidrs()) {
                        addMissingPermission("tcp", 6379, 65535, cidr, "CacheCloud Redis", existingRules, toAuthorize);
                    }
                }
                if (spec.getIntraCidrs() != null) {
                    // 每个子网一条「放通全部」规则：多子网部署时缺一条副本就无法与主节点通信
                    for (String cidr : spec.getIntraCidrs()) {
                        addMissingPermission("-1", null, null, cidr, "CacheCloud Intra-Subnet", existingRules, toAuthorize);
                    }
                }
            }
            if (!toAuthorize.isEmpty()) {
                authorizeIngressIdempotently(ec2, sgId, toAuthorize);
            }
            return sgId;
        });
    }

    @Override
    public SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId, String keyPairName, String publicKeyBody) {
        if (isBlank(keyPairName) || isBlank(publicKeyBody)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "AWS SSH 密钥对名称与公钥内容不能为空");
        }
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            String trimmedName = keyPairName.trim();
            String trimmedPub = publicKeyBody.trim();
            String sha256Hex = SshKeyPairService.publicKeyFingerprint(trimmedPub);
            String md5Hex = sshPublicKeyMd5Hex(trimmedPub);

            KeyPairInfo existing = findKeyPairByName(ec2, trimmedName);
            if (existing != null) {
                if (fingerprintMatches(existing.keyFingerprint(), md5Hex, sha256Hex)) {
                    return new SshKeyPairRef(existing.keyName(),
                            !isBlank(existing.keyFingerprint()) ? existing.keyFingerprint() : sha256Hex,
                            false);
                }
                String suffix = sha256Hex.length() >= 8 ? sha256Hex.substring(0, 8) : sha256Hex;
                String versionedName = trimmedName + "-" + suffix;
                KeyPairInfo versioned = findKeyPairByName(ec2, versionedName);
                if (versioned != null) {
                    return new SshKeyPairRef(versioned.keyName(),
                            !isBlank(versioned.keyFingerprint()) ? versioned.keyFingerprint() : sha256Hex,
                            false);
                }
                return importKeyPair(ec2, versionedName, trimmedPub, sha256Hex);
            }
            return importKeyPair(ec2, trimmedName, trimmedPub, sha256Hex);
        });
    }

    // ---- 云主机生命周期 ----

    @Override
    public List<VmInstance> listInstances(CloudCredential credential, String regionId, VmFilter filter) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            List<String> instanceIds = filter == null || filter.getInstanceIds() == null
                    ? Collections.<String>emptyList()
                    : new ArrayList<String>(filter.getInstanceIds());
            List<String> privateIps = filter == null || filter.getPrivateIps() == null
                    ? Collections.<String>emptyList()
                    : new ArrayList<String>(filter.getPrivateIps());

            // instance-id 与 private-ip-address 是两个独立维度：EC2 的多个 Filter 之间是 AND 关系，
            // 组合成笛卡尔积会漏掉「id 在第 1 批、ip 在第 2 批」的实例，因此按维度分别查询后合并（并集语义）
            Map<String, VmInstance> merged = new LinkedHashMap<String, VmInstance>();
            boolean hasIds = !instanceIds.isEmpty();
            boolean hasIps = !privateIps.isEmpty();
            if (!hasIds && !hasIps) {
                queryInstancesBatch(ec2, filter, null, null, merged);
            } else {
                if (hasIds) {
                    for (List<String> idChunk : chunkList(instanceIds, BATCH_SIZE)) {
                        queryInstancesBatch(ec2, filter, idChunk, null, merged);
                    }
                }
                if (hasIps) {
                    for (List<String> ipChunk : chunkList(privateIps, BATCH_SIZE)) {
                        queryInstancesBatch(ec2, filter, null, ipChunk, merged);
                    }
                }
            }
            return new ArrayList<VmInstance>(merged.values());
        });
    }

    @Override
    public VmInstance getInstance(CloudCredential credential, String regionId, String instanceId) {
        if (isBlank(instanceId)) {
            return null;
        }
        VmFilter filter = new VmFilter();
        filter.setInstanceIds(Collections.singletonList(instanceId.trim()));
        try {
            List<VmInstance> list = listInstances(credential, regionId, filter);
            return list.isEmpty() ? null : list.get(0);
        } catch (ProviderException ex) {
            if ("InvalidInstanceID.NotFound".equals(ex.getProviderErrorCode())) {
                return null;
            }
            throw ex;
        }
    }

    @Override
    public List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken) {
        return invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, request.getRegionId());
            RunInstancesRequest sdkReq = buildRunInstancesRequest(request, clientToken, resolveRootDeviceName(ec2, request));
            RunInstancesResponse resp = ec2.runInstances(sdkReq);
            if (resp == null || resp.instances() == null || resp.instances().isEmpty()) {
                return Collections.emptyList();
            }
            List<String> ids = new ArrayList<String>(resp.instances().size());
            for (Instance inst : resp.instances()) {
                if (inst != null && !isBlank(inst.instanceId())) {
                    ids.add(inst.instanceId());
                }
            }
            applyInstanceNames(ec2, request, clientToken, ids);
            return ids;
        });
    }

    /**
     * 为批次内每个实例打上唯一的 Name 标签：
     * EC2 的 tagSpecification 对整批实例生效（同一批只能有一个 Name），因此实例名在创建完成后逐个打标签。
     * 名称格式为 {@code <namePrefix>-<clientToken 摘要 8 位>-<批内序号>}：
     * 摘要用于区分同一次创建中的不同分组（多可用区/多子网分组各自持有不同的 clientToken），
     * 序号用于区分同一分组内的实例，因此每个实例的名字都唯一且可复现。
     */
    private void applyInstanceNames(Ec2Client ec2, RunVmRequest request, String clientToken, List<String> instanceIds) {
        if (instanceIds == null || instanceIds.isEmpty()) {
            return;
        }
        for (int i = 0; i < instanceIds.size(); i++) {
            String instanceId = instanceIds.get(i);
            if (isBlank(instanceId)) {
                continue;
            }
            String name = buildInstanceName(request.getNamePrefix(), clientToken, i + 1);
            try {
                ec2.createTags(CreateTagsRequest.builder()
                        .resources(instanceId)
                        .tags(Tag.builder().key("Name").value(name).build())
                        .build());
            } catch (RuntimeException ex) {
                // 打标签失败不影响实例本身（实例已创建，只是缺少唯一名称），记录告警后继续
                log.warn("AWS 设置实例 Name 标签失败，实例名称可能缺失: instanceId={}, message={}",
                        instanceId, ex.getMessage());
            }
        }
    }

    /**
     * 构造实例唯一名称：{@code <namePrefix>-<clientToken 摘要 8 位>-<批内序号>}
     */
    static String buildInstanceName(String namePrefix, String clientToken, int index) {
        String prefix = isBlank(namePrefix) ? "cpa-vm" : trimTrailingDash(namePrefix.trim());
        if (isBlank(clientToken)) {
            return prefix + "-" + index;
        }
        String hash = HmacSigner.sha256Hex(clientToken.trim().getBytes(StandardCharsets.UTF_8)).substring(0, 8);
        return prefix + "-" + hash + "-" + index;
    }

    @Override
    public void startInstance(CloudCredential credential, String regionId, String instanceId) {
        invoke(() -> {
            clientFactory.ec2Client(credential, regionId)
                    .startInstances(StartInstancesRequest.builder().instanceIds(instanceId).build());
            return null;
        });
    }

    @Override
    public void stopInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        invoke(() -> {
            clientFactory.ec2Client(credential, regionId)
                    .stopInstances(StopInstancesRequest.builder().instanceIds(instanceId).force(force).build());
            return null;
        });
    }

    @Override
    public void rebootInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        invoke(() -> {
            clientFactory.ec2Client(credential, regionId)
                    .rebootInstances(RebootInstancesRequest.builder().instanceIds(instanceId).build());
            return null;
        });
    }

    @Override
    public void deleteInstance(CloudCredential credential, String regionId, String instanceId,
                               boolean releaseDisks, boolean force) {
        invoke(() -> {
            Ec2Client ec2 = clientFactory.ec2Client(credential, regionId);
            if (!releaseDisks) {
                // 保留磁盘：先把块设备映射的 deleteOnTermination 清掉，否则实例终止时 EBS 卷会被一并删除
                clearDeleteOnTermination(ec2, instanceId);
            }
            // AWS 的终止实例没有 force 等价语义（没有对应的 DeleteInstance 强制选项）
            ec2.terminateInstances(TerminateInstancesRequest.builder().instanceIds(instanceId).build());
            return null;
        });
    }

    /**
     * 清除实例块设备映射上的 deleteOnTermination 标记，使 EBS 卷在实例终止后保留
     */
    private void clearDeleteOnTermination(Ec2Client ec2, String instanceId) {
        List<InstanceBlockDeviceMappingSpecification> mappings =
                new ArrayList<InstanceBlockDeviceMappingSpecification>();
        try {
            DescribeInstancesResponse resp = ec2.describeInstances(DescribeInstancesRequest.builder()
                    .filters(Filter.builder().name("instance-id").values(instanceId).build())
                    .build());
            if (resp != null && resp.reservations() != null) {
                for (Reservation res : resp.reservations()) {
                    if (res == null || res.instances() == null) {
                        continue;
                    }
                    for (Instance inst : res.instances()) {
                        if (inst == null || inst.blockDeviceMappings() == null) {
                            continue;
                        }
                        for (InstanceBlockDeviceMapping bdm : inst.blockDeviceMappings()) {
                            if (bdm == null || bdm.ebs() == null) {
                                continue;
                            }
                            EbsInstanceBlockDeviceSpecification.Builder ebs =
                                    EbsInstanceBlockDeviceSpecification.builder().deleteOnTermination(false);
                            if (!isBlank(bdm.ebs().volumeId())) {
                                ebs.volumeId(bdm.ebs().volumeId());
                            }
                            mappings.add(InstanceBlockDeviceMappingSpecification.builder()
                                    .deviceName(bdm.deviceName())
                                    .ebs(ebs.build())
                                    .build());
                        }
                    }
                }
            }
        } catch (AwsServiceException ex) {
            String errCode = (ex.awsErrorDetails() != null && !isBlank(ex.awsErrorDetails().errorCode()))
                    ? ex.awsErrorDetails().errorCode() : "AwsServiceError";
            log.warn("AWS 查询实例 {} 的块设备映射失败({})，无法保留 EBS 卷，实例终止后磁盘将被删除",
                    instanceId, errCode);
            throw ex;
        }
        if (mappings.isEmpty()) {
            return;
        }
        ec2.modifyInstanceAttribute(ModifyInstanceAttributeRequest.builder()
                .instanceId(instanceId)
                .blockDeviceMappings(mappings)
                .build());
    }

    // ---- 内部构造与工具方法 ----

    RunInstancesRequest buildRunInstancesRequest(RunVmRequest request, String clientToken) {
        return buildRunInstancesRequest(request, clientToken, request.getRootDeviceName());
    }

    RunInstancesRequest buildRunInstancesRequest(RunVmRequest request, String clientToken, String rootDeviceName) {
        int count = Math.max(1, request.getCount());
        RunInstancesRequest.Builder builder = RunInstancesRequest.builder()
                .imageId(request.getImageId())
                .instanceType(request.getInstanceType())
                .minCount(count)
                .maxCount(count);

        if (!isBlank(request.getZoneId())) {
            builder.placement(Placement.builder().availabilityZone(request.getZoneId().trim()).build());
        }
        if (!isBlank(clientToken)) {
            builder.clientToken(clientToken.trim());
        }
        if (!isBlank(request.getSshKeyPairName())) {
            builder.keyName(request.getSshKeyPairName().trim());
        }
        // userData 已由 CloudInitUserData.renderBase64 编码，按约定原样透传（严禁二次 Base64）
        if (!isBlank(request.getUserData())) {
            builder.userData(request.getUserData());
        }

        // AWS 规则（§3.9）：开启公网 IP 时必须通过 NetworkInterfaces 指定 subnetId/groups/associatePublicIpAddress，不能同时设顶层 subnetId/securityGroupIds
        if (request.isAssignPublicIp()) {
            InstanceNetworkInterfaceSpecification.Builder nic = InstanceNetworkInterfaceSpecification.builder()
                    .deviceIndex(0)
                    .associatePublicIpAddress(true);
            if (!isBlank(request.getSubnetId())) {
                nic.subnetId(request.getSubnetId().trim());
            }
            if (!isBlank(request.getSecurityGroupId())) {
                nic.groups(request.getSecurityGroupId().trim());
            }
            builder.networkInterfaces(nic.build());
        } else {
            if (!isBlank(request.getSubnetId())) {
                builder.subnetId(request.getSubnetId().trim());
            }
            if (!isBlank(request.getSecurityGroupId())) {
                builder.securityGroupIds(request.getSecurityGroupId().trim());
            }
        }

        List<BlockDeviceMapping> bdms = new ArrayList<BlockDeviceMapping>();
        if (request.getSystemDiskGb() != null && request.getSystemDiskGb() > 0) {
            // 根设备名必须与 AMI 的 RootDeviceName 完全一致，否则 EC2 返回 InvalidBlockDeviceMapping；
            // 严禁按客户端传入的 osType 猜测（osType 可选且未校验）
            String rootDev = isBlank(rootDeviceName) ? DEFAULT_ROOT_DEVICE_NAME : rootDeviceName.trim();
            bdms.add(BlockDeviceMapping.builder()
                    .deviceName(rootDev)
                    .ebs(EbsBlockDevice.builder()
                            .volumeSize(request.getSystemDiskGb())
                            .volumeType(VolumeType.GP3)
                            .deleteOnTermination(true)
                            .build())
                    .build());
        }
        if (request.getDataDiskGb() != null && request.getDataDiskGb() > 0) {
            bdms.add(BlockDeviceMapping.builder()
                    .deviceName("/dev/xvdb")
                    .ebs(EbsBlockDevice.builder()
                            .volumeSize(request.getDataDiskGb())
                            .volumeType(VolumeType.GP3)
                            .deleteOnTermination(true)
                            .build())
                    .build());
        }
        if (!bdms.isEmpty()) {
            builder.blockDeviceMappings(bdms);
        }

        List<Tag> tags = new ArrayList<Tag>();
        // Name 标签不在此处设置：tagSpecification 对整批实例生效，会让同批实例同名；
        // 实例的唯一名称在创建后逐个打标签（见 applyInstanceNames）
        if (request.getTags() != null) {
            for (Map.Entry<String, String> entry : request.getTags().entrySet()) {
                if (!isBlank(entry.getKey()) && !"Name".equals(entry.getKey().trim())) {
                    tags.add(Tag.builder()
                            .key(entry.getKey().trim())
                            .value(entry.getValue() == null ? "" : entry.getValue())
                            .build());
                }
            }
        }
        builder.tagSpecifications(TagSpecification.builder()
                .resourceType(ResourceType.INSTANCE)
                .tags(tags)
                .build());
        return builder.build();
    }

    /**
     * 解析根盘设备名：优先使用调用方透传的 RootDeviceName，其次读取 AMI 自带的 RootDeviceName，
     * 两者都拿不到时回退到显式常量 {@link #DEFAULT_ROOT_DEVICE_NAME} 并告警。
     */
    private String resolveRootDeviceName(Ec2Client ec2, RunVmRequest request) {
        if (request.getSystemDiskGb() == null || request.getSystemDiskGb() <= 0) {
            return request.getRootDeviceName();
        }
        if (!isBlank(request.getRootDeviceName())) {
            return request.getRootDeviceName().trim();
        }
        String amiRootDeviceName = describeAmiRootDeviceName(ec2, request.getImageId());
        if (!isBlank(amiRootDeviceName)) {
            return amiRootDeviceName.trim();
        }
        log.warn("AWS 镜像 {} 未上报 RootDeviceName，根盘设备名回退为 {}（与实际不符时 EC2 会返回 InvalidBlockDeviceMapping）",
                request.getImageId(), DEFAULT_ROOT_DEVICE_NAME);
        return DEFAULT_ROOT_DEVICE_NAME;
    }

    private String describeAmiRootDeviceName(Ec2Client ec2, String imageId) {
        if (isBlank(imageId)) {
            return null;
        }
        try {
            DescribeImagesResponse resp = ec2.describeImages(
                    DescribeImagesRequest.builder().imageIds(imageId.trim()).build());
            if (resp != null && resp.images() != null) {
                for (software.amazon.awssdk.services.ec2.model.Image img : resp.images()) {
                    if (img != null && !isBlank(img.rootDeviceName())) {
                        return img.rootDeviceName();
                    }
                }
            }
        } catch (AwsServiceException ex) {
            String errCode = (ex.awsErrorDetails() != null && !isBlank(ex.awsErrorDetails().errorCode()))
                    ? ex.awsErrorDetails().errorCode() : "AwsServiceError";
            log.warn("AWS 查询镜像 {} 的 RootDeviceName 失败({})，根盘设备名将使用兜底值", imageId, errCode);
        }
        return null;
    }

    private void queryInstancesBatch(Ec2Client ec2,
                                     VmFilter filter,
                                     List<String> instanceIds,
                                     List<String> privateIps,
                                     Map<String, VmInstance> out) {
        String roleFilter = (filter == null || isBlank(filter.getPlacementRole()))
                ? null
                : filter.getPlacementRole().trim().toUpperCase(Locale.ROOT);
        String nextToken = null;
        for (int page = 0; page < MAX_LIST_PAGES; page++) {
            List<Filter> filters = new ArrayList<Filter>();
            if (filter != null) {
                if (!isBlank(filter.getVpcId())) {
                    filters.add(Filter.builder().name("vpc-id").values(filter.getVpcId().trim()).build());
                }
                if (!isBlank(filter.getSubnetId())) {
                    filters.add(Filter.builder().name("subnet-id").values(filter.getSubnetId().trim()).build());
                }
                if (!isBlank(filter.getZoneId())) {
                    filters.add(Filter.builder().name("availability-zone").values(filter.getZoneId().trim()).build());
                }
            }
            // 按设计 §3.9/§3.10 使用 instance-id Filter 而非顶层 InstanceIds：
            // 批量轮询包含已彻底消失的 DELETE_VM 实例时不会触发整批 InvalidInstanceID.NotFound，且兼容 nextToken 分页
            if (instanceIds != null && !instanceIds.isEmpty()) {
                filters.add(Filter.builder().name("instance-id").values(instanceIds).build());
            }
            if (privateIps != null && !privateIps.isEmpty()) {
                filters.add(Filter.builder().name("private-ip-address").values(privateIps).build());
            }

            DescribeInstancesRequest.Builder builder = DescribeInstancesRequest.builder();
            if (!filters.isEmpty()) {
                builder.filters(filters);
            }
            if (!isBlank(nextToken)) {
                builder.nextToken(nextToken);
            }

            DescribeInstancesResponse resp = ec2.describeInstances(builder.build());
            if (resp != null && resp.reservations() != null) {
                for (Reservation res : resp.reservations()) {
                    if (res == null || res.instances() == null) {
                        continue;
                    }
                    for (Instance inst : res.instances()) {
                        VmInstance vm = AwsModelMapper.toVmInstance(inst, filter == null ? null : filter.getAction());
                        if (vm != null && !isBlank(vm.getInstanceId())
                                && (roleFilter == null || roleFilter.equalsIgnoreCase(vm.getPlacementRole()))) {
                            out.put(vm.getInstanceId(), vm);
                        }
                    }
                }
            }
            nextToken = resp == null ? null : resp.nextToken();
            if (isBlank(nextToken)) {
                break;
            }
        }
        if (!isBlank(nextToken)) {
            log.warn("AWS DescribeInstances 分页达到上限({} 页)，实例列表可能被截断", MAX_LIST_PAGES);
        }
    }

    private List<String> queryZoneOfferings(Ec2Client ec2, String zoneId) {
        Set<String> types = new LinkedHashSet<String>();
        String nextToken = null;
        for (int page = 0; page < MAX_SPEC_PAGES; page++) {
            DescribeInstanceTypeOfferingsRequest.Builder builder = DescribeInstanceTypeOfferingsRequest.builder()
                    .locationType(LocationType.AVAILABILITY_ZONE)
                    .filters(Filter.builder().name("location").values(zoneId).build())
                    .maxResults(1000);
            if (!isBlank(nextToken)) {
                builder.nextToken(nextToken);
            }
            DescribeInstanceTypeOfferingsResponse resp = ec2.describeInstanceTypeOfferings(builder.build());
            if (resp != null && resp.instanceTypeOfferings() != null) {
                for (InstanceTypeOffering off : resp.instanceTypeOfferings()) {
                    if (off != null && !isBlank(off.instanceTypeAsString())) {
                        types.add(off.instanceTypeAsString());
                    }
                }
            }
            nextToken = resp == null ? null : resp.nextToken();
            if (isBlank(nextToken)) {
                break;
            }
        }
        return new ArrayList<String>(types);
    }

    private static void appendSpecs(DescribeInstanceTypesResponse resp, boolean availableInZone, List<InstanceSpec> out) {
        if (resp == null || resp.instanceTypes() == null) {
            return;
        }
        for (InstanceTypeInfo info : resp.instanceTypes()) {
            InstanceSpec spec = AwsModelMapper.toInstanceSpec(info, availableInZone);
            if (spec != null) {
                out.add(spec);
            }
        }
    }

    private SecurityGroup findSecurityGroup(Ec2Client ec2, String vpcId, String sgName) {
        DescribeSecurityGroupsResponse resp = ec2.describeSecurityGroups(DescribeSecurityGroupsRequest.builder()
                .filters(
                        Filter.builder().name("vpc-id").values(vpcId).build(),
                        Filter.builder().name("group-name").values(sgName).build())
                .build());
        if (resp == null || resp.securityGroups() == null) {
            return null;
        }
        for (SecurityGroup sg : resp.securityGroups()) {
            if (sg != null && sgName.equals(sg.groupName())) {
                return sg;
            }
        }
        return null;
    }

    private static void collectExistingIngressRules(SecurityGroup sg, Set<String> out) {
        if (sg.ipPermissions() == null) {
            return;
        }
        for (IpPermission perm : sg.ipPermissions()) {
            if (perm == null || perm.ipRanges() == null) {
                continue;
            }
            for (IpRange range : perm.ipRanges()) {
                if (range != null && !isBlank(range.cidrIp())) {
                    out.add(ruleKey(perm.ipProtocol(), perm.fromPort(), perm.toPort(), range.cidrIp()));
                }
            }
        }
    }

    private static void addMissingPermission(String protocol,
                                             Integer fromPort,
                                             Integer toPort,
                                             String cidr,
                                             String description,
                                             Set<String> existingRules,
                                             List<IpPermission> toAuthorize) {
        if (isBlank(cidr)) {
            return;
        }
        String trimmedCidr = cidr.trim();
        String key = ruleKey(protocol, fromPort, toPort, trimmedCidr);
        if (existingRules.contains(key)) {
            return;
        }
        IpPermission.Builder pb = IpPermission.builder()
                .ipProtocol(protocol)
                .ipRanges(IpRange.builder().cidrIp(trimmedCidr).description(description).build());
        if (fromPort != null) {
            pb.fromPort(fromPort);
        }
        if (toPort != null) {
            pb.toPort(toPort);
        }
        toAuthorize.add(pb.build());
        existingRules.add(key);
    }

    private KeyPairInfo findKeyPairByName(Ec2Client ec2, String keyPairName) {
        try {
            DescribeKeyPairsResponse resp = ec2.describeKeyPairs(
                    DescribeKeyPairsRequest.builder().keyNames(keyPairName).build());
            if (resp != null && resp.keyPairs() != null && !resp.keyPairs().isEmpty()) {
                return resp.keyPairs().get(0);
            }
            return null;
        } catch (Ec2Exception ex) {
            String errCode = ex.awsErrorDetails() == null ? null : ex.awsErrorDetails().errorCode();
            if ("InvalidKeyPair.NotFound".equals(errCode)) {
                return null;
            }
            throw ex;
        }
    }

    private SshKeyPairRef importKeyPair(Ec2Client ec2, String name, String publicKeyBody, String fallbackFp) {
        ImportKeyPairResponse resp = ec2.importKeyPair(ImportKeyPairRequest.builder()
                .keyName(name)
                .publicKeyMaterial(SdkBytes.fromUtf8String(publicKeyBody))
                .build());
        String fp = (resp != null && !isBlank(resp.keyFingerprint())) ? resp.keyFingerprint() : fallbackFp;
        return new SshKeyPairRef(name, fp, true);
    }

    static String sshPublicKeyMd5Hex(String publicKeyBody) {
        if (isBlank(publicKeyBody)) {
            return "";
        }
        try {
            String[] parts = publicKeyBody.trim().split("\\s+");
            if (parts.length < 2) {
                return "";
            }
            byte[] keyBytes = Base64.getDecoder().decode(parts[1]);
            byte[] md5 = MessageDigest.getInstance("MD5").digest(keyBytes);
            StringBuilder sb = new StringBuilder(md5.length * 2);
            for (byte b : md5) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception ex) {
            return "";
        }
    }

    private static boolean fingerprintMatches(String cloudFp, String localMd5, String localSha256) {
        if (isBlank(cloudFp)) {
            return false;
        }
        String norm = cloudFp.trim().replace(":", "").toLowerCase(Locale.ROOT);
        return (!isBlank(localMd5) && norm.equals(localMd5.toLowerCase(Locale.ROOT)))
                || (!isBlank(localSha256) && norm.equals(localSha256.toLowerCase(Locale.ROOT)));
    }

    private void authorizeIngressIdempotently(Ec2Client ec2, String sgId, List<IpPermission> permissions) {
        try {
            ec2.authorizeSecurityGroupIngress(AuthorizeSecurityGroupIngressRequest.builder()
                    .groupId(sgId)
                    .ipPermissions(permissions)
                    .build());
        } catch (Ec2Exception ex) {
            String errCode = ex.awsErrorDetails() == null ? null : ex.awsErrorDetails().errorCode();
            if (!"InvalidPermission.Duplicate".equals(errCode)) {
                throw ex;
            }
            // 并发或已有规则导致整批冲突时退回逐条幂等授权，忽略单条 Duplicate
            for (IpPermission perm : permissions) {
                try {
                    ec2.authorizeSecurityGroupIngress(AuthorizeSecurityGroupIngressRequest.builder()
                            .groupId(sgId)
                            .ipPermissions(perm)
                            .build());
                } catch (Ec2Exception singleEx) {
                    String singleCode = singleEx.awsErrorDetails() == null ? null : singleEx.awsErrorDetails().errorCode();
                    if (!"InvalidPermission.Duplicate".equals(singleCode)) {
                        throw singleEx;
                    }
                }
            }
        }
    }

    private static List<List<String>> chunkList(List<String> items, int chunkSize) {
        if (items == null || items.isEmpty()) {
            return Collections.singletonList(Collections.<String>emptyList());
        }
        List<List<String>> chunks = new ArrayList<List<String>>();
        for (int i = 0; i < items.size(); i += chunkSize) {
            chunks.add(items.subList(i, Math.min(items.size(), i + chunkSize)));
        }
        return chunks;
    }

    private static String ruleKey(String protocol, Integer fromPort, Integer toPort, String cidr) {
        String normProto = protocol == null ? "" : protocol.trim().toLowerCase(Locale.ROOT);
        boolean allTraffic = "-1".equals(normProto) || "all".equals(normProto);
        String fromStr = (allTraffic || fromPort == null || fromPort < 0) ? "" : String.valueOf(fromPort);
        String toStr = (allTraffic || toPort == null || toPort < 0) ? "" : String.valueOf(toPort);
        return normProto
                + "|" + fromStr
                + "|" + toStr
                + "|" + (cidr == null ? "" : cidr.trim());
    }

    private static String trimTrailingDash(String s) {
        String res = s;
        while (res.endsWith("-") && res.length() > 1) {
            res = res.substring(0, res.length() - 1);
        }
        return res;
    }

    private <T> T invoke(Supplier<T> call) {
        try {
            return call.get();
        } catch (CpaException ex) {
            throw ex;
        } catch (ProviderException ex) {
            throw ex;
        } catch (AwsServiceException ex) {
            String errCode = (ex.awsErrorDetails() != null && !isBlank(ex.awsErrorDetails().errorCode()))
                    ? ex.awsErrorDetails().errorCode() : "AwsServiceError";
            String errMsg = (ex.awsErrorDetails() != null && !isBlank(ex.awsErrorDetails().errorMessage()))
                    ? ex.awsErrorDetails().errorMessage() : ex.getMessage();
            boolean throttling = AwsModelMapper.isThrottlingError(errCode, ex.statusCode());
            throw new ProviderException(CODE, errCode, errMsg, ex.requestId(), throttling, ex);
        } catch (SdkClientException ex) {
            throw new ProviderException(CODE, "SdkClientError", "AWS SDK 客户端调用失败: " + ex.getMessage(), null, false, ex);
        } catch (Exception ex) {
            throw new ProviderException(CODE, "SdkError", "AWS SDK 调用异常: " + ex.getMessage(), null, false, ex);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
