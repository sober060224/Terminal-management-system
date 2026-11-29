package com.gdou.ferry.dto;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

/**
 * 公共分页参数。页码从 1 开始，页大小必须在 1-100 之间。
 */
public record PageQuery(int page, int size) {

    public PageQuery {
        if (page < 1) {
            throw new BizException("page 必须大于等于 1", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
        if (size < 1 || size > 100) {
            throw new BizException("size 必须在 1-100 之间", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
    }

    public Pageable pageable(Sort sort) {
        return PageRequest.of(page - 1, size, sort);
    }
}
