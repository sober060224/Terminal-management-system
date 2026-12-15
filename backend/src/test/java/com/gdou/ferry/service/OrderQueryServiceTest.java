package com.gdou.ferry.service;

import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.entity.Orders;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.entity.Ticket;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.dto.OrderRowView;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.repository.OrdersRepository;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import com.gdou.ferry.repository.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderQueryServiceTest {

    @Mock
    private OrdersRepository ordersRepository;
    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private SeatRepository seatRepository;
    @Mock
    private RouteRepository routeRepository;
    @Mock
    private ShipRepository shipRepository;

    private OrderQueryService service;

    private Page<Orders> pageOf(Orders... orders) {
        return new PageImpl<>(List.of(orders), Pageable.ofSize(10), orders.length);
    }

    @BeforeEach
    void setUp() {
        service = new OrderQueryService(ordersRepository, ticketRepository, scheduleRepository,
                seatRepository, routeRepository, shipRepository);
    }

    @Test
    void 我的订单带上航线且班次一次取回() {
        Orders order = order(1L, 2L, 99L);
        Schedule schedule = new Schedule();
        schedule.setId(2L);
        schedule.setRouteId(7L);

        Ticket ticket = new Ticket();
        ticket.setId(10L);
        ticket.setOrderId(1L);
        ticket.setScheduleId(2L);
        ticket.setPrice(new BigDecimal("100.00"));
        LocalDateTime depart = LocalDateTime.of(2026, 11, 21, 18, 0);
        schedule.setDepartTime(depart);

        when(ordersRepository.searchMine(eq(99L), isNull(), any(Pageable.class))).thenReturn(pageOf(order));
        when(ticketRepository.findByOrderIdInOrderByIdAsc(List.of(1L))).thenReturn(List.of(ticket));
        when(scheduleRepository.findAllById(List.of(2L))).thenReturn(List.of(schedule));

        var page = service.myOrders(99L, null, new PageQuery(1, 10));
        List<OrderRowView> views = page.items();

        assertEquals(7L, views.get(0).routeId());
        assertEquals(1, views.get(0).tickets().size());
        assertEquals(new BigDecimal("100.00"), views.get(0).tickets().get(0).price());
        // 列表接口也要带票级发船时间：前端靠它隐藏已发船的退改签按钮
        assertEquals(depart, views.get(0).tickets().get(0).departTime());
        assertEquals(1L, page.total());
        verify(scheduleRepository).findAllById(List.of(2L));
    }

    @Test
    void 售票员只看自己经手的订单() {
        when(ordersRepository.searchForSeller(eq(5L), isNull(), isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class))).thenReturn(pageOf());

        assertTrue(service.orderBook(user(5L, Role.SELLER), null, null, null, null, null, null, null,
                new PageQuery(1, 10)).items().isEmpty());

        verify(ordersRepository).searchForSeller(eq(5L), isNull(), isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class));
        verify(ordersRepository, never()).findAll();
    }

    @Test
    void 详情按每张票各自的班次返回发船时间() {
        Orders order = order(1L, 2L, 99L);
        Schedule origin = schedule(2L, 7L, LocalDateTime.of(2026, 11, 21, 18, 0));
        origin.setShipId(5L);
        Schedule target = schedule(3L, 7L, LocalDateTime.of(2026, 11, 21, 15, 0));

        Ticket oldTicket = ticket(10L, 1L, 2L);
        Ticket newTicket = ticket(11L, 1L, 3L);

        when(ordersRepository.findById(1L)).thenReturn(Optional.of(order));
        when(ticketRepository.findByOrderIdOrderByIdAsc(1L)).thenReturn(List.of(oldTicket, newTicket));
        when(seatRepository.findAllById(List.of(11L, 12L))).thenReturn(List.of());
        when(scheduleRepository.findById(2L)).thenReturn(Optional.of(origin));
        when(scheduleRepository.findAllById(List.of(2L, 3L))).thenReturn(List.of(origin, target));
        when(routeRepository.findById(7L)).thenReturn(Optional.empty());
        when(shipRepository.findById(5L)).thenReturn(Optional.empty());

        var detail = service.detail(1L, user(99L, Role.PASSENGER));

        // 改签后的票显示的是新班次时间，不能跟着订单原始班次走
        assertEquals(origin.getDepartTime(), detail.tickets().get(0).departTime());
        assertEquals(target.getDepartTime(), detail.tickets().get(1).departTime());
    }

    @Test
    void 详情按每张票各自的班次返回航线与船舶() {
        Orders order = order(1L, 2L, 99L);
        Schedule origin = schedule(2L, 7L, LocalDateTime.of(2026, 11, 21, 18, 0));
        origin.setShipId(5L);
        Schedule target = schedule(3L, 7L, LocalDateTime.of(2026, 11, 22, 15, 0));
        target.setShipId(8L);

        Route route = new Route();
        route.setId(7L);
        route.setRouteName("广州-香港");
        Ship oldShip = new Ship();
        oldShip.setId(5L);
        oldShip.setShipName("粤港01");
        Ship newShip = new Ship();
        newShip.setId(8L);
        newShip.setShipName("粤港02");

        when(ordersRepository.findById(1L)).thenReturn(Optional.of(order));
        when(ticketRepository.findByOrderIdOrderByIdAsc(1L)).thenReturn(List.of(ticket(10L, 1L, 2L), ticket(11L, 1L, 3L)));
        when(seatRepository.findAllById(List.of(11L, 12L))).thenReturn(List.of());
        when(scheduleRepository.findById(2L)).thenReturn(Optional.of(origin));
        when(scheduleRepository.findAllById(List.of(2L, 3L))).thenReturn(List.of(origin, target));
        when(routeRepository.findById(7L)).thenReturn(Optional.of(route));
        when(routeRepository.findAllById(List.of(7L))).thenReturn(List.of(route));
        when(shipRepository.findById(5L)).thenReturn(Optional.of(oldShip));
        when(shipRepository.findAllById(List.of(5L, 8L))).thenReturn(List.of(oldShip, newShip));

        var detail = service.detail(1L, user(99L, Role.PASSENGER));

        // 改签到同航线另一条船：票上必须是新船，不能跟着订单原始班次显示旧船
        assertEquals("粤港01", detail.tickets().get(0).shipName());
        assertEquals("粤港02", detail.tickets().get(1).shipName());
        assertEquals("广州-香港", detail.tickets().get(1).routeName());
        assertEquals(target.getDepartTime(), detail.tickets().get(1).departTime());
    }

    @Test
    void 班次筛选把条件交给SQL而不是整表捞回来() {
        when(ordersRepository.searchForSeller(eq(5L), isNull(), isNull(), isNull(), eq(3L), isNull(),
                any(Pageable.class))).thenReturn(pageOf());

        service.orderBook(user(5L, Role.SELLER), null, null, 3L, null, null, null, null, new PageQuery(1, 10));

        // 订单原始班次是 2、有一张票改到 3 也要命中，靠的是 searchForSeller 里那条 exists(t.scheduleId=:scheduleId)
        verify(ordersRepository).searchForSeller(eq(5L), isNull(), isNull(), isNull(), eq(3L), isNull(),
                any(Pageable.class));
    }

    @Test
    void 列表里改签后的票带的是新班次发船时间() {
        Orders order = order(1L, 2L, 99L);
        Schedule origin = schedule(2L, 7L, LocalDateTime.of(2026, 11, 21, 18, 0));
        Schedule target = schedule(3L, 7L, LocalDateTime.of(2026, 11, 22, 15, 0));

        Ticket oldTicket = ticket(10L, 1L, 2L);
        Ticket newTicket = ticket(11L, 1L, 3L);

        when(ordersRepository.searchMine(eq(99L), isNull(), any(Pageable.class))).thenReturn(pageOf(order));
        when(ticketRepository.findByOrderIdInOrderByIdAsc(List.of(1L))).thenReturn(List.of(oldTicket, newTicket));
        when(seatRepository.findAllById(List.of(11L, 12L))).thenReturn(List.of());
        when(scheduleRepository.findAllById(List.of(2L, 3L))).thenReturn(List.of(origin, target));

        List<OrderRowView> views = service.myOrders(99L, null, new PageQuery(1, 10)).items();

        assertEquals(origin.getDepartTime(), views.get(0).tickets().get(0).departTime());
        assertEquals(target.getDepartTime(), views.get(0).tickets().get(1).departTime());
    }

    @Test
    void 售票员按订单号能查到别人经手的订单() {
        Orders order = order(1L, 2L, 99L);
        when(ordersRepository.findById(1L)).thenReturn(Optional.of(order));
        when(ticketRepository.findByOrderIdInOrderByIdAsc(List.of(1L))).thenReturn(List.of(ticket(10L, 1L, 2L)));
        when(scheduleRepository.findAllById(List.of(2L))).thenReturn(List.of());
        when(seatRepository.findAllById(List.of(11L))).thenReturn(List.of());

        var views = service.orderBook(user(5L, Role.SELLER), null, null, null, null, null, 1L, null,
                new PageQuery(1, 10)).items();

        // 窗口代退要能打开乘客线上自购的单：不能只在自己经手的范围里找
        assertEquals(1, views.size());
        verify(ordersRepository, never()).searchForSeller(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 售票员按身份证能查到别人经手的订单() {
        Orders order = order(1L, 2L, 99L);
        when(ordersRepository.findByTicketIdCard("110101199003071234")).thenReturn(List.of(order));
        when(ticketRepository.findByOrderIdInOrderByIdAsc(List.of(1L))).thenReturn(List.of(ticket(10L, 1L, 2L)));
        when(scheduleRepository.findAllById(List.of(2L))).thenReturn(List.of());
        when(seatRepository.findAllById(List.of(11L))).thenReturn(List.of());

        var views = service.orderBook(user(5L, Role.SELLER), null, null, null, null, null, null,
                "110101199003071234", new PageQuery(1, 10)).items();

        assertEquals(1, views.size());
        verify(ordersRepository, never()).searchForSeller(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 订单号与身份证同时给时按AND过滤() {
        Orders order = order(1L, 2L, 99L);
        Ticket other = ticket(10L, 1L, 2L);
        other.setIdCard("110101199003071234");
        when(ordersRepository.findById(1L)).thenReturn(Optional.of(order));
        when(ticketRepository.findByOrderIdInOrderByIdAsc(List.of(1L))).thenReturn(List.of(other));
        when(scheduleRepository.findAllById(List.of(2L))).thenReturn(List.of());
        when(seatRepository.findAllById(List.of(11L))).thenReturn(List.of());

        // 订单号命中但身份证不是单里任何一位乘客 → 空
        var miss = service.orderBook(user(5L, Role.SELLER), null, null, null, null, null, 1L,
                "440100199001286708", new PageQuery(1, 10)).items();
        assertEquals(0, miss.size());

        // 两个都对上 → 命中
        var hit = service.orderBook(user(5L, Role.SELLER), null, null, null, null, null, 1L,
                "110101199003071234", new PageQuery(1, 10)).items();
        assertEquals(1, hit.size());
    }

    @Test
    void 订单列表补齐航线起止港与船舶展示字段() {
        Orders order = order(1L, 2L, 99L);
        Schedule schedule = schedule(2L, 7L, LocalDateTime.of(2026, 11, 21, 18, 0));
        schedule.setShipId(3L);
        Route route = new Route();
        route.setId(7L);
        route.setRouteName("广州-香港");
        route.setStartPort("广州港");
        route.setEndPort("香港港");
        Ship ship = new Ship();
        ship.setId(3L);
        ship.setShipName("粤港01");

        when(ordersRepository.searchMine(eq(99L), isNull(), any(Pageable.class))).thenReturn(pageOf(order));
        when(ticketRepository.findByOrderIdInOrderByIdAsc(List.of(1L))).thenReturn(List.of(ticket(10L, 1L, 2L)));
        when(scheduleRepository.findAllById(List.of(2L))).thenReturn(List.of(schedule));
        when(seatRepository.findAllById(List.of(11L))).thenReturn(List.of());
        when(routeRepository.findAllById(List.of(7L))).thenReturn(List.of(route));
        when(shipRepository.findAllById(List.of(3L))).thenReturn(List.of(ship));

        List<OrderRowView> views = service.myOrders(99L, null, new PageQuery(1, 10)).items();
        assertEquals(1, views.size());
        assertEquals("广州-香港", views.get(0).routeName());
        assertEquals("广州港", views.get(0).startPort());
        assertEquals("香港港", views.get(0).endPort());
        assertEquals("粤港01", views.get(0).shipName());
    }

    @Test
    void 分页排序带id第二排序键防止同秒订单跨页错乱() {
        when(ordersRepository.searchMine(eq(99L), isNull(), any(Pageable.class))).thenReturn(pageOf());

        service.myOrders(99L, null, new PageQuery(2, 10));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(ordersRepository).searchMine(eq(99L), isNull(), captor.capture());
        // createTime 只到秒，同秒多单必须靠 id 决出稳定次序
        assertEquals(List.of("createTime: DESC", "id: DESC"),
                captor.getValue().getSort().stream().map(o -> o.getProperty() + ": " + o.getDirection()).toList());
    }

    private Schedule schedule(Long id, Long routeId, LocalDateTime departTime) {
        Schedule schedule = new Schedule();
        schedule.setId(id);
        schedule.setRouteId(routeId);
        schedule.setDepartTime(departTime);
        schedule.setStatus("售票中");
        return schedule;
    }

    private Ticket ticket(Long id, Long orderId, Long scheduleId) {
        Ticket ticket = new Ticket();
        ticket.setId(id);
        ticket.setOrderId(orderId);
        ticket.setScheduleId(scheduleId);
        ticket.setSeatId(id + 1);
        ticket.setPrice(new BigDecimal("100.00"));
        ticket.setStatus("已支付");
        return ticket;
    }

    private Orders order(Long id, Long scheduleId, Long passengerId) {
        Orders order = new Orders();
        order.setId(id);
        order.setScheduleId(scheduleId);
        order.setPassengerId(passengerId);
        order.setTotalAmount(new BigDecimal("100.00"));
        return order;
    }

    private LoginUser user(Long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        user.setPassword("x");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        return new LoginUser(user);
    }
}
