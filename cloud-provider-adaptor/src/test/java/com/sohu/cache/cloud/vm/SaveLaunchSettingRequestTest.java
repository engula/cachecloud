package com.sohu.cache.cloud.vm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.vm.dto.SaveLaunchSettingRequest;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SaveLaunchSettingRequest 单元测试：验证“字段未出现 ⇒ 保持原值 / 显式 null ⇒ 清空”的补丁语义在 JSON 反序列化后依然成立
 */
public class SaveLaunchSettingRequestTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    public void marksAbsentFieldAsAbsentAndExplicitNullAsPresent() throws Exception {
        SaveLaunchSettingRequest absent = mapper.readValue(
                "{\"credentialId\":1,\"regionId\":\"local\",\"instanceType\":\"ecs.g6.large\"}",
                SaveLaunchSettingRequest.class);

        assertThat(absent.isPresent(SaveLaunchSettingRequest.FIELD_INSTANCE_TYPE)).isTrue();
        assertThat(absent.isPresent(SaveLaunchSettingRequest.FIELD_IMAGE_ID)).isFalse();
        assertThat(absent.isPresent(SaveLaunchSettingRequest.FIELD_ZONE_ID)).isFalse();
    }

    @Test
    public void marksExplicitNullFieldAsPresentWithNullValue() throws Exception {
        SaveLaunchSettingRequest explicitNull = mapper.readValue(
                "{\"credentialId\":1,\"regionId\":\"local\",\"imageId\":null,\"zoneId\":\"cn-hangzhou-a\"}",
                SaveLaunchSettingRequest.class);

        assertThat(explicitNull.isPresent(SaveLaunchSettingRequest.FIELD_IMAGE_ID)).isTrue();
        assertThat(explicitNull.getImageId()).isNull();
        assertThat(explicitNull.isPresent(SaveLaunchSettingRequest.FIELD_ZONE_ID)).isTrue();
        assertThat(explicitNull.getZoneId()).isEqualTo("cn-hangzhou-a");
    }
}
