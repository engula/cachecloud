package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 适配器统一分页响应模型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudPageResult<T> {
    private long total;
    private int page;
    private int size;
    private List<T> items = Collections.emptyList();
}
