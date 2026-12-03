package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;

/**
 * 分页参数归一化与偏移量计算
 *
 * <p>偏移量必须以 long 计算后再校验：直接用 int 计算 {@code (page - 1) * size} 会在超大页码时溢出为负数，
 * 最终生成 {@code LIMIT 负偏移, 行数} 这样的非法 SQL（MySQL 语法错误，接口返回 500 而不是 400）。
 *
 * <p>本类放在 operation 包是为了让 operation 与 network 两个包共用同一份分页口径
 * （common 包不在本次改动范围内）。
 */
public final class PageOffset {

    /**
     * 单页最大行数
     */
    public static final int MAX_SIZE = 200;

    private final int page;
    private final int size;
    private final int offset;

    private PageOffset(int page, int size, int offset) {
        this.page = page;
        this.size = size;
        this.offset = offset;
    }

    /**
     * 归一化分页参数并计算偏移量；偏移量超出 int 范围时抛 400（INVALID_PARAM）
     */
    public static PageOffset of(int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(MAX_SIZE, Math.max(1, size));
        long offset = (long) (safePage - 1) * (long) safeSize;
        if (offset > Integer.MAX_VALUE) {
            throw new CpaException(ErrorCode.INVALID_PARAM,
                    "分页参数过大: page=" + page + ", size=" + size);
        }
        return new PageOffset(safePage, safeSize, (int) offset);
    }

    public int getPage() {
        return page;
    }

    public int getSize() {
        return size;
    }

    public int getOffset() {
        return offset;
    }
}
