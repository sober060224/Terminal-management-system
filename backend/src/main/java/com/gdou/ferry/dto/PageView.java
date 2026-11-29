package com.gdou.ferry.dto;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * 公共分页响应。字段顺序与 docs/api.md 的 PageView 契约一致。
 */
public record PageView<T>(
        long total,
        int page,
        int size,
        List<T> items) {

    public static <T> PageView<T> from(Page<T> page) {
        return new PageView<>(
                page.getTotalElements(),
                page.getNumber() + 1,
                page.getSize(),
                page.getContent()
        );
    }
}
