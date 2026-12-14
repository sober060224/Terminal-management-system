package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.dto.CheckInForms;
import com.gdou.ferry.dto.CheckInViews;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.ScheduleReference;
import com.gdou.ferry.dto.UserReference;
import com.gdou.ferry.entity.CheckIn;
import com.gdou.ferry.entity.Orders;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Seat;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.entity.Ticket;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.CheckInRepository;
import com.gdou.ferry.repository.OrdersRepository;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import com.gdou.ferry.repository.TicketRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CheckInServiceTest {

    private static final LocalDateTime FIXED_NOW = LocalDateTime.of(2026, 12, 12, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock CLOCK = Clock.fixed(FIXED_NOW.atZone(ZONE).toInstant(), ZONE);

    private ScheduleRepository scheduleRepository;
    private RouteRepository routeRepository;
    private ShipRepository shipRepository;
    private SeatRepository seatRepository;
    private OrdersRepository ordersRepository;
    private TicketRepository ticketRepository;
    private CheckInRepository checkInRepository;
    private ScheduleLock scheduleLock;
    private UserDirectoryService userDirectoryService;
    private EntityManager entityManager;
    private CheckInService service;

    @BeforeEach
    void setUp() {
        scheduleRepository = mock(ScheduleRepository.class);
        routeRepository = mock(RouteRepository.class);
        shipRepository = mock(ShipRepository.class);
        seatRepository = mock(SeatRepository.class);
        ordersRepository = mock(OrdersRepository.class);
        ticketRepository = mock(TicketRepository.class);
        checkInRepository = mock(CheckInRepository.class);
        scheduleLock = mock(ScheduleLock.class);
        userDirectoryService = mock(UserDirectoryService.class);
        entityManager = mock(EntityManager.class);
        service = new CheckInService(
                scheduleRepository,
                routeRepository,
                shipRepository,
                seatRepository,
                ordersRepository,
                ticketRepository,
                checkInRepository,
                scheduleLock,
                userDirectoryService,
                CLOCK,
                entityManager);
        when(routeRepository.findAllById(any())).thenReturn(List.of());
        when(shipRepository.findAllById(any())).thenReturn(List.of());
        when(seatRepository.findAllById(any())).thenReturn(List.of());
        when(userDirectoryService.findById(anyLong())).thenReturn(Optional.empty());
        when(userDirectoryService.findAllByIds(any())).thenReturn(List.of());
    }

    @Test
    void 核验原因按固定优先级覆盖全部分支() {
        Schedule onSale = schedule(1L, "售票中", FIXED_NOW.plusHours(2));

        assertEquals("已退票", service.evaluateFailureReason(
                "已退票", 99L, schedule(2L, "已发船", FIXED_NOW.minusHours(1)), FIXED_NOW));
        assertEquals("未支付", service.evaluateFailureReason(
                "待支付", 99L, onSale, FIXED_NOW));
        assertEquals("未支付", service.evaluateFailureReason(
                "已取消", 99L, onSale, FIXED_NOW));
        assertEquals("已检票", service.evaluateFailureReason(
                "已检票", 1L, onSale, FIXED_NOW));
        assertEquals("已检票", service.evaluateFailureReason(
                "已完成", 1L, onSale, FIXED_NOW));
        assertEquals("非本次班", service.evaluateFailureReason(
                "已支付", 99L, onSale, FIXED_NOW));
        assertEquals("班次未开售", service.evaluateFailureReason(
                "已支付", 3L, schedule(3L, "待发布", FIXED_NOW.plusHours(2)), FIXED_NOW));
        assertEquals("班次已取消", service.evaluateFailureReason(
                "已支付", 4L, schedule(4L, "已取消", FIXED_NOW.plusHours(2)), FIXED_NOW));
        assertEquals("已过期", service.evaluateFailureReason(
                "已支付", 5L, schedule(5L, "已发船", FIXED_NOW.plusHours(2)), FIXED_NOW));
        assertEquals("已过期", service.evaluateFailureReason(
                "已支付", 6L, schedule(6L, "已完成", FIXED_NOW.plusHours(2)), FIXED_NOW));
        assertEquals("已过期", service.evaluateFailureReason(
                "已支付", 7L, schedule(7L, "售票中", FIXED_NOW), FIXED_NOW));
        assertEquals("已过期", service.evaluateFailureReason(
                "已支付", 8L, schedule(8L, "售票中", FIXED_NOW.minusMinutes(1)), FIXED_NOW));
        assertNull(service.evaluateFailureReason("已支付", 9L, schedule(9L, "售票中", FIXED_NOW.plusMinutes(1)), FIXED_NOW));
        assertEquals("票状态异常", service.evaluateFailureReason(
                "未知状态", 9L, schedule(9L, "售票中", FIXED_NOW.plusHours(1)), FIXED_NOW));
    }

    @Test
    void 日期状态与标靶参数校验统一返回四百() {
        assertValidation(() -> service.listSchedules(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 12), null));
        assertValidation(() -> service.listSchedules(null, null, "非法状态"));
        assertValidation(() -> service.listRecords(1L, "非法状态", new PageQuery(1, 10)));
        assertValidation(() -> service.preview(0L, 1L, null));
        assertValidation(() -> service.preview(1L, null, null));
        assertValidation(() -> service.preview(1L, 1L, 1L));
        assertValidation(() -> service.preview(1L, -1L, null));
        assertValidation(() -> service.preview(1L, null, 0L));
        assertValidation(() -> service.listRecords(0L, null, new PageQuery(1, 10)));
        assertValidation(() -> service.summary(0L));
        assertValidation(() -> service.submit(
                new CheckInForms.SubmitRequest(1L, 1L, 1L, null, null),
                loginUser(900L, Role.SELLER)));
    }

    @Test
    void 未登录提交返回四百零一() {
        BizException error = assertThrows(BizException.class,
                () -> service.submit(new CheckInForms.SubmitRequest(1L, 1L, null, null, null), null));

        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatus());
        assertEquals(ErrorCodes.NOT_LOGGED_IN, error.getCode());
        verify(scheduleRepository, never()).existsById(anyLong());
    }

    @Test
    void 预查资源不存在返回四零四且从不写检票记录() {
        when(scheduleRepository.findById(1L)).thenReturn(Optional.empty());
        assertNotFound(() -> service.preview(1L, 1L, null));

        Schedule schedule = schedule(2L, "售票中", FIXED_NOW.plusHours(2));
        when(scheduleRepository.findById(2L)).thenReturn(Optional.of(schedule));
        when(ticketRepository.findById(10L)).thenReturn(Optional.empty());
        assertNotFound(() -> service.preview(2L, 10L, null));

        when(ordersRepository.findById(20L)).thenReturn(Optional.empty());
        assertNotFound(() -> service.preview(2L, null, 20L));

        Orders order = order(21L, 2L, "已支付");
        when(ordersRepository.findById(21L)).thenReturn(Optional.of(order));
        when(ticketRepository.findByOrderIdOrderByIdAsc(21L)).thenReturn(List.of());
        assertNotFound(() -> service.preview(2L, null, 21L));

        verify(checkInRepository, never()).saveAndFlush(any(CheckIn.class));
    }

    @Test
    void 提交资源不存在返回四零四且加锁前后均不写记录() {
        LoginUser seller = loginUser(900L, Role.SELLER);
        CheckInForms.SubmitRequest ticketForm = new CheckInForms.SubmitRequest(1L, 10L, null, null, null);

        when(scheduleRepository.existsById(1L)).thenReturn(false);
        assertNotFound(() -> service.submit(ticketForm, seller));

        when(scheduleRepository.existsById(1L)).thenReturn(true);
        when(ticketRepository.findById(10L)).thenReturn(Optional.empty());
        assertNotFound(() -> service.submit(ticketForm, seller));

        CheckInForms.SubmitRequest orderForm = new CheckInForms.SubmitRequest(1L, null, 20L, null, null);
        when(ordersRepository.existsById(20L)).thenReturn(false);
        assertNotFound(() -> service.submit(orderForm, seller));

        when(ordersRepository.existsById(20L)).thenReturn(true);
        when(ticketRepository.findByOrderIdOrderByIdAsc(20L)).thenReturn(List.of());
        assertNotFound(() -> service.submit(orderForm, seller));

        verify(scheduleLock, never()).lockAll(any(Long[].class));
        verify(checkInRepository, never()).saveAndFlush(any(CheckIn.class));
    }

    @Test
    void 待发布班次预查不可检票而提交直接冲突且不落库() {
        Schedule pending = schedule(1L, "待发布", FIXED_NOW.plusHours(2));
        Ticket ticket = ticket(10L, 20L, 1L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(pending));
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        when(ordersRepository.findById(20L)).thenReturn(Optional.of(order));

        CheckInViews.PreviewView preview = service.preview(1L, 10L, null);

        assertFalse(preview.items().getFirst().checkable());
        assertEquals("班次未开售", preview.items().getFirst().failReason());

        stubSingleLock(pending, ticket, order);
        BizException error = assertThrows(BizException.class,
                () -> service.submit(new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                        loginUser(900L, Role.SELLER)));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(ErrorCodes.CONFLICT, error.getCode());
        verify(checkInRepository, never()).saveAndFlush(any(CheckIn.class));
    }

    @Test
    void 单票成功检票按锁顺序更新票并联动订单且时间取固定时钟() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket ticket = ticket(10L, 20L, 1L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        stubSingleLock(target, ticket, order);
        when(ticketRepository.markCheckedIn(10L)).thenReturn(1);
        mockCheckInIds(700L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已支付"))).thenReturn(0L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已检票", "已完成"))).thenReturn(1L);
        when(ordersRepository.markCheckedIn(20L)).thenReturn(1);
        Orders refreshed = order(20L, 1L, "已检票");
        when(ordersRepository.findById(20L)).thenReturn(Optional.of(refreshed));
        UserReference seller = new UserReference(900L, "seller", "检票员", Role.SELLER, UserStatus.ACTIVE);
        when(userDirectoryService.findById(900L)).thenReturn(Optional.of(seller));

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                loginUser(900L, Role.SELLER));

        InOrder orderOfCalls = inOrder(entityManager, scheduleLock, ordersRepository);
        orderOfCalls.verify(entityManager).clear();
        orderOfCalls.verify(scheduleLock).lockAll(any(Long[].class));
        orderOfCalls.verify(ordersRepository).findByIdForUpdate(20L);
        ArgumentCaptor<CheckIn> captor = ArgumentCaptor.forClass(CheckIn.class);
        verify(checkInRepository).saveAndFlush(captor.capture());
        CheckIn saved = captor.getValue();
        assertEquals(10L, saved.getTicketId());
        assertEquals(900L, saved.getSellerId());
        assertEquals("成功", saved.getStatus());
        assertNull(saved.getFailReason());
        assertEquals(FIXED_NOW, saved.getCheckTime());
        assertEquals(1, view.successCount());
        assertEquals(0, view.failedCount());
        assertEquals(0, view.skippedCount());
        assertEquals("已检票", view.orderStatus());
        assertEquals("SUCCESS", view.items().getFirst().outcome());
        assertEquals(700L, view.items().getFirst().checkInId());
        assertEquals(FIXED_NOW, view.items().getFirst().checkTime());
        assertEquals(900L, view.seller().id());
        verify(ticketRepository).markCheckedIn(10L);
        verify(ordersRepository).markCheckedIn(20L);
    }

    @Test
    void 单票已退票失败仍落失败记录() {
        assertSingleFailure("已退票", "已退票", 1L, FIXED_NOW.plusHours(2));
    }

    @Test
    void 单票未支付失败仍落失败记录() {
        assertSingleFailure("待支付", "未支付", 1L, FIXED_NOW.plusHours(2));
    }

    @Test
    void 单票已检票失败仍落失败记录() {
        assertSingleFailure("已检票", "已检票", 1L, FIXED_NOW.plusHours(2));
    }

    @Test
    void 单票跨班次失败仍落失败记录() {
        assertSingleFailure("已支付", "非本次班", 99L, FIXED_NOW.plusHours(2));
    }

    @Test
    void 单票已过期失败仍落失败记录() {
        assertSingleFailure("已支付", "已过期", 1L, FIXED_NOW);
    }

    @Test
    void 条件更新输家重读已检票状态并落失败记录() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket paid = ticket(10L, 20L, 1L, "已支付");
        Ticket checked = ticket(10L, 20L, 1L, "已检票");
        Orders order = order(20L, 1L, "已支付");
        stubSingleLock(target, paid, order);
        when(ticketRepository.findById(10L)).thenReturn(
                Optional.of(paid), Optional.of(paid), Optional.of(checked));
        when(ticketRepository.markCheckedIn(10L)).thenReturn(0);
        mockCheckInIds(710L);

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                loginUser(900L, Role.SELLER));

        assertEquals(0, view.successCount());
        assertEquals(1, view.failedCount());
        assertEquals("FAILED", view.items().getFirst().outcome());
        assertEquals("已检票", view.items().getFirst().failReason());
        assertEquals("已检票", view.items().getFirst().ticketStatus());
        verify(ordersRepository, never()).markCheckedIn(anyLong());
    }

    @Test
    void 成功记录触发数据库唯一触发器时返回冲突() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket ticket = ticket(10L, 20L, 1L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        stubSingleLock(target, ticket, order);
        when(ticketRepository.markCheckedIn(10L)).thenReturn(1);
        when(checkInRepository.saveAndFlush(any(CheckIn.class))).thenThrow(
                new DataIntegrityViolationException(
                        "duplicate", new SQLException("duplicate", "45000")));

        BizException error = assertThrows(BizException.class,
                () -> service.submit(new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                        loginUser(900L, Role.SELLER)));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(ErrorCodes.CONFLICT, error.getCode());
        assertEquals("该票已成功检票，不能重复检票", error.getMessage());
    }

    @Test
    void 整单多张可检票全部成功并联动订单为已检票() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket first = ticket(10L, 20L, 1L, "已支付");
        Ticket second = ticket(11L, 20L, 1L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        when(ordersRepository.existsById(20L)).thenReturn(true);
        when(scheduleRepository.existsById(1L)).thenReturn(true);
        when(ticketRepository.findByOrderIdOrderByIdAsc(20L)).thenReturn(List.of(first, second));
        when(scheduleLock.lockAll(any(Long[].class))).thenReturn(Map.of(1L, target));
        when(ordersRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(order));
        when(ticketRepository.markCheckedIn(anyLong())).thenReturn(1);
        mockCheckInIds(720L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已支付"))).thenReturn(0L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已检票", "已完成"))).thenReturn(2L);
        when(ordersRepository.markCheckedIn(20L)).thenReturn(1);
        when(ordersRepository.findById(20L)).thenReturn(Optional.of(order(20L, 1L, "已检票")));

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, null, 20L, null, null),
                loginUser(900L, Role.SELLER));

        assertEquals("ORDER", view.mode());
        assertEquals(2, view.successCount());
        assertEquals(0, view.failedCount());
        assertEquals(0, view.skippedCount());
        assertEquals("已检票", view.orderStatus());
        assertTrue(view.items().stream().allMatch(item -> "SUCCESS".equals(item.outcome())));
        assertEquals(720L, view.items().get(0).checkInId());
        assertEquals(721L, view.items().get(1).checkInId());
        verify(checkInRepository, org.mockito.Mockito.times(2)).saveAndFlush(any(CheckIn.class));
        verify(ordersRepository).markCheckedIn(20L);
    }

    @Test
    void 跨班次部分改签整单只处理本班次可检票其余跳过() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket checkable = ticket(10L, 20L, 1L, "已支付");
        Ticket refunded = ticket(11L, 20L, 2L, "已退票");
        Ticket otherSchedule = ticket(12L, 20L, 3L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        when(ordersRepository.existsById(20L)).thenReturn(true);
        when(scheduleRepository.existsById(1L)).thenReturn(true);
        when(scheduleRepository.existsById(2L)).thenReturn(true);
        when(scheduleRepository.existsById(3L)).thenReturn(true);
        when(ticketRepository.findByOrderIdOrderByIdAsc(20L))
                .thenReturn(List.of(checkable, refunded, otherSchedule));
        when(scheduleLock.lockAll(any(Long[].class))).thenReturn(Map.of(1L, target));
        when(ordersRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(order));
        when(ticketRepository.markCheckedIn(10L)).thenReturn(1);
        mockCheckInIds(730L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已支付"))).thenReturn(1L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已检票", "已完成"))).thenReturn(1L);

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, null, 20L, null, null),
                loginUser(900L, Role.SELLER));

        assertEquals(1, view.successCount());
        assertEquals(0, view.failedCount());
        assertEquals(2, view.skippedCount());
        assertEquals("SUCCESS", item(view, 10L).outcome());
        assertEquals("SKIPPED", item(view, 11L).outcome());
        assertEquals("已退票", item(view, 11L).failReason());
        assertNull(item(view, 11L).checkInId());
        assertNull(item(view, 11L).checkTime());
        assertEquals("SKIPPED", item(view, 12L).outcome());
        assertEquals("非本次班", item(view, 12L).failReason());
        assertNull(item(view, 12L).checkInId());
        verify(checkInRepository).saveAndFlush(any(CheckIn.class));
        verify(ordersRepository, never()).markCheckedIn(anyLong());
    }

    @Test
    void 整单零张本班次可检票时为每张票各写一条失败记录() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket refunded = ticket(10L, 20L, 1L, "已退票");
        Ticket otherSchedule = ticket(11L, 20L, 2L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        when(ordersRepository.existsById(20L)).thenReturn(true);
        when(scheduleRepository.existsById(1L)).thenReturn(true);
        when(scheduleRepository.existsById(2L)).thenReturn(true);
        when(ticketRepository.findByOrderIdOrderByIdAsc(20L)).thenReturn(List.of(refunded, otherSchedule));
        when(scheduleLock.lockAll(any(Long[].class))).thenReturn(Map.of(1L, target));
        when(ordersRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(order));
        mockCheckInIds(740L);

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, null, 20L, null, null),
                loginUser(900L, Role.SELLER));

        assertEquals(0, view.successCount());
        assertEquals(2, view.failedCount());
        assertEquals(0, view.skippedCount());
        assertEquals("FAILED", item(view, 10L).outcome());
        assertEquals("已退票", item(view, 10L).failReason());
        assertEquals("FAILED", item(view, 11L).outcome());
        assertEquals("非本次班", item(view, 11L).failReason());
        verify(checkInRepository, org.mockito.Mockito.times(2)).saveAndFlush(any(CheckIn.class));
        verify(ticketRepository, never()).markCheckedIn(anyLong());
    }

    @Test
    void 已取消班次存在本班次已支付票时整批拒绝且不落库() {
        Schedule cancelled = schedule(1L, "已取消", FIXED_NOW.plusHours(2));
        Ticket ticket = ticket(10L, 20L, 1L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        stubSingleLock(cancelled, ticket, order);

        BizException error = assertThrows(BizException.class,
                () -> service.submit(new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                        loginUser(900L, Role.SELLER)));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(ErrorCodes.CONFLICT, error.getCode());
        verify(checkInRepository, never()).saveAndFlush(any(CheckIn.class));
    }

    @Test
    void 已取消班次已退票按优先级仍写失败记录() {
        assertSingleFailure("已退票", "已退票", 1L, "已取消", FIXED_NOW.plusHours(2));
    }

    @Test
    void 禁用检票员在记录分页中仍返回当前姓名与禁用状态() {
        when(scheduleRepository.existsById(1L)).thenReturn(true);
        CheckIn checkIn = new CheckIn();
        checkIn.setId(700L);
        checkIn.setTicketId(10L);
        checkIn.setSellerId(55L);
        checkIn.setStatus("失败");
        checkIn.setFailReason("已过期");
        checkIn.setCheckTime(FIXED_NOW.minusMinutes(5));
        when(checkInRepository.findPage(eq(1L), any(), any()))
                .thenReturn(new PageImpl<>(List.of(checkIn), PageRequest.of(0, 10), 1));
        Ticket ticket = ticket(10L, 20L, 1L, "已支付");
        ticket.setSeatId(44L);
        when(ticketRepository.findAllById(any())).thenReturn(List.of(ticket));
        Seat seat = new Seat();
        seat.setId(44L);
        seat.setSeatNo("A1");
        when(seatRepository.findAllById(any())).thenReturn(List.of(seat));
        UserReference disabledSeller = new UserReference(
                55L, "old-seller", "禁用检票员", Role.SELLER, UserStatus.DISABLED);
        when(userDirectoryService.findAllByIds(any())).thenReturn(List.of(disabledSeller));

        PageView<CheckInViews.RecordView> page = service.listRecords(
                1L, null, new PageQuery(1, 10));

        assertEquals(1, page.total());
        assertEquals(1, page.page());
        assertEquals(10, page.size());
        CheckInViews.RecordView record = page.items().getFirst();
        assertEquals(700L, record.id());
        assertEquals(10L, record.ticketId());
        assertEquals(20L, record.orderId());
        assertEquals(1L, record.scheduleId());
        assertEquals("A1", record.seatNo());
        assertEquals("已过期", record.failReason());
        assertEquals("禁用检票员", record.seller().name());
        assertEquals(UserStatus.DISABLED, record.seller().status());
    }

    @Test
    void 班次统计只统计已支付与已检票已完成且三数自洽() {
        Schedule schedule = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(schedule));
        when(ticketRepository.countByScheduleIdAndStatusIn(1L, List.of("已检票", "已完成")))
                .thenReturn(2L);
        when(ticketRepository.countByScheduleIdAndStatusIn(1L, List.of("已支付")))
                .thenReturn(3L);

        CheckInViews.SummaryView summary = service.summary(1L);

        assertEquals(5L, summary.totalSold());
        assertEquals(2L, summary.checkedInCount());
        assertEquals(3L, summary.uncheckedCount());
        assertEquals(summary.totalSold(), summary.checkedInCount() + summary.uncheckedCount());
    }

    @Test
    void 选班次使用半开区间并批量补全航线船名() {
        LocalDate day = LocalDate.of(2026, 12, 12);
        Schedule schedule = schedule(1L, "售票中", day.atTime(8, 0));
        Route route = new Route();
        route.setId(schedule.getRouteId());
        route.setRouteName("甲港-乙港");
        Ship ship = new Ship();
        ship.setId(schedule.getShipId());
        ship.setShipName("海风号");
        when(scheduleRepository.findForCheckIn(
                day.atStartOfDay(), day.plusDays(1).atStartOfDay(), "售票中"))
                .thenReturn(List.of(schedule));
        when(routeRepository.findAllById(any())).thenReturn(List.of(route));
        when(shipRepository.findAllById(any())).thenReturn(List.of(ship));

        List<ScheduleReference> result = service.listSchedules(day, day, " 售票中 ");

        assertEquals(1, result.size());
        assertEquals("甲港-乙港", result.getFirst().routeName());
        assertEquals("海风号", result.getFirst().shipName());
        assertEquals(schedule.getDepartTime(), result.getFirst().departTime());
    }

    @Test
    void 整单预查统计可检与不可检数量() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Orders order = order(20L, 1L, "已支付");
        Ticket paid = ticket(10L, 20L, 1L, "已支付");
        Ticket refunded = ticket(11L, 20L, 1L, "已退票");
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(target));
        when(ordersRepository.findById(20L)).thenReturn(Optional.of(order));
        when(ticketRepository.findByOrderIdOrderByIdAsc(20L)).thenReturn(List.of(paid, refunded));

        CheckInViews.PreviewView preview = service.preview(1L, null, 20L);

        assertEquals("ORDER", preview.mode());
        assertEquals(2, preview.totalCount());
        assertEquals(1, preview.checkableCount());
        assertEquals(1, preview.uncheckableCount());
        assertTrue(preview.items().getFirst().checkable());
        assertEquals("已退票", preview.items().get(1).failReason());
        verify(checkInRepository, never()).saveAndFlush(any(CheckIn.class));
    }

    @Test
    void 提交事务使用读已提交隔离级别() throws Exception {
        var method = CheckInService.class.getMethod(
                "submit", CheckInForms.SubmitRequest.class, LoginUser.class);
        Transactional transactional = method.getAnnotation(Transactional.class);

        assertTrue(transactional != null);
        assertEquals(Isolation.READ_COMMITTED, transactional.isolation());
    }

    @Test
    void 整单同属同一非目标班次只查询班次存在性一次() {
        Schedule target = schedule(1L, "售票中", FIXED_NOW.plusHours(2));
        Ticket first = ticket(10L, 20L, 99L, "已支付");
        Ticket second = ticket(11L, 20L, 99L, "已支付");
        Orders order = order(20L, 1L, "已支付");
        when(scheduleRepository.existsById(1L)).thenReturn(true);
        when(scheduleRepository.existsById(99L)).thenReturn(true);
        when(ordersRepository.existsById(20L)).thenReturn(true);
        when(ticketRepository.findByOrderIdOrderByIdAsc(20L)).thenReturn(List.of(first, second));
        when(scheduleLock.lockAll(any(Long[].class))).thenReturn(Map.of(1L, target));
        when(ordersRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(order));
        mockCheckInIds(760L);

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, null, 20L, null, null),
                loginUser(900L, Role.SELLER));

        assertEquals(0, view.successCount());
        assertEquals(2, view.failedCount());
        verify(scheduleRepository, org.mockito.Mockito.times(1)).existsById(99L);
    }

    @Test
    void 待发布班次面对已退票或非本次班按预查原因落库失败() {
        Schedule pending = schedule(1L, "待发布", FIXED_NOW.plusHours(2));
        Ticket refunded = ticket(10L, 20L, 1L, "已退票");
        Orders order1 = order(20L, 1L, "已支付");
        Ticket otherSchedule = ticket(11L, 21L, 2L, "已支付");
        Orders order2 = order(21L, 2L, "已支付");
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(pending));
        when(ordersRepository.findById(20L)).thenReturn(Optional.of(order1));
        when(ordersRepository.findById(21L)).thenReturn(Optional.of(order2));
        stubSingleLock(pending, refunded, order1);
        stubSingleLock(pending, otherSchedule, order2);
        mockCheckInIds(780L);

        CheckInViews.PreviewView refundedPreview = service.preview(1L, 10L, null);
        assertFalse(refundedPreview.items().getFirst().checkable());
        assertEquals("已退票", refundedPreview.items().getFirst().failReason());

        CheckInViews.SubmitView refundedSubmit = service.submit(
                new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                loginUser(900L, Role.SELLER));
        assertEquals(0, refundedSubmit.successCount());
        assertEquals(1, refundedSubmit.failedCount());
        assertEquals("FAILED", refundedSubmit.items().getFirst().outcome());
        assertEquals("已退票", refundedSubmit.items().getFirst().failReason());

        CheckInViews.PreviewView otherPreview = service.preview(1L, 11L, null);
        assertFalse(otherPreview.items().getFirst().checkable());
        assertEquals("非本次班", otherPreview.items().getFirst().failReason());

        CheckInViews.SubmitView otherSubmit = service.submit(
                new CheckInForms.SubmitRequest(1L, 11L, null, null, null),
                loginUser(900L, Role.SELLER));
        assertEquals(0, otherSubmit.successCount());
        assertEquals(1, otherSubmit.failedCount());
        assertEquals("FAILED", otherSubmit.items().getFirst().outcome());
        assertEquals("非本次班", otherSubmit.items().getFirst().failReason());

        ArgumentCaptor<CheckIn> captor = ArgumentCaptor.forClass(CheckIn.class);
        verify(checkInRepository, org.mockito.Mockito.times(2)).saveAndFlush(captor.capture());
        assertEquals("失败", captor.getAllValues().get(0).getStatus());
        assertEquals("已退票", captor.getAllValues().get(0).getFailReason());
        assertEquals("失败", captor.getAllValues().get(1).getStatus());
        assertEquals("非本次班", captor.getAllValues().get(1).getFailReason());
    }

    @Test
    void 提交检票时间截断至整秒与数据库精度一致() {
        LocalDateTime nowWithNanos = LocalDateTime.of(2026, 12, 12, 12, 0, 15, 789_000_000);
        LocalDateTime expectedTruncated = LocalDateTime.of(2026, 12, 12, 12, 0, 15);
        Clock nanoClock = Clock.fixed(nowWithNanos.atZone(ZONE).toInstant(), ZONE);
        CheckInService nanoService = new CheckInService(
                scheduleRepository,
                routeRepository,
                shipRepository,
                seatRepository,
                ordersRepository,
                ticketRepository,
                checkInRepository,
                scheduleLock,
                userDirectoryService,
                nanoClock,
                entityManager);

        Schedule target = schedule(1L, "售票中", expectedTruncated.plusHours(2));
        Ticket paid = ticket(10L, 20L, 1L, "已支付");
        Orders order1 = order(20L, 1L, "已支付");
        stubSingleLock(target, paid, order1);
        when(ticketRepository.markCheckedIn(10L)).thenReturn(1);
        mockCheckInIds(790L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已支付"))).thenReturn(0L);
        when(ticketRepository.countByOrderIdAndStatusIn(20L, List.of("已检票", "已完成"))).thenReturn(1L);
        when(ordersRepository.markCheckedIn(20L)).thenReturn(1);
        when(ordersRepository.findById(20L)).thenReturn(Optional.of(order(20L, 1L, "已检票")));

        CheckInViews.SubmitView successView = nanoService.submit(
                new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                loginUser(900L, Role.SELLER));
        assertEquals(expectedTruncated, successView.items().getFirst().checkTime());
        assertEquals(0, successView.items().getFirst().checkTime().getNano());

        Ticket refunded = ticket(11L, 21L, 1L, "已退票");
        Orders order2 = order(21L, 1L, "已退票");
        stubSingleLock(target, refunded, order2);

        CheckInViews.SubmitView failedView = nanoService.submit(
                new CheckInForms.SubmitRequest(1L, 11L, null, null, null),
                loginUser(900L, Role.SELLER));
        assertEquals(expectedTruncated, failedView.items().getFirst().checkTime());
        assertEquals(0, failedView.items().getFirst().checkTime().getNano());

        ArgumentCaptor<CheckIn> captor = ArgumentCaptor.forClass(CheckIn.class);
        verify(checkInRepository, org.mockito.Mockito.times(2)).saveAndFlush(captor.capture());
        assertEquals(expectedTruncated, captor.getAllValues().get(0).getCheckTime());
        assertEquals(expectedTruncated, captor.getAllValues().get(1).getCheckTime());
    }

    private void assertSingleFailure(String ticketStatus,
                                     String expectedReason,
                                     Long ticketScheduleId,
                                     LocalDateTime departTime) {
        assertSingleFailure(ticketStatus, expectedReason, ticketScheduleId, "售票中", departTime);
    }

    private void assertSingleFailure(String ticketStatus,
                                     String expectedReason,
                                     Long ticketScheduleId,
                                     String targetStatus,
                                     LocalDateTime departTime) {
        Schedule target = schedule(1L, targetStatus, departTime);
        Ticket ticket = ticket(10L, 20L, ticketScheduleId, ticketStatus);
        Orders order = order(20L, 1L, "已支付");
        when(scheduleRepository.existsById(1L)).thenReturn(true);
        if (!Long.valueOf(1L).equals(ticketScheduleId)) {
            when(scheduleRepository.existsById(ticketScheduleId)).thenReturn(false);
        }
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        when(scheduleLock.lockAll(any(Long[].class))).thenReturn(Map.of(1L, target));
        when(ordersRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(order));
        mockCheckInIds(750L);

        CheckInViews.SubmitView view = service.submit(
                new CheckInForms.SubmitRequest(1L, 10L, null, null, null),
                loginUser(900L, Role.SELLER));

        assertEquals(0, view.successCount());
        assertEquals(1, view.failedCount());
        assertEquals(0, view.skippedCount());
        CheckInViews.SubmitItemView item = view.items().getFirst();
        assertEquals("FAILED", item.outcome());
        assertEquals(expectedReason, item.failReason());
        assertEquals(ticketStatus, item.ticketStatus());
        assertEquals(750L, item.checkInId());
        assertEquals(FIXED_NOW, item.checkTime());
        ArgumentCaptor<CheckIn> captor = ArgumentCaptor.forClass(CheckIn.class);
        verify(checkInRepository).saveAndFlush(captor.capture());
        assertEquals("失败", captor.getValue().getStatus());
        assertEquals(expectedReason, captor.getValue().getFailReason());
        assertEquals(FIXED_NOW, captor.getValue().getCheckTime());
        verify(ticketRepository, never()).markCheckedIn(anyLong());
    }

    private void stubSingleLock(Schedule target, Ticket ticket, Orders order) {
        when(scheduleRepository.existsById(target.getId())).thenReturn(true);
        if (!target.getId().equals(ticket.getScheduleId())) {
            when(scheduleRepository.existsById(ticket.getScheduleId())).thenReturn(false);
        }
        when(ticketRepository.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(scheduleLock.lockAll(any(Long[].class))).thenReturn(Map.of(target.getId(), target));
        when(ordersRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
    }

    private void mockCheckInIds(long start) {
        AtomicLong sequence = new AtomicLong(start);
        when(checkInRepository.saveAndFlush(any(CheckIn.class))).thenAnswer(invocation -> {
            CheckIn checkIn = invocation.getArgument(0);
            if (checkIn.getId() == null) {
                checkIn.setId(sequence.getAndIncrement());
            }
            return checkIn;
        });
    }

    private static CheckInViews.SubmitItemView item(CheckInViews.SubmitView view, Long ticketId) {
        return view.items().stream()
                .filter(item -> ticketId.equals(item.ticketId()))
                .findFirst()
                .orElseThrow();
    }

    private static Schedule schedule(Long id, String status, LocalDateTime departTime) {
        Schedule schedule = new Schedule();
        schedule.setId(id);
        schedule.setRouteId(101L);
        schedule.setShipId(201L);
        schedule.setDepartTime(departTime);
        schedule.setArriveTime(departTime.plusHours(2));
        schedule.setPrice(new BigDecimal("100.00"));
        schedule.setTotalSeats(80);
        schedule.setStatus(status);
        return schedule;
    }

    private static Ticket ticket(Long id, Long orderId, Long scheduleId, String status) {
        Ticket ticket = new Ticket();
        ticket.setId(id);
        ticket.setOrderId(orderId);
        ticket.setScheduleId(scheduleId);
        ticket.setSeatId(1000L + id);
        ticket.setPassengerName("乘客" + id);
        ticket.setPrice(new BigDecimal("100.00"));
        ticket.setStatus(status);
        return ticket;
    }

    private static Orders order(Long id, Long scheduleId, String status) {
        Orders order = new Orders();
        order.setId(id);
        order.setScheduleId(scheduleId);
        order.setPassengerId(300L);
        order.setSellerId(400L);
        order.setTotalAmount(new BigDecimal("100.00"));
        order.setStatus(status);
        return order;
    }

    private static LoginUser loginUser(Long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        user.setPassword("x");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        return new LoginUser(user);
    }

    private static void assertValidation(org.junit.jupiter.api.function.Executable executable) {
        BizException error = assertThrows(BizException.class, executable);
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, error.getCode());
    }

    private static void assertNotFound(org.junit.jupiter.api.function.Executable executable) {
        BizException error = assertThrows(BizException.class, executable);
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        assertEquals(ErrorCodes.NOT_FOUND, error.getCode());
    }
}
