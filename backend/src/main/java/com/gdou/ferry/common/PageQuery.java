package com.gdou.ferry.common;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * 列表接口的分页参数归一化（docs/api.md §8.1）。
 *
 * <p>文档承诺「`page` 小于 1 按 1 处理；`size` 取值范围 1–100，超范围回落默认值」。
 * 不归一化会出现两种坏结果（PR #8 审阅 P2-6）：
 * <ul>
 *   <li>{@code page=0} / {@code size=0} 让 {@code PageRequest.of(-1, 0)} 抛
 *       {@code IllegalArgumentException}，最终落进通用异常处理器变成 500；</li>
 *   <li>{@code size=101} 被 Spring Data 照单全收，放大班次行组装的查询量。</li>
 * </ul>
 *
 * <p>三个管理端列表入口统一从这里取 {@link Pageable}，规则只写一遍。
 */
public final class PageQuery {

    /** 默认每页条数，与 docs/api.md §8.1 一致。 */
    public static final int DEFAULT_SIZE = 10;

    /** 每页条数上限，与 docs/api.md §8.1 一致。 */
    public static final int MAX_SIZE = 100;

    private PageQuery() {
    }

    /** 归一化页码：小于 1 一律按第 1 页。 */
    public static int normalizePage(Integer page) {
        return page == null || page < 1 ? 1 : page;
    }

    /** 归一化每页条数：不在 1–100 内一律回落默认值。 */
    public static int normalizeSize(Integer size) {
        return size == null || size < 1 || size > MAX_SIZE ? DEFAULT_SIZE : size;
    }

    /** 归一化成 Spring Data 的 Pageable（page 对外从 1 开始，对内从 0 开始）。 */
    public static Pageable toPageable(Integer page, Integer size, Sort sort) {
        return PageRequest.of(normalizePage(page) - 1, normalizeSize(size), sort);
    }

    /** 归一化成 Pageable，默认按 id 升序。 */
    public static Pageable toPageable(Integer page, Integer size) {
        return toPageable(page, size, Sort.by(Sort.Direction.ASC, "id"));
    }
}
