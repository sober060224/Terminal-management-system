package com.gdou.ferry.common;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 分页参数归一化（docs/api.md §8.1 / PR #8 审阅 P2-6）。
 *
 * <p>不归一化时 {@code page=0} 会让 {@code PageRequest.of(-1, ...)} 抛
 * IllegalArgumentException 并被兜底成 500，与文档承诺的「按 1 处理」不符。
 */
class PageQueryTest {

    @Test
    void 页码小于1一律按第1页() {
        assertEquals(1, PageQuery.normalizePage(0));
        assertEquals(1, PageQuery.normalizePage(-5));
        assertEquals(1, PageQuery.normalizePage(null));
    }

    @Test
    void 合法页码原样保留() {
        assertEquals(1, PageQuery.normalizePage(1));
        assertEquals(7, PageQuery.normalizePage(7));
    }

    @Test
    void 每页条数越界回落默认值() {
        assertEquals(PageQuery.DEFAULT_SIZE, PageQuery.normalizeSize(0));
        assertEquals(PageQuery.DEFAULT_SIZE, PageQuery.normalizeSize(-1));
        assertEquals(PageQuery.DEFAULT_SIZE, PageQuery.normalizeSize(101));
        assertEquals(PageQuery.DEFAULT_SIZE, PageQuery.normalizeSize(null));
    }

    @Test
    void 每页条数边界值保留() {
        assertEquals(1, PageQuery.normalizeSize(1));
        assertEquals(100, PageQuery.normalizeSize(100));
        assertEquals(25, PageQuery.normalizeSize(25));
    }

    @Test
    void 非法参数归一化后能安全构造Pageable() {
        // 关键回归：旧实现 page-1 = -1 会直接抛异常
        Pageable pageable = PageQuery.toPageable(0, 0, Sort.unsorted());
        assertEquals(0, pageable.getPageNumber());
        assertEquals(PageQuery.DEFAULT_SIZE, pageable.getPageSize());
    }

    @Test
    void 默认排序按id升序() {
        Pageable pageable = PageQuery.toPageable(2, 20);
        assertEquals(1, pageable.getPageNumber());
        assertEquals(20, pageable.getPageSize());
        assertEquals(Sort.by(Sort.Direction.ASC, "id"), pageable.getSort());
    }
}
