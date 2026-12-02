package com.sohu.cache.web.service;

import com.sohu.cache.entity.MachineInfo;
import com.sohu.cache.entity.MachineRoom;
import com.sohu.cache.web.vo.cloud.CloudCredentialVO;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanVO;
import com.sohu.cache.web.vo.cloud.CloudImageVO;
import com.sohu.cache.web.vo.cloud.CloudInstanceSpecVO;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudPageResult;
import com.sohu.cache.web.vo.cloud.CloudProviderVO;
import com.sohu.cache.web.vo.cloud.CloudRegionVO;
import com.sohu.cache.web.vo.cloud.CloudSubnetVO;
import com.sohu.cache.web.vo.cloud.CloudVmRowVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CloudVpcVO;
import com.sohu.cache.web.vo.cloud.CloudZoneVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.CreateVmResult;
import com.sohu.cache.web.vo.cloud.LaunchSettingVO;
import com.sohu.cache.web.vo.cloud.LaunchSettingsBundleVO;
import com.sohu.cache.web.vo.cloud.ProvisionPreview;
import com.sohu.cache.web.vo.cloud.SaveLaunchSettingRequest;

import java.util.List;

/**
 * CacheCloud 云主机集成业务服务：封装适配器查询、预检、开通、主机池注册/下线、可用区编排与同步
 */
public interface CloudVmService {

    List<CloudProviderVO> listProviders();

    List<CloudCredentialVO> listCredentials(String providerCode);

    List<CloudRegionVO> listRegions(Long credentialId);

    List<CloudZoneVO> listZones(Long credentialId, String regionId);

    List<CloudInstanceSpecVO> listInstanceSpecs(Long credentialId, String regionId, String zoneId);

    List<CloudImageVO> listImages(Long credentialId, String regionId, String osType);

    LaunchSettingsBundleVO getLaunchSettings(Long credentialId, String regionId, String roleScope);

    LaunchSettingVO saveLaunchSettings(SaveLaunchSettingRequest req);

    CloudPageResult<CloudVpcVO> listVpcs(Long credentialId, String regionId, String vpcId, int page, int size);

    CloudPageResult<CloudSubnetVO> listSubnets(Long credentialId, String regionId, String vpcId, String zoneId, int page, int size);

    ProvisionPreview preview(CreateCloudVmRequest req);

    CreateVmResult provision(CreateCloudVmRequest req);

    CloudDeployPlanVO planDeploy(CloudDeployPlanRequest req);

    CloudPageResult<CloudVmRowVO> listVms(Long credentialId,
                                          String regionId,
                                          String zoneId,
                                          String placementRole,
                                          String status,
                                          String ip,
                                          int page,
                                          int size,
                                          boolean sync);

    CloudVmVO getVm(Long vmId, boolean refresh);

    CloudOperationVO getOperation(Long operationId, int waitSeconds);

    List<CloudOperationVO> waitOperations(List<Long> operationIds, int waitSeconds, String waitFor);

    CloudOperationVO deleteVm(Long vmId, boolean force);

    CloudVmVO registerToHostPool(Long vmId, Integer useType);

    void unregisterFromHostPool(Long vmId);

    MachineRoom ensureRoom(CloudVmVO vm, CloudSubnetVO subnet);

    MachineInfo toMachineInfo(CloudVmVO vm, String roomName, int useType);

    void notifyMachineRemoved(String ip);

    long submitProvisionTask(CreateCloudVmRequest req, String userName);

    long submitReleaseTask(List<Long> vmIds, boolean force, String userName);
}
