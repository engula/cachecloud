package com.sohu.cache.cloud;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 云厂商适配器服务入口
 */
@SpringBootApplication
@MapperScan("com.sohu.cache.cloud.*.dao")
@EnableScheduling
public class CloudProviderAdaptorApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(CloudProviderAdaptorApplication.class);
        app.setBannerMode(Banner.Mode.LOG);
        app.run(args);
    }
}
