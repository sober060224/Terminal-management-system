package com.gdou.ferry.dto;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PageQueryTest {

    @Test
    void rejectsInvalidPageAndSize() {
        BizException pageError = assertThrows(BizException.class, () -> new PageQuery(0, 10));
        assertEquals(ErrorCodes.VALIDATION_ERROR, pageError.getCode());

        BizException sizeError = assertThrows(BizException.class, () -> new PageQuery(1, 101));
        assertEquals(ErrorCodes.VALIDATION_ERROR, sizeError.getCode());
    }

    @Test
    void convertsOneBasedPageToPageable() {
        var pageable = new PageQuery(2, 20).pageable(Sort.by("id"));

        assertEquals(1, pageable.getPageNumber());
        assertEquals(20, pageable.getPageSize());
    }
}
