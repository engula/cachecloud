package com.sohu.cache.cloud.provider;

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

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * 云厂商统一 SPI：每个后端一个实现，由 CloudProviderRegistry 按 code 分发；只传归一化模型，不暴露 SDK 类型
 */
public interface CloudProvider {

    String code();

    default String displayName() {
        return code();
    }

    default List<CredentialAuthType> supportedAuthTypes() {
        return Arrays.asList(CredentialAuthType.values());
    }

    // ---- 元数据（只读）----

    CallerIdentity verifyCredential(CloudCredential credential);

    List<Region> listRegions(CloudCredential credential);

    List<Zone> listZones(CloudCredential credential, String regionId);

    List<InstanceSpec> listInstanceSpecs(CloudCredential credential, String regionId, String zoneId);

    List<Image> listImages(CloudCredential credential, String regionId, String osType);

    // ---- 网络 ----

    List<Vpc> listVpcs(CloudCredential credential, String regionId, Collection<String> vpcIds);

    String createVpc(CloudCredential credential, String regionId, String name, String cidr, String description);

    void deleteVpc(CloudCredential credential, String regionId, String vpcId);

    List<Subnet> listSubnets(CloudCredential credential, String regionId, String vpcId, String zoneId);

    String createSubnet(CloudCredential credential, String regionId, String zoneId, String vpcId, String name, String cidr);

    void deleteSubnet(CloudCredential credential, String regionId, String subnetId);

    String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, SecurityGroupSpec spec);

    SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId, String keyPairName, String publicKeyBody);

    // ---- 云主机 ----

    List<VmInstance> listInstances(CloudCredential credential, String regionId, VmFilter filter);

    VmInstance getInstance(CloudCredential credential, String regionId, String instanceId);

    List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken);

    void startInstance(CloudCredential credential, String regionId, String instanceId);

    void stopInstance(CloudCredential credential, String regionId, String instanceId, boolean force);

    void rebootInstance(CloudCredential credential, String regionId, String instanceId, boolean force);

    /**
     * 销毁云主机
     *
     * @param releaseDisks 是否同时释放磁盘（false 表示保留磁盘；实现方若不支持该语义必须显式忽略并记录）
     * @param force        是否强制销毁（实现方若没有等价语义必须显式忽略并记录）
     */
    void deleteInstance(CloudCredential credential, String regionId, String instanceId,
                        boolean releaseDisks, boolean force);
}
