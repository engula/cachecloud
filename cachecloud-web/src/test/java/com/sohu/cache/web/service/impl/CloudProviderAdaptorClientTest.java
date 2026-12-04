package com.sohu.cache.web.service.impl;

import com.sohu.cache.configuration.CloudAdaptorConfig;
import com.sohu.cache.configuration.CloudAdaptorProperties;
import com.sohu.cache.exception.CloudAdaptorException;
import com.sohu.cache.web.util.HmacSigner;
import com.sohu.cache.web.vo.cloud.CloudInstanceSpecVO;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudProviderVO;
import com.sohu.cache.web.vo.cloud.CloudRegionVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.CreateVmResult;
import com.sohu.cache.web.vo.cloud.SaveLaunchSettingRequest;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * CloudProviderAdaptorClient 单元测试：验证 HMAC 签名头（不含查询串）、202 解包与错误信封转换
 */
public class CloudProviderAdaptorClientTest {

    private CloudAdaptorProperties props;
    private RestTemplate restTemplate;
    private MockRestServiceServer mockServer;
    private CloudProviderAdaptorClient client;

    @Before
    public void setUp() {
        props = new CloudAdaptorProperties();
        props.setBaseUrl("http://127.0.0.1:8081");
        props.setAccessKey("cachecloud-web");
        props.setSecretKey("unit-test-secret-key");
        props.setConnectTimeoutMs(3000);
        props.setReadTimeoutMs(45000);

        CloudAdaptorConfig config = new CloudAdaptorConfig();
        restTemplate = config.cloudAdaptorRestTemplate(props);
        mockServer = MockRestServiceServer.bindTo(restTemplate).build();
        client = new CloudProviderAdaptorClient(restTemplate, props);
    }

