package com.sohu.cache.cloud.security;

import lombok.Getter;
import lombok.Setter;

/**
 * 已配置的调用方客户端密钥，toString 对 secretKey 脱敏
 */
@Getter
@Setter
public class ClientKey {

    private String accessKey;
    private String secretKey;
    private String name;

    @Override
    public String toString() {
        return "ClientKey{accessKey='" + accessKey + "', secretKey='****', name='" + name + "'}";
    }
}
