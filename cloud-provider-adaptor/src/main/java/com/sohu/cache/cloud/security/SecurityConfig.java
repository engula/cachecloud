package com.sohu.cache.cloud.security;

import com.sohu.cache.cloud.config.CpaProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * 安全过滤器装配：通过 FilterRegistrationBean 注册 HmacAuthFilter（顺序高于 RequestIdFilter）
 */
@Configuration
public class SecurityConfig {

    @Bean
    public NonceCache nonceCache(CpaProperties properties) {
        return new NonceCache(properties.getSecurity().getClockSkewSeconds());
    }

    @Bean
    public FilterRegistrationBean<HmacAuthFilter> hmacAuthFilterRegistration(CpaProperties properties,
                                                                             NonceCache nonceCache) {
        FilterRegistrationBean<HmacAuthFilter> registration = new FilterRegistrationBean<HmacAuthFilter>();
        registration.setFilter(new HmacAuthFilter(properties, nonceCache));
        registration.addUrlPatterns("/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.setName("hmacAuthFilter");
        return registration;
    }
}