    @Test
    public void signsRequestOverRawPathWithoutQueryAndUnwrapsEnvelope() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/providers"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-CPA-Access-Key", "cachecloud-web"))
                .andExpect(request -> {
                    String ts = request.getHeaders().getFirst("X-CPA-Timestamp");
                    String nonce = request.getHeaders().getFirst("X-CPA-Nonce");
                    String sig = request.getHeaders().getFirst("X-CPA-Signature");
                    assertNotNull(ts);
                    assertNotNull(nonce);
                    String sts = HmacSigner.stringToSign("GET", "/v1/providers", ts, nonce,
                            HmacSigner.sha256Hex(new byte[0]));
                    assertTrue(HmacSigner.verify("unit-test-secret-key", sig, sts));
                })
                .andRespond(withSuccess(
                        "{\"success\":true,\"code\":\"OK\",\"data\":[{\"code\":\"docker\",\"name\":\"本地Docker(开发)\",\"authTypes\":[\"RUNTIME_IDENTITY\"]}]}",
                        MediaType.APPLICATION_JSON));

        List<CloudProviderVO> providers = client.listProviders();

        assertEquals(1, providers.size());
        assertEquals("docker", providers.get(0).getCode());
        mockServer.verify();
    }

    @Test
    public void signsRawPathExcludingQueryStringOnGetOperation() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/operations/42?waitSeconds=30"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(request -> {
                    String ts = request.getHeaders().getFirst("X-CPA-Timestamp");
                    String nonce = request.getHeaders().getFirst("X-CPA-Nonce");
                    String sig = request.getHeaders().getFirst("X-CPA-Signature");
                    String sts = HmacSigner.stringToSign("GET", "/v1/operations/42", ts, nonce,
                            HmacSigner.sha256Hex(new byte[0]));
                    assertTrue("签名路径不能包含查询串", HmacSigner.verify("unit-test-secret-key", sig, sts));
                })
                .andRespond(withSuccess(
                        "{\"success\":true,\"code\":\"OK\",\"data\":{\"id\":42,\"action\":\"CREATE_VM\",\"status\":\"SUCCESS\"}}",
                        MediaType.APPLICATION_JSON));

        CloudOperationVO op = client.getOperation(42L, 30);

        assertEquals(Long.valueOf(42L), op.getId());
        assertEquals("SUCCESS", op.getStatus());
        mockServer.verify();
    }

    @Test
    public void createVmMaps202OperationIdAndVmIds() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/vms"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    String ts = request.getHeaders().getFirst("X-CPA-Timestamp");
                    String nonce = request.getHeaders().getFirst("X-CPA-Nonce");
                    String sig = request.getHeaders().getFirst("X-CPA-Signature");
                    byte[] body = request.getBody().toString().getBytes(StandardCharsets.UTF_8);
                    String sts = HmacSigner.stringToSign("POST", "/v1/vms", ts, nonce, HmacSigner.sha256Hex(body));
                    assertTrue(HmacSigner.verify("unit-test-secret-key", sig, sts));
                })
                .andRespond(withStatus(HttpStatus.ACCEPTED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":true,\"code\":\"OK\",\"data\":{\"id\":99,\"action\":\"CREATE_VM\",\"status\":\"RUNNING\",\"vmIds\":[11,12]}}"));

        CreateCloudVmRequest req = new CreateCloudVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setVpcId("vpc-local");
        req.setSubnetId("subnet-devnet");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(2);

        CreateVmResult result = client.createVm(req);

        assertEquals(Long.valueOf(99L), result.getOperationId());
        assertEquals(2, result.getVmIds().size());
        assertEquals(Long.valueOf(11L), result.getVmIds().get(0));
        mockServer.verify();
    }

    @Test
    public void propagatesNon2xxJsonErrorEnvelopeAsCloudAdaptorException() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/vms/11/delete"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"code\":\"CONFLICT\",\"message\":\"云主机仍在主机池中\",\"data\":{\"vmId\":11}}"));

        try {
            client.deleteVm(11L, false);
            fail("expected CloudAdaptorException");
        } catch (CloudAdaptorException ex) {
            assertEquals(409, ex.getHttpStatus());
            assertEquals("CONFLICT", ex.getCode());
            assertEquals("云主机仍在主机池中", ex.getMessage());
            assertNotNull(ex.getData());
        }
        mockServer.verify();
    }

    @Test
    public void metadataEndpointsUseCredentialScopedPaths() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/credentials/1/regions"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"success\":true,\"code\":\"OK\",\"data\":[{\"regionId\":\"local\",\"name\":\"本地Docker\"}]}",
                        MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/credentials/1/regions/local/specs?zoneId=devnet-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"success\":true,\"code\":\"OK\",\"data\":[{\"instanceType\":\"dev-2vcpu-4gb\",\"eligible\":true}]}",
                        MediaType.APPLICATION_JSON));

        List<CloudRegionVO> regions = client.listRegions(1L);
        List<CloudInstanceSpecVO> specs = client.listInstanceSpecs(1L, "local", "devnet-1");

        assertEquals("local", regions.get(0).getRegionId());
        assertEquals("dev-2vcpu-4gb", specs.get(0).getInstanceType());
        mockServer.verify();
    }

    @Test
    public void saveLaunchSettingsForwardsTargetVpcIdToAdaptor() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/launch-settings"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertTrue("请求体必须带上目标 VPC: " + body, body.contains("\"vpcId\":\"vpc-peer-1\""));
                })
                .andRespond(withSuccess(
                        "{\"success\":true,\"code\":\"OK\",\"data\":{\"credentialId\":1,\"regionId\":\"local\",\"roleScope\":\"DEFAULT\"}}",
                        MediaType.APPLICATION_JSON));

        SaveLaunchSettingRequest req = new SaveLaunchSettingRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setRoleScope("DEFAULT");
        req.setSubnetId("subnet-peer-1");
        req.setVpcId("vpc-peer-1");

        client.saveLaunchSettings(req);

        mockServer.verify();
    }

    @Test
    public void rejectsPathTraversalAndNullOrBlankPathSegments() {
        try {
            client.listZones(1L, "local/../../local/reset");
            fail("expected 400 INVALID_PARAM");
        } catch (CloudAdaptorException ex) {
            assertEquals(400, ex.getHttpStatus());
            assertEquals("INVALID_PARAM", ex.getCode());
        }
        try {
            client.listRegions(null);
            fail("expected 400 INVALID_PARAM");
        } catch (CloudAdaptorException ex) {
            assertEquals(400, ex.getHttpStatus());
        }
        try {
            client.getVmByIp("  ");
            fail("expected 400 INVALID_PARAM");
        } catch (CloudAdaptorException ex) {
            assertEquals(400, ex.getHttpStatus());
        }
    }

    @Test
    public void encodesCurlyBracesInQueryParamWithoutUriTemplateFailure() {
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/vms?page=1&size=10&ip=%7Bbad%7D"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"success\":true,\"code\":\"OK\",\"data\":{\"total\":0,\"page\":1,\"size\":10,\"items\":[]}}",
                        MediaType.APPLICATION_JSON));

        client.listVms(null, null, null, null, null, "{bad}", null, 1, 10);
        mockServer.verify();
    }

    @Test
    public void handlesSuccessFalseNonJson5xxUnreachableAndWaitOperations() {
        // 1) HTTP 200 但 success=false
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/providers"))
                .andRespond(withSuccess("{\"success\":false,\"code\":\"BIZ_ERR\",\"message\":\"业务拒绝\"}",
                        MediaType.APPLICATION_JSON));
        try {
            client.listProviders();
            fail("expected CloudAdaptorException");
        } catch (CloudAdaptorException ex) {
            assertEquals(200, ex.getHttpStatus());
            assertEquals("BIZ_ERR", ex.getCode());
        }

        // 2) 非 JSON 503 响应体
        mockServer.reset();
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/providers"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_PLAIN).body("upstream down"));
        try {
            client.listProviders();
            fail("expected 503 CloudAdaptorException");
        } catch (CloudAdaptorException ex) {
            assertEquals(503, ex.getHttpStatus());
            assertEquals("HTTP_503", ex.getCode());
            assertTrue(ex.getMessage().contains("upstream down"));
        }

        // 3) 网络不可达 -> 502 ADAPTOR_UNREACHABLE
        mockServer.reset();
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/providers"))
                .andRespond(request -> {
                    throw new IOException("Connection refused");
                });
        try {
            client.listProviders();
            fail("expected 502 ADAPTOR_UNREACHABLE");
        } catch (CloudAdaptorException ex) {
            assertEquals(502, ex.getHttpStatus());
            assertEquals("ADAPTOR_UNREACHABLE", ex.getCode());
        }

        // 4) waitOperations 批量查询
        mockServer.reset();
        mockServer.expect(requestTo("http://127.0.0.1:8081/v1/operations?ids=11,12&waitSeconds=30&waitFor=all"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"success\":true,\"code\":\"OK\",\"data\":[{\"id\":11,\"status\":\"SUCCESS\"},{\"id\":12,\"status\":\"SUCCESS\"}]}",
                        MediaType.APPLICATION_JSON));
        List<CloudOperationVO> ops = client.waitOperations(Arrays.asList(11L, 12L), 30, "all");
        assertEquals(2, ops.size());
        mockServer.verify();
    }
}
