package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.dto.RouteFareForm;
import com.gdou.ferry.dto.RouteFareView;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.RouteFare;
import com.gdou.ferry.repository.RouteFareRepository;
import com.gdou.ferry.repository.RouteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 航线票价标准单测：基础价 + 航程附加费，按航线 upsert。
 */
@ExtendWith(MockitoExtension.class)
class RouteFareServiceTest {

    @Mock
    private RouteRepository routeRepository;
    @Mock
    private RouteFareRepository routeFareRepository;
    @Mock
    private ConfigLock configLock;

    private RouteFareService service;

    @BeforeEach
    void setUp() {
        service = new RouteFareService(routeRepository, routeFareRepository, configLock);
    }

    @Test
    void 首次保存生成新记录且标准价等于基础价加附加费() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", 120);
        when(configLock.lockRoute(1L)).thenReturn(route);
        when(routeFareRepository.findByRouteId(1L)).thenReturn(Optional.empty());
        when(routeFareRepository.save(any(RouteFare.class))).thenAnswer(invocation -> {
            RouteFare fare = invocation.getArgument(0);
            fare.setId(10L);
            return fare;
        });

        RouteFareView view = service.upsert(1L, form("100.00", "50.00"));

        assertTrue(view.priced());
        assertEquals(0, view.standardPrice().compareTo(new BigDecimal("150.00")));
        assertEquals("广州港", view.startPort());
        assertEquals(120, view.durationMin());
    }

    @Test
    void 再次保存更新同一条标准() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", 120);
        RouteFare existing = fare(10L, 1L, "100.00", "50.00");
        when(configLock.lockRoute(1L)).thenReturn(route);
        when(routeFareRepository.findByRouteId(1L)).thenReturn(Optional.of(existing));
        when(routeFareRepository.save(any(RouteFare.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RouteFareView view = service.upsert(1L, form("120.00", "30.00"));

        assertEquals(0, existing.getBasePrice().compareTo(new BigDecimal("120.00")));
        assertEquals(0, existing.getExtraFee().compareTo(new BigDecimal("30.00")));
        assertEquals(0, view.standardPrice().compareTo(new BigDecimal("150.00")));
    }

    @Test
    void 基础价为零或负数返回400() {
        BizException zero = assertThrows(BizException.class, () -> service.upsert(1L, form("0", "0")));
        assertEquals(HttpStatus.BAD_REQUEST, zero.getStatus());
        assertEquals("基础票价必须大于 0", zero.getMessage());

        BizException negative = assertThrows(BizException.class, () -> service.upsert(1L, form("-1", "0")));
        assertEquals(HttpStatus.BAD_REQUEST, negative.getStatus());

        verify(configLock, never()).lockRoute(any());
        verify(routeFareRepository, never()).save(any());
    }

    @Test
    void 附加费为负数返回400() {
        BizException e = assertThrows(BizException.class, () -> service.upsert(1L, form("100", "-0.01")));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals("航程附加费不能为负数", e.getMessage());
    }

    @Test
    void 标准票价合计超过八位整数上限返回400() {
        BizException e = assertThrows(BizException.class,
                () -> service.upsert(1L, form("60000000.00", "40000000.00")));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertTrue(e.getMessage().contains("99999999.99"));
        verify(configLock, never()).lockRoute(any());
        verify(routeFareRepository, never()).save(any());
    }

    @Test
    void 整数票价保存后统一归一化为两位小数() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", 120);
        when(configLock.lockRoute(1L)).thenReturn(route);
        when(routeFareRepository.findByRouteId(1L)).thenReturn(Optional.empty());
        when(routeFareRepository.save(any(RouteFare.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RouteFareView view = service.upsert(1L, form("100", "50"));

        assertEquals(2, view.basePrice().scale());
        assertEquals(2, view.extraFee().scale());
        assertEquals(2, view.standardPrice().scale());
        assertEquals("100.00", view.basePrice().toPlainString());
        assertEquals("50.00", view.extraFee().toPlainString());
        assertEquals("150.00", view.standardPrice().toPlainString());
    }

    @Test
    void 航线不存在时lookup返回404() {
        when(routeRepository.findById(99L)).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class, () -> service.lookup(99L));

        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        assertEquals("航线不存在", e.getMessage());
    }

    @Test
    void 未定价航线lookup返回null() {
        when(routeRepository.findById(1L)).thenReturn(Optional.of(route(1L, "广州-香港", "广州港", "香港港", 120)));
        when(routeFareRepository.findByRouteId(1L)).thenReturn(Optional.empty());

        assertNull(service.lookup(1L));
    }

    @Test
    void 删除未定价航线返回404() {
        when(configLock.lockRoute(1L)).thenReturn(route(1L, "广州-香港", "广州港", "香港港", 120));
        when(routeFareRepository.findByRouteId(1L)).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class, () -> service.delete(1L));

        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        assertEquals("该航线尚未设置票价标准", e.getMessage());
        verify(routeFareRepository, never()).save(any());
    }

    @Test
    void 删除票价标准走逻辑删除() {
        when(configLock.lockRoute(1L)).thenReturn(route(1L, "广州-香港", "广州港", "香港港", 120));
        RouteFare existing = fare(10L, 1L, "100.00", "50.00");
        when(routeFareRepository.findByRouteId(1L)).thenReturn(Optional.of(existing));
        when(routeFareRepository.save(any(RouteFare.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.delete(1L);

        assertEquals(10L, existing.getDeleted());
    }

    @Test
    void 列表包含未定价与已定价航线() {
        Route priced = route(1L, "广州-香港", "广州港", "香港港", 120);
        Route unpriced = route(2L, "深圳-珠海", "深圳港", "珠海港", 150);
        when(routeRepository.searchByPort(any(), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(priced, unpriced), PageRequest.of(0, 10), 2));
        when(routeFareRepository.findByRouteIdIn(anyList()))
                .thenReturn(List.of(fare(10L, 1L, "100.00", "50.00")));

        var page = service.search(null, 1, 10);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(routeRepository).searchByPort(any(), captor.capture());
        assertEquals(Sort.by(Sort.Direction.ASC, "id"), captor.getValue().getSort());
        assertEquals(2, page.items().size());
        assertTrue(page.items().get(0).priced());
        assertEquals(0, page.items().get(0).standardPrice().compareTo(new BigDecimal("150.00")));
        assertEquals(false, page.items().get(1).priced());
        assertNull(page.items().get(1).standardPrice());
    }

    // ------------------------------------------------------------------ 工具

    private static RouteFareForm form(String base, String extra) {
        return new RouteFareForm(new BigDecimal(base), new BigDecimal(extra));
    }

    private static Route route(Long id, String name, String start, String end, int duration) {
        Route route = new Route();
        route.setId(id);
        route.setRouteName(name);
        route.setStartPort(start);
        route.setEndPort(end);
        route.setDurationMin(duration);
        route.setStatus("正常");
        return route;
    }

    private static RouteFare fare(Long id, Long routeId, String base, String extra) {
        RouteFare fare = new RouteFare();
        fare.setId(id);
        fare.setRouteId(routeId);
        fare.setBasePrice(new BigDecimal(base));
        fare.setExtraFee(new BigDecimal(extra));
        return fare;
    }
}
