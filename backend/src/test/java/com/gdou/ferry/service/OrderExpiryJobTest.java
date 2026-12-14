package com.gdou.ferry.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.gdou.ferry.repository.OrdersRepository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderExpiryJobTest {

    @Mock
    private OrdersRepository ordersRepository;
    @Mock
    private OrderService orderService;

    private OrderExpiryJob job;

    @BeforeEach
    void setUp() {
        job = new OrderExpiryJob(ordersRepository, orderService,
                Clock.fixed(LocalDateTime.of(2026, 11, 21, 12, 0).atZone(ZoneId.systemDefault()).toInstant(),
                        ZoneId.systemDefault()));
    }

    @Test
    void 超时订单逐个走系统取消入口() {
        when(ordersRepository.findIdsByStatusAndExpireAtBefore("待支付", LocalDateTime.of(2026, 11, 21, 12, 0)))
                .thenReturn(List.of(1L, 2L));
        when(orderService.cancelAsSystem(1L)).thenReturn(true);
        when(orderService.cancelAsSystem(2L)).thenReturn(true);

        job.expireStaleOrders();

        verify(orderService).cancelAsSystem(1L);
        verify(orderService).cancelAsSystem(2L);
    }

    @Test
    void 已被抢先改状态的订单不抛异常() {
        when(ordersRepository.findIdsByStatusAndExpireAtBefore("待支付", LocalDateTime.of(2026, 11, 21, 12, 0)))
                .thenReturn(List.of(1L));
        when(orderService.cancelAsSystem(1L)).thenReturn(false);

        assertDoesNotThrow(() -> job.expireStaleOrders());
    }

    @Test
    void 单笔取消抛运行时异常时继续清理后续超时订单() {
        when(ordersRepository.findIdsByStatusAndExpireAtBefore("待支付", LocalDateTime.of(2026, 11, 21, 12, 0)))
                .thenReturn(List.of(1L, 2L, 3L));
        when(orderService.cancelAsSystem(1L)).thenThrow(new RuntimeException("simulated lock timeout"));
        when(orderService.cancelAsSystem(2L)).thenReturn(true);
        when(orderService.cancelAsSystem(3L)).thenReturn(false);

        assertDoesNotThrow(() -> job.expireStaleOrders());

        verify(orderService).cancelAsSystem(1L);
        verify(orderService).cancelAsSystem(2L);
        verify(orderService).cancelAsSystem(3L);
    }

    @Test
    void 定时入口无外层事务且依赖OrderService单笔独立事务() throws NoSuchMethodException {
        Method jobMethod = OrderExpiryJob.class.getMethod("expireStaleOrders");
        assertFalse(OrderExpiryJob.class.isAnnotationPresent(Transactional.class));
        assertFalse(jobMethod.isAnnotationPresent(Transactional.class));

        Method cancelMethod = OrderService.class.getMethod("cancelAsSystem", Long.class);
        Transactional tx = cancelMethod.getAnnotation(Transactional.class);
        assertNotNull(tx);
        assertEquals(Isolation.READ_COMMITTED, tx.isolation());
    }
}
