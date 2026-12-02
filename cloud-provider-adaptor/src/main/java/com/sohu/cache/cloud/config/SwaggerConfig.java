package com.sohu.cache.cloud.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import springfox.documentation.builders.ApiInfoBuilder;
import springfox.documentation.builders.ParameterBuilder;
import springfox.documentation.builders.PathSelectors;
import springfox.documentation.builders.RequestHandlerSelectors;
import springfox.documentation.schema.ModelRef;
import springfox.documentation.service.ApiInfo;
import springfox.documentation.service.Parameter;
import springfox.documentation.spi.DocumentationType;
import springfox.documentation.spring.web.plugins.Docket;
import springfox.documentation.swagger2.annotations.EnableSwagger2;

import java.util.Arrays;
import java.util.List;

/**
 * Springfox Swagger2 配置：覆盖 /v1/** 接口并声明 HMAC 请求头参数
 */
@Configuration
@EnableSwagger2
public class SwaggerConfig {

    @Bean
    public Docket cpaApiDocket() {
        return new Docket(DocumentationType.SWAGGER_2)
                .apiInfo(apiInfo())
                .select()
                .apis(RequestHandlerSelectors.basePackage("com.sohu.cache.cloud"))
                .paths(PathSelectors.ant("/v1/**"))
                .build()
                .globalOperationParameters(hmacHeaders());
    }

    private ApiInfo apiInfo() {
        return new ApiInfoBuilder()
                .title("CacheCloud Cloud Provider Adaptor API")
                .description("云凭证、元数据、网络、云主机与异步操作管理接口")
                .version("1.0")
                .build();
    }

    private List<Parameter> hmacHeaders() {
        return Arrays.asList(
                headerParam("X-CPA-Access-Key", "调用方 AccessKey"),
                headerParam("X-CPA-Timestamp", "Unix 秒级时间戳"),
                headerParam("X-CPA-Nonce", "单次请求唯一随机数(UUID)"),
                headerParam("X-CPA-Signature", "HMAC-SHA256 Base64 签名")
        );
    }

    private Parameter headerParam(String name, String description) {
        return new ParameterBuilder()
                .name(name)
                .description(description)
                .modelRef(new ModelRef("string"))
                .parameterType("header")
                .required(true)
                .build();
    }
}
