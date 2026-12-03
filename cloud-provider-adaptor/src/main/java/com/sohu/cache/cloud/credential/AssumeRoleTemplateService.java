package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.credential.dto.AssumeRoleTemplateVO;
import com.sohu.cache.cloud.credential.entity.CloudCredential;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 生成 AWS IAM / 阿里云 RAM / GCP Service Account 跨账号 ASSUME_ROLE 信任策略、最小权限策略与 CLI 配置命令
 */
@Service
public class AssumeRoleTemplateService {

    public AssumeRoleTemplateVO generate(CloudCredential entity) {
        if (entity == null || !CredentialAuthType.ASSUME_ROLE.name().equals(entity.getAuthType())) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "仅 ASSUME_ROLE 类型凭证支持生成角色信任策略模板");
        }
        String provider = entity.getProviderCode();
        String roleArn = entity.getRoleArn();
        String externalId = entity.getExternalId();
        String roleName = extractRoleName(roleArn);

        if ("aliyun".equalsIgnoreCase(provider) || (roleArn != null && roleArn.startsWith("acs:ram::"))) {
            return buildAliyunTemplate(provider, roleArn, roleName, externalId);
        }
        if ("gcp".equalsIgnoreCase(provider) || (roleArn != null && roleArn.endsWith(".iam.gserviceaccount.com"))) {
            return buildGcpTemplate(provider, roleArn, externalId);
        }
        return buildAwsTemplate(provider, roleArn, roleName, externalId);
    }

    private AssumeRoleTemplateVO buildAwsTemplate(String provider, String roleArn, String roleName, String externalId) {
        AssumeRoleTemplateVO vo = new AssumeRoleTemplateVO();
        vo.setProviderCode(provider);
        vo.setRoleArn(roleArn);
        vo.setExternalId(externalId);

        Map<String, Object> statement = new LinkedHashMap<String, Object>();
        statement.put("Effect", "Allow");
        statement.put("Principal", Collections.<String, Object>singletonMap("AWS", "arn:aws:iam::<TRUSTED_ACCOUNT_ID>:root"));
        statement.put("Action", "sts:AssumeRole");
        if (externalId != null && !externalId.trim().isEmpty()) {
            Map<String, Object> condition = new LinkedHashMap<String, Object>();
            condition.put("StringEquals", Collections.<String, Object>singletonMap("sts:ExternalId", externalId));
            statement.put("Condition", condition);
        }

        Map<String, Object> trustPolicy = new LinkedHashMap<String, Object>();
        trustPolicy.put("Version", "2012-10-17");
        trustPolicy.put("Statement", Collections.<Object>singletonList(statement));
        vo.setTrustPolicy(trustPolicy);

        Map<String, Object> permStatement = new LinkedHashMap<String, Object>();
        permStatement.put("Sid", "CacheCloudProviderAdaptorEc2Vpc");
        permStatement.put("Effect", "Allow");
        permStatement.put("Action", Arrays.asList(
                "ec2:DescribeRegions",
                "ec2:DescribeAvailabilityZones",
                "ec2:DescribeInstanceTypes",
                "ec2:DescribeInstanceTypeOfferings",
                "ec2:DescribeImages",
                "ec2:DescribeVpcs",
                "ec2:DescribeSubnets",
                "ec2:DescribeSecurityGroups",
                "ec2:DescribeKeyPairs",
                "ec2:DescribeInstances",
                "ec2:ImportKeyPair",
                "ec2:CreateSecurityGroup",
                "ec2:AuthorizeSecurityGroupIngress",
                "ec2:CreateVpc",
                "ec2:DeleteVpc",
                "ec2:CreateSubnet",
                "ec2:DeleteSubnet",
                "ec2:RunInstances",
                "ec2:StartInstances",
                "ec2:StopInstances",
                "ec2:RebootInstances",
                "ec2:TerminateInstances",
                "ec2:CreateTags",
                "sts:GetCallerIdentity"
        ));
        permStatement.put("Resource", "*");

        Map<String, Object> permissionPolicy = new LinkedHashMap<String, Object>();
        permissionPolicy.put("Version", "2012-10-17");
        permissionPolicy.put("Statement", Collections.<Object>singletonList(permStatement));
        vo.setPermissionPolicy(permissionPolicy);

        List<String> commands = Arrays.asList(
                "aws iam create-role --role-name " + roleName + " --assume-role-policy-document file://trust-policy.json",
                "aws iam put-role-policy --role-name " + roleName + " --policy-name cachecloud-adaptor-policy --policy-document file://permission-policy.json"
        );
        vo.setCommands(commands);
        return vo;
    }

    private AssumeRoleTemplateVO buildAliyunTemplate(String provider, String roleArn, String roleName, String externalId) {
        AssumeRoleTemplateVO vo = new AssumeRoleTemplateVO();
        vo.setProviderCode(provider);
        vo.setRoleArn(roleArn);
        vo.setExternalId(externalId);

        Map<String, Object> statement = new LinkedHashMap<String, Object>();
        statement.put("Action", "sts:AssumeRole");
        statement.put("Effect", "Allow");
        statement.put("Principal", Collections.<String, Object>singletonMap(
                "RAM", Collections.singletonList("acs:ram::<TRUSTED_ACCOUNT_UID>:root")));
        if (externalId != null && !externalId.trim().isEmpty()) {
            Map<String, Object> condition = new LinkedHashMap<String, Object>();
            condition.put("StringEquals", Collections.<String, Object>singletonMap("sts:ExternalId", externalId));
            statement.put("Condition", condition);
        }

        Map<String, Object> trustPolicy = new LinkedHashMap<String, Object>();
        trustPolicy.put("Version", "1");
        trustPolicy.put("Statement", Collections.<Object>singletonList(statement));
        vo.setTrustPolicy(trustPolicy);

        Map<String, Object> permStatement = new LinkedHashMap<String, Object>();
        permStatement.put("Effect", "Allow");
        permStatement.put("Action", Arrays.asList(
                "ecs:DescribeRegions",
                "ecs:DescribeZones",
                "ecs:DescribeInstanceTypes",
                "ecs:DescribeAvailableResource",
                "ecs:DescribeImages",
                "ecs:DescribeKeyPairs",
                "ecs:ImportKeyPair",
                "ecs:DescribeSecurityGroups",
                "ecs:DescribeSecurityGroupAttribute",
                "ecs:CreateSecurityGroup",
                "ecs:AuthorizeSecurityGroup",
                "ecs:DescribeInstances",
                "ecs:RunInstances",
                "ecs:StartInstance",
                "ecs:StopInstance",
                "ecs:RebootInstance",
                "ecs:DeleteInstance",
                "ecs:TagResources",
                "vpc:DescribeVpcs",
                "vpc:CreateVpc",
                "vpc:DeleteVpc",
                "vpc:DescribeVSwitches",
                "vpc:CreateVSwitch",
                "vpc:DeleteVSwitch",
                "sts:GetCallerIdentity"
        ));
        permStatement.put("Resource", "*");

        Map<String, Object> permissionPolicy = new LinkedHashMap<String, Object>();
        permissionPolicy.put("Version", "1");
        permissionPolicy.put("Statement", Collections.<Object>singletonList(permStatement));
        vo.setPermissionPolicy(permissionPolicy);

        List<String> commands = Arrays.asList(
                "aliyun ram CreateRole --RoleName " + roleName + " --AssumeRolePolicyDocument \"$(cat trust-policy.json)\"",
                "aliyun ram CreatePolicy --PolicyName cachecloud-adaptor-policy --PolicyDocument \"$(cat permission-policy.json)\"",
                "aliyun ram AttachPolicyToRole --PolicyType Custom --PolicyName cachecloud-adaptor-policy --RoleName " + roleName
        );
        vo.setCommands(commands);
        return vo;
    }

    private AssumeRoleTemplateVO buildGcpTemplate(String provider, String targetSaEmail, String externalId) {
        AssumeRoleTemplateVO vo = new AssumeRoleTemplateVO();
        vo.setProviderCode(provider);
        vo.setRoleArn(targetSaEmail);
        vo.setExternalId(externalId);

        String targetSa = (targetSaEmail == null || targetSaEmail.trim().isEmpty())
                ? "cachecloud-adaptor@<TARGET_PROJECT_ID>.iam.gserviceaccount.com"
                : targetSaEmail.trim();
        String projectId = extractGcpProjectFromSaEmail(targetSa);

        Map<String, Object> trustBinding = new LinkedHashMap<String, Object>();
        trustBinding.put("role", "roles/iam.serviceAccountTokenCreator");
        trustBinding.put("members", Collections.singletonList("serviceAccount:<CALLER_SERVICE_ACCOUNT_EMAIL>"));
        Map<String, Object> trustPolicy = new LinkedHashMap<String, Object>();
        trustPolicy.put("targetServiceAccount", targetSa);
        trustPolicy.put("bindings", Collections.<Object>singletonList(trustBinding));
        vo.setTrustPolicy(trustPolicy);

        List<String> permissions = Arrays.asList(
                "compute.projects.get",
                "compute.regions.list",
                "compute.zones.list",
                "compute.machineTypes.list",
                "compute.machineTypes.get",
                "compute.images.list",
                "compute.images.useReadOnly",
                "compute.networks.list",
                "compute.networks.get",
                "compute.networks.create",
                "compute.networks.delete",
                "compute.networks.updatePolicy",
                "compute.subnetworks.list",
                "compute.subnetworks.get",
                "compute.subnetworks.create",
                "compute.subnetworks.delete",
                "compute.subnetworks.use",
                "compute.subnetworks.useExternalIp",
                "compute.firewalls.list",
                "compute.firewalls.get",
                "compute.firewalls.create",
                "compute.firewalls.patch",
                "compute.instances.list",
                "compute.instances.get",
                "compute.instances.create",
                "compute.instances.start",
                "compute.instances.stop",
                "compute.instances.reset",
                "compute.instances.delete",
                "compute.instances.setMetadata",
                "compute.instances.setTags",
                "compute.instances.setLabels",
                "compute.disks.create",
                "compute.zoneOperations.get",
                "compute.regionOperations.get",
                "compute.globalOperations.get"
        );
        Map<String, Object> permissionPolicy = new LinkedHashMap<String, Object>();
        permissionPolicy.put("title", "CacheCloud Provider Adaptor Compute Role");
        permissionPolicy.put("stage", "GA");
        permissionPolicy.put("includedPermissions", permissions);
        vo.setPermissionPolicy(permissionPolicy);

        List<String> commands = Arrays.asList(
                "gcloud iam service-accounts add-iam-policy-binding " + targetSa
                        + " --member='serviceAccount:<CALLER_SERVICE_ACCOUNT_EMAIL>'"
                        + " --role='roles/iam.serviceAccountTokenCreator'",
                "gcloud iam roles create cachecloudProviderAdaptor --project=" + projectId
                        + " --file=permission-policy.json",
                "gcloud projects add-iam-policy-binding " + projectId
                        + " --member='serviceAccount:" + targetSa + "'"
                        + " --role='projects/" + projectId + "/roles/cachecloudProviderAdaptor'"
        );
        vo.setCommands(commands);
        return vo;
    }

    private static String extractGcpProjectFromSaEmail(String saEmail) {
        int at = saEmail.indexOf('@');
        int dotIam = saEmail.indexOf(".iam.gserviceaccount.com");
        if (at >= 0 && dotIam > at + 1) {
            return saEmail.substring(at + 1, dotIam);
        }
        return "<TARGET_PROJECT_ID>";
    }

    private static String extractRoleName(String roleArn) {
        if (roleArn == null || roleArn.trim().isEmpty()) {
            return "cachecloud-provider";
        }
        int slash = roleArn.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < roleArn.length()) {
            return roleArn.substring(slash + 1).trim();
        }
        return "cachecloud-provider";
    }
}
