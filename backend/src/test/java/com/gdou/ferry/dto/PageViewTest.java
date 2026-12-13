package com.gdou.ferry.dto;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PageViewTest {

    @Test
    void mapsOneBasedPageContract() {
        PageImpl<String> page = new PageImpl<>(
                List.of("a", "b"), PageRequest.of(1, 2), 5);

        PageView<String> view = PageView.from(page);

        assertEquals(5, view.total());
        assertEquals(2, view.page());
        assertEquals(2, view.size());
        assertEquals(List.of("a", "b"), view.items());
    }
}
