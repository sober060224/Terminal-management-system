package com.gdou.ferry.service;

import com.gdou.ferry.entity.CheckIn;
import com.gdou.ferry.entity.Orders;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ticket;
import com.gdou.ferry.repository.CheckInRepository;
import com.gdou.ferry.repository.OrdersRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.TicketRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:checkin-repository;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CheckInJpaRepositoryTest {

    @Autowired
    private CheckInRepository checkInRepository;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private TicketRepository ticketRepository;
    @Autowired
    private OrdersRepository ordersRepository;

    @Test
    void 检票记录按班次状态筛选并按时间与编号倒序分页() {
        Ticket firstScheduleTicket = ticket(10L, 1L, 101L, "甲乘客");
        Ticket secondScheduleTicket = ticket(11L, 1L, 102L, "乙乘客");
        Ticket otherScheduleTicket = ticket(12L, 2L, 201L, "丙乘客");

        CheckIn sameTimeOlder = checkIn(firstScheduleTicket.getId(), "失败", "已过期",
                LocalDateTime.of(2026, 12, 12, 12, 0));
        CheckIn sameTimeNewer = checkIn(secondScheduleTicket.getId(), "失败", "非本次班",
                LocalDateTime.of(2026, 12, 12, 12, 0));
        CheckIn latest = checkIn(firstScheduleTicket.getId(), "成功", null,
                LocalDateTime.of(2026, 12, 12, 12, 30));
        CheckIn earlier = checkIn(firstScheduleTicket.getId(), "成功", null,
                LocalDateTime.of(2026, 12, 12, 11, 0));
        CheckIn other = checkIn(otherScheduleTicket.getId(), "成功", null,
                LocalDateTime.of(2026, 12, 12, 13, 0));

        Page<CheckIn> firstPage = checkInRepository.findPage(
                1L, null, PageRequest.of(0, 2));
        assertEquals(4, firstPage.getTotalElements());
        assertEquals(2, firstPage.getTotalPages());
        assertEquals(2, firstPage.getContent().size());
        assertEquals(List.of(latest.getId(), sameTimeNewer.getId()),
                firstPage.getContent().stream().map(CheckIn::getId).toList());

        assertEquals(List.of(sameTimeNewer.getId(), sameTimeOlder.getId()),
                checkInRepository.findPage(1L, "失败", PageRequest.of(0, 10))
                        .getContent().stream().map(CheckIn::getId).toList());
        assertEquals(2, checkInRepository.findPage(1L, "成功", PageRequest.of(0, 10))
                .getTotalElements());
        assertEquals(List.of(other.getId()),
                checkInRepository.findPage(2L, null, PageRequest.of(0, 10))
                        .getContent().stream().map(CheckIn::getId).toList());
        assertEquals(List.of(earlier.getId(), latest.getId()).size(),
                checkInRepository.findPage(1L, "成功", PageRequest.of(0, 10))
                        .getContent().size());
    }

    @Test
    void 选班次查询使用半开日期区间并过滤状态和逻辑删除() {
        LocalDate day = LocalDate.of(2026, 12, 12);
        Schedule start = schedule(day.atStartOfDay(), "售票中", 0L);
        Schedule middle = schedule(day.atTime(12, 0), "售票中", 0L);
        Schedule end = schedule(day.atTime(23, 59, 59), "售票中", 0L);
        schedule(day.atTime(10, 0), "已完成", 0L);
        schedule(day.plusDays(1).atStartOfDay(), "售票中", 0L);
        schedule(day.atTime(9, 0), "售票中", 9L);

        List<Schedule> result = scheduleRepository.findForCheckIn(
                day.atStartOfDay(), day.plusDays(1).atStartOfDay(), "售票中");

        assertEquals(List.of(start.getId(), middle.getId(), end.getId()),
                result.stream().map(Schedule::getId).toList());
    }

    @Test
    void 条件更新票状态只有首次命中且非已支付返回零() {
        Ticket paid = ticket(20L, 1L, 301L, "甲乘客");
        Ticket cancelled = ticket(21L, 1L, 302L, "乙乘客");
        cancelled.setStatus("已取消");
        ticketRepository.saveAndFlush(cancelled);

        assertEquals(1, ticketRepository.markCheckedIn(paid.getId()));
        assertEquals(0, ticketRepository.markCheckedIn(paid.getId()));
        assertEquals(0, ticketRepository.markCheckedIn(cancelled.getId()));
        assertEquals("已检票", ticketRepository.findById(paid.getId()).orElseThrow().getStatus());
        assertEquals("已取消", ticketRepository.findById(cancelled.getId()).orElseThrow().getStatus());
    }

    @Test
    void 订单条件更新只命中已支付订单() {
        Orders paid = order(30L, 1L, "已支付");
        Orders cancelled = order(31L, 1L, "已取消");

        assertEquals(1, ordersRepository.markCheckedIn(paid.getId()));
        assertEquals(0, ordersRepository.markCheckedIn(paid.getId()));
        assertEquals(0, ordersRepository.markCheckedIn(cancelled.getId()));
        assertEquals("已检票", ordersRepository.findById(paid.getId()).orElseThrow().getStatus());
        assertEquals("已取消", ordersRepository.findById(cancelled.getId()).orElseThrow().getStatus());
    }

    private Schedule schedule(LocalDateTime departTime, String status, long deleted) {
        Schedule schedule = new Schedule();
        schedule.setRouteId(1L);
        schedule.setShipId(1L);
        schedule.setDepartTime(departTime);
        schedule.setArriveTime(departTime.plusHours(2));
        schedule.setPrice(new BigDecimal("100.00"));
        schedule.setTotalSeats(8);
        schedule.setStatus(status);
        schedule.setDeleted(deleted);
        return scheduleRepository.saveAndFlush(schedule);
    }

    private Ticket ticket(Long orderId, Long scheduleId, Long seatId, String passengerName) {
        Ticket ticket = new Ticket();
        ticket.setOrderId(orderId);
        ticket.setScheduleId(scheduleId);
        ticket.setSeatId(seatId);
        ticket.setPassengerName(passengerName);
        ticket.setIdCard("440100199001010015");
        ticket.setPhone("13800138000");
        ticket.setPrice(new BigDecimal("100.00"));
        ticket.setStatus("已支付");
        return ticketRepository.saveAndFlush(ticket);
    }

    private CheckIn checkIn(Long ticketId,
                            String status,
                            String failReason,
                            LocalDateTime checkTime) {
        CheckIn checkIn = new CheckIn();
        checkIn.setTicketId(ticketId);
        checkIn.setSellerId(99L);
        checkIn.setCheckTime(checkTime);
        checkIn.setStatus(status);
        checkIn.setFailReason(failReason);
        return checkInRepository.saveAndFlush(checkIn);
    }

    private Orders order(Long passengerId, Long scheduleId, String status) {
        Orders order = new Orders();
        order.setPassengerId(passengerId);
        order.setScheduleId(scheduleId);
        order.setSellerId(passengerId);
        order.setTotalAmount(new BigDecimal("100.00"));
        order.setStatus(status);
        return ordersRepository.saveAndFlush(order);
    }
}
