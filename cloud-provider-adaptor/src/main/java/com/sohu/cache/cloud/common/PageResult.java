package com.sohu.cache.cloud.common;

import lombok.Data;

import java.util.Collections;
import java.util.List;

/**
 * 统一分页结果
 */
@Data
public class PageResult<T> {

    private long total;
    private int page;
    private int size;
    private List<T> items;

    public static <T> PageResult<T> of(long total, int page, int size, List<T> items) {
        PageResult<T> result = new PageResult<T>();
        result.setTotal(total);
        result.setPage(page);
        result.setSize(size);
        result.setItems(items == null ? Collections.<T>emptyList() : items);
        return result;
    }
}
