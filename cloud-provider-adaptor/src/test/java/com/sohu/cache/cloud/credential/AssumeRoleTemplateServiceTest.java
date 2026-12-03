package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.credential.dto.AssumeRoleTemplateVO;
import com.sohu.cache.cloud.credential.entity.CloudCredential;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AssumeRoleTemplateService 单元测试：验证 AWS 信任策略（含 sts:ExternalId）与阿里云 RAM 模板生成
 */
public class AssumeRoleTemplateServiceTest {

    private final AssumeRoleTemplateService service = new AssumeRoleTemplateService();

    @Test
    @SuppressWarnings("unchecked")
    public void generatesAwsTrustPolicyWithExternalIdAndLeastPrivilegePermissions() {
        CloudCredential entity = new CloudCredential();
        entity.setProviderCode("aws");
        entity.setAuthType("ASSUME_ROLE");
        entity.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");
        entity.setExternalId("extId1234567890ab");

        AssumeRoleTemplateVO vo = service.generate(entity);

        assertThat(vo.getProviderCode()).isEqualTo("aws");
        assertThat(vo.getExternalId()).isEqualTo("extId1234567890ab");
        List<Map<String, Object>> stmts = (List<Map<String, Object>>) vo.getTrustPolicy().get("Statement");
        Map<String, Object> cond = (Map<String, Object>) stmts.get(0).get("Condition");
        Map<String, Object> stringEquals = (Map<String, Object>) cond.get("StringEquals");
        assertThat(stringEquals.get("sts:ExternalId")).isEqualTo("extId1234567890ab");
        assertThat(vo.getCommands()).anyMatch(cmd -> cmd.contains("aws iam create-role --role-name cachecloud-provider"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void generatesAliyunRamTemplateForAliyunProvider() {
        CloudCredential entity = new CloudCredential();
        entity.setProviderCode("aliyun");
        entity.setAuthType("ASSUME_ROLE");
        entity.setRoleArn("acs:ram::1234567890123456:role/cachecloud-provider");
        entity.setExternalId("aliExt1234567890");

        AssumeRoleTemplateVO vo = service.generate(entity);

        assertThat(vo.getProviderCode()).isEqualTo("aliyun");
        assertThat(vo.getTrustPolicy().get("Version")).isEqualTo("1");
        List<Map<String, Object>> stmts = (List<Map<String, Object>>) vo.getTrustPolicy().get("Statement");
        Map<String, Object> cond = (Map<String, Object>) stmts.get(0).get("Condition");
        Map<String, Object> eqMap = (Map<String, Object>) cond.get("StringEquals");
        assertThat(eqMap.get("sts:ExternalId")).isEqualTo("aliExt1234567890");

        List<Map<String, Object>> permStmts = (List<Map<String, Object>>) vo.getPermissionPolicy().get("Statement");
        List<String> actions = (List<String>) permStmts.get(0).get("Action");
        assertThat(actions).contains("ecs:DescribeSecurityGroupAttribute", "ecs:RunInstances", "vpc:DescribeVpcs");
        assertThat(vo.getCommands()).anyMatch(cmd -> cmd.contains("aliyun ram CreateRole --RoleName cachecloud-provider"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void generatesGcpImpersonationTemplateForGcpProvider() {
        CloudCredential entity = new CloudCredential();
        entity.setProviderCode("gcp");
        entity.setAuthType("ASSUME_ROLE");
        entity.setRoleArn("cachecloud-adaptor@my-gcp-prod.iam.gserviceaccount.com");

        AssumeRoleTemplateVO vo = service.generate(entity);

        assertThat(vo.getProviderCode()).isEqualTo("gcp");
        assertThat(vo.getTrustPolicy().get("targetServiceAccount"))
                .isEqualTo("cachecloud-adaptor@my-gcp-prod.iam.gserviceaccount.com");
        List<String> perms = (List<String>) vo.getPermissionPolicy().get("includedPermissions");
        assertThat(perms).contains("compute.projects.get", "compute.instances.create", "compute.firewalls.create");
        assertThat(vo.getCommands()).anyMatch(cmd -> cmd.contains("roles/iam.serviceAccountTokenCreator")
                && cmd.contains("cachecloud-adaptor@my-gcp-prod.iam.gserviceaccount.com"));
        assertThat(vo.getCommands()).anyMatch(cmd -> cmd.contains("--project=my-gcp-prod"));
    }

    @Test
    public void rejectsNonAssumeRoleCredentials() {
        CloudCredential entity = new CloudCredential();
        entity.setProviderCode("aws");
        entity.setAuthType("AK_SK");

        assertThatThrownBy(() -> service.generate(entity))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }
}
