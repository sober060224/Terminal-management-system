package com.gdou.ferry.service;

import com.gdou.ferry.repository.OrdersRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.Clock;

/**
 * 定时清理超时未支付订单（ADR-0003：@Scheduled 只做清理，不参与锁判断）。
 */
@Service
public class OrderExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(OrderExpiryJob.class);

    private final OrdersRepository ordersRepository;
    private final OrderService orderService;
    private final Clock clock;

    public OrderExpiryJob(OrdersRepository ordersRepository, OrderService orderService, Clock clock) {
        this.ordersRepository = ordersRepository;
        this.orderService = orderService;
        this.clock = clock;
    }

    // 不加外层 @Transactional：跨 Bean 调用 orderService.cancelAsSystem(orderId) 各自开启独立事务，
    // 避免单笔未预期运行时异常回滚整批并中断后续超时订单清理；失败订单交由下一轮定时清理处理。
    @Scheduled(fixedDelayString = "PT5M")
    public void expireStaleOrders() {
        for (Long orderId : ordersRepository.findIdsByStatusAndExpireAtBefore("待支付", LocalDateTime.now(clock))) {
            try {
                orderService.cancelAsSystem(orderId);
            } catch (RuntimeException ex) {
                log.warn("清理超时订单 {} 失败，已跳过等待下一轮定时清理", orderId, ex);
            }
        }
    }
}
