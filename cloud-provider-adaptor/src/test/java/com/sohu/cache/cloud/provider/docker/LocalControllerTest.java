package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.config.CpaProperties;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * LocalController 单元测试（基于 FakeDockerEngine）
 */
public class LocalControllerTest {

    private FakeDockerEngine engine;
    private MockMvc mockMvc;

    @Before
    public void setUp() {
        engine = new FakeDockerEngine();
        engine.addImage("cpa-dev-vm:ubuntu-22.04");
        engine.networkCreate("cpa-devnet", "172.28.0.0/24");

        CpaProperties props = new CpaProperties();
        props.getDocker().setEnabled(true);
        LocalController controller = new LocalController(engine, props);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
    }

    @Test
    public void reportsStatusAndResetRemovesOnlyManagedContainers() throws Exception {
        DockerRunSpec managed = new DockerRunSpec();
        managed.setName("cpa-vm-1");
        managed.setImage("cpa-dev-vm:ubuntu-22.04");
        managed.setNetwork("cpa-devnet");
        managed.setStaticIp("172.28.0.11");
        managed.setCpus(2);
        managed.setMemoryMb(4096);
        managed.getLabels().put("cpa.managed", "true");
        engine.run(managed);

        DockerRunSpec unmanaged = new DockerRunSpec();
        unmanaged.setName("mysql-dev");
        unmanaged.setImage("mysql:8.0");
        unmanaged.setNetwork("cpa-devnet");
        unmanaged.setStaticIp("172.28.0.2");
        unmanaged.setCpus(1);
        unmanaged.setMemoryMb(1024);
        engine.run(unmanaged);

        mockMvc.perform(get("/v1/local/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dockerVersion").value("29.0.0-fake"))
                .andExpect(jsonPath("$.data.network.exists").value(true))
                .andExpect(jsonPath("$.data.managedContainers").value(1))
                .andExpect(jsonPath("$.data.images[0].exists").value(true));

        mockMvc.perform(post("/v1/local/reset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.removedContainers").value(1));

        // 未打标容器保留，仅托管容器被清理
        assertThat(engine.containerCount()).isEqualTo(1);
        assertThat(engine.ps("cpa.managed=true")).isEmpty();
    }

    @Test
    public void resetAlsoMarksDockerCloudVmRowsTerminatedWhenJdbcTemplatePresent() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), eq("docker"))).thenReturn(3);
        CpaProperties props = new CpaProperties();
        props.getDocker().setEnabled(true);
        LocalController controller = new LocalController(engine, props);
        controller.setJdbcTemplate(jdbc);
        MockMvc mvcWithDb = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvcWithDb.perform(post("/v1/local/reset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.terminatedVmRows").value(3));

        verify(jdbc).update(anyString(), eq("docker"));
    }

    @Test
    public void resetWorksWithoutJdbcTemplateBean() throws Exception {
        mockMvc.perform(post("/v1/local/reset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.terminatedVmRows").value(0));
    }

    @Test
    public void injectsOptionalJdbcTemplateThroughAutowiredSetter() throws Exception {
        Method setter = LocalController.class.getMethod("setJdbcTemplate", JdbcTemplate.class);
        Autowired autowired = setter.getAnnotation(Autowired.class);

        assertThat(autowired).isNotNull();
        assertThat(autowired.required()).isFalse();
    }

    @Test
    public void doesNotPutAutowiredOnConstructorParameter() {
        for (Constructor<?> ctor : LocalController.class.getConstructors()) {
            for (Annotation[] paramAnnotations : ctor.getParameterAnnotations()) {
                for (Annotation annotation : paramAnnotations) {
                    // 构造器参数上的 @Autowired(required=false) 不被 Spring 支持
                    assertThat(annotation).isNotInstanceOf(Autowired.class);
                }
            }
        }
    }
}
