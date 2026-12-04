package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.credential.dto.AssumeRoleTemplateVO;
import com.sohu.cache.cloud.credential.dto.CreateCredentialResponse;
import com.sohu.cache.cloud.credential.dto.CredentialVO;
import com.sohu.cache.cloud.credential.dto.VerifyResultVO;
import com.sohu.cache.cloud.provider.CallerIdentity;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CredentialController MockMvc 单元测试
 */
@RunWith(MockitoJUnitRunner.class)
public class CredentialControllerTest {

    @Mock
    private CredentialService credentialService;

    private MockMvc mockMvc;

    @Before
    public void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new CredentialController(credentialService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
    }

    @Test
    public void listsGetsCreatesAndDeletesCredentialsWithStandardEnvelope() throws Exception {
        CredentialVO vo = new CredentialVO();
        vo.setId(1L);
        vo.setName("local-docker");
        vo.setProviderCode("docker");
        vo.setAuthType("RUNTIME_IDENTITY");

        when(credentialService.page(isNull(), isNull(), anyInt(), anyInt(), anyString(), anyString()))
                .thenReturn(PageResult.of(1L, 1, 20, Collections.singletonList(vo)));
        when(credentialService.get(1L, "cachecloud-web", "127.0.0.1")).thenReturn(vo);
        when(credentialService.create(any(), anyBoolean(), anyString(), anyString()))
                .thenReturn(new CreateCredentialResponse(2L, null));

        mockMvc.perform(get("/v1/credentials").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].name").value("local-docker"));

        mockMvc.perform(get("/v1/credentials/1").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1));

        mockMvc.perform(post("/v1/credentials?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"mock-rt\",\"providerCode\":\"mock\",\"authType\":\"RUNTIME_IDENTITY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(2));

        mockMvc.perform(post("/v1/credentials")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));

        mockMvc.perform(delete("/v1/credentials/2").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(2));
    }

    @Test
    public void supportsUpdateVerifyResetAndAssumeRoleTemplateEndpoints() throws Exception {
        when(credentialService.verify(eq(1L), anyString(), anyString()))
                .thenReturn(new VerifyResultVO(true, new CallerIdentity("112233445566", "u", "arn:aws:iam::112233445566:user/dev"), "校验成功"));
        AssumeRoleTemplateVO tpl = new AssumeRoleTemplateVO();
        tpl.setProviderCode("aws");
        tpl.setExternalId("ext1234");
        when(credentialService.assumeRoleTemplate(eq(1L), anyString(), anyString())).thenReturn(tpl);

        mockMvc.perform(put("/v1/credentials/1?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountAlias\":\"updated\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1));
        verify(credentialService).update(eq(1L), any(), eq(false), eq("cachecloud-web"), anyString());

        mockMvc.perform(post("/v1/credentials/1/verify").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(true))
                .andExpect(jsonPath("$.data.identity.accountId").value("112233445566"));

        mockMvc.perform(post("/v1/credentials/1/reset").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1));
        verify(credentialService).reset(eq(1L), eq("cachecloud-web"), anyString());

        mockMvc.perform(get("/v1/credentials/1/assume-role-template").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.providerCode").value("aws"))
                .andExpect(jsonPath("$.data.externalId").value("ext1234"));
    }

    @Test
    public void rejectsOverlongRoleArnOnCreate() throws Exception {
        mockMvc.perform(post("/v1/credentials?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"mock-rt\",\"providerCode\":\"mock\",\"authType\":\"AK_SK\",\"roleArn\":\""
                                + longText(513) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    public void rejectsOverlongAccountAliasOnUpdate() throws Exception {
        mockMvc.perform(put("/v1/credentials/1?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountAlias\":\"" + longText(129) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    public void rejectsOverlongBaseSourceOnCreate() throws Exception {
        mockMvc.perform(post("/v1/credentials?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"mock-bs\",\"providerCode\":\"mock\",\"authType\":\"AK_SK\",\"baseSource\":\""
                                + longText(17) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    public void rejectsOverlongRoleSessionNameOnCreate() throws Exception {
        mockMvc.perform(post("/v1/credentials?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"mock-rsn\",\"providerCode\":\"mock\",\"authType\":\"AK_SK\",\"roleSessionName\":\""
                                + longText(65) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    public void rejectsOverlongBaseSourceOnUpdate() throws Exception {
        mockMvc.perform(put("/v1/credentials/1?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baseSource\":\"" + longText(17) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    public void rejectsOverlongRoleSessionNameOnUpdate() throws Exception {
        mockMvc.perform(put("/v1/credentials/1?verify=false")
                        .requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleSessionName\":\"" + longText(65) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    private static String longText(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append('a');
        }
        return sb.toString();
    }
}
