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
 * 生成 AWS IAM / 阿里云 RAM 跨账号 ASSUME_ROLE 信任策略、最小权限策略与 CLI 配置命令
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
