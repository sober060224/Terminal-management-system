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
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Seat;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.entity.Ticket;
import com.gdou.ferry.repository.CheckInRepository;
import com.gdou.ferry.repository.OrdersRepository;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import com.gdou.ferry.repository.TicketRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 检票乘船管理：选班次、预查、并发安全执行、记录分页与班次统计。
 *
 * <p>写事务遵循 ADR-0002 的锁顺序 schedule → orders → ticket → seat。
 * 锁前读取只用于定位关联 ID，所有业务判断都在取得行锁后重新读取并完成。
 */
@Service
public class CheckInService {

    private static final Set<String> SCHEDULE_STATUSES =
            Set.of("待发布", "售票中", "已发船", "已完成", "已取消");
    private static final Set<String> CHECK_IN_STATUSES = Set.of("成功", "失败");

    private static final String MODE_TICKET = "TICKET";
    private static final String MODE_ORDER = "ORDER";

    private final ScheduleRepository scheduleRepository;
    private final RouteRepository routeRepository;
    private final ShipRepository shipRepository;
    private final SeatRepository seatRepository;
    private final OrdersRepository ordersRepository;
    private final TicketRepository ticketRepository;
    private final CheckInRepository checkInRepository;
    private final ScheduleLock scheduleLock;
    private final UserDirectoryService userDirectoryService;
    private final Clock clock;
    private final EntityManager entityManager;

    public CheckInService(ScheduleRepository scheduleRepository,
                          RouteRepository routeRepository,
                          ShipRepository shipRepository,
                          SeatRepository seatRepository,
                          OrdersRepository ordersRepository,
                          TicketRepository ticketRepository,
                          CheckInRepository checkInRepository,
                          ScheduleLock scheduleLock,
                          UserDirectoryService userDirectoryService,
                          Clock clock,
                          EntityManager entityManager) {
        this.scheduleRepository = scheduleRepository;
        this.routeRepository = routeRepository;
        this.shipRepository = shipRepository;
        this.seatRepository = seatRepository;
        this.ordersRepository = ordersRepository;
        this.ticketRepository = ticketRepository;
        this.checkInRepository = checkInRepository;
        this.scheduleLock = scheduleLock;
        this.userDirectoryService = userDirectoryService;
        this.clock = clock;
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public List<ScheduleReference> listSchedules(LocalDate dateFrom, LocalDate dateTo, String status) {
        if (dateFrom != null && dateTo != null && dateFrom.isAfter(dateTo)) {
            throw validation("开始日期不能晚于结束日期");
        }
        String normalizedStatus = normalizeScheduleStatus(status);
        LocalDateTime fromTime = dateFrom == null ? null : dateFrom.atStartOfDay();
        LocalDateTime toExclusive = dateTo == null ? null : dateTo.plusDays(1).atStartOfDay();
        return toScheduleReferences(scheduleRepository.findForCheckIn(fromTime, toExclusive, normalizedStatus));
    }

    @Transactional(readOnly = true)
    public CheckInViews.PreviewView preview(Long scheduleId, Long ticketId, Long orderId) {
        validateTarget(scheduleId, ticketId, orderId);
        Schedule targetSchedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> notFound("班次不存在"));

        if (ticketId != null) {
            Ticket ticket = ticketRepository.findById(ticketId)
                    .orElseThrow(() -> notFound("船票不存在"));
            Orders order = ordersRepository.findById(ticket.getOrderId())
                    .orElseThrow(() -> notFound("订单不存在"));
            return buildPreview(MODE_TICKET, targetSchedule, order, List.of(ticket));
        }

        Orders order = ordersRepository.findById(orderId)
                .orElseThrow(() -> notFound("订单不存在"));
        List<Ticket> tickets = ticketRepository.findByOrderIdOrderByIdAsc(orderId);
        if (tickets.isEmpty()) {
            throw notFound("订单下无船票记录");
        }
        return buildPreview(MODE_ORDER, targetSchedule, order, tickets);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CheckInViews.SubmitView submit(CheckInForms.SubmitRequest form, LoginUser loginUser) {
        if (loginUser == null || loginUser.getId() == null) {
            throw new BizException("请先登录", HttpStatus.UNAUTHORIZED, ErrorCodes.NOT_LOGGED_IN);
        }
        Long scheduleId = form.scheduleId();
        Long ticketId = form.ticketId();
        Long orderId = form.orderId();
        validateTarget(scheduleId, ticketId, orderId);
        Long sellerId = loginUser.getId();

        if (!scheduleRepository.existsById(scheduleId)) {
            throw notFound("班次不存在");
        }

        Long resolvedOrderId;
        List<Ticket> ticketsBeforeLock;
        if (ticketId != null) {
            Ticket ticket = ticketRepository.findById(ticketId)
                    .orElseThrow(() -> notFound("船票不存在"));
            resolvedOrderId = ticket.getOrderId();
            ticketsBeforeLock = List.of(ticket);
        } else {
            if (!ordersRepository.existsById(orderId)) {
                throw notFound("订单不存在");
            }
            ticketsBeforeLock = ticketRepository.findByOrderIdOrderByIdAsc(orderId);
            if (ticketsBeforeLock.isEmpty()) {
                throw notFound("订单下无船票记录");
            }
            resolvedOrderId = orderId;
        }

        Set<Long> scheduleIdsToLock = new TreeSet<>();
        scheduleIdsToLock.add(scheduleId);
        Set<Long> checkedOtherSchedules = new HashSet<>();
        for (Ticket ticket : ticketsBeforeLock) {
            Long ticketScheduleId = ticket.getScheduleId();
            if (ticketScheduleId == null) {
                continue;
            }
            if (ticketScheduleId.equals(scheduleId)) {
                scheduleIdsToLock.add(ticketScheduleId);
            } else if (checkedOtherSchedules.add(ticketScheduleId)
                    && scheduleRepository.existsById(ticketScheduleId)) {
                scheduleIdsToLock.add(ticketScheduleId);
            }
        }

        // 清空锁前 ID 定位阶段写入的 Hibernate 一级缓存，配合 READ_COMMITTED 确保锁后全部重读最新已提交行
        entityManager.clear();
        Map<Long, Schedule> lockedSchedules =
                scheduleLock.lockAll(scheduleIdsToLock.toArray(Long[]::new));
        Schedule targetSchedule = lockedSchedules.get(scheduleId);
        if (targetSchedule == null) {
            throw notFound("班次不存在");
        }

        Orders lockedOrder = ordersRepository.findByIdForUpdate(resolvedOrderId)
                .orElseThrow(() -> notFound("订单不存在"));

        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        ScheduleReference scheduleReference = toScheduleReference(targetSchedule);
        String orderStatus = lockedOrder.getStatus();

        List<Ticket> currentTickets = ticketId != null
                ? ticketRepository.findById(ticketId).map(List::of).orElseThrow(() -> notFound("船票不存在"))
                : ticketRepository.findByOrderIdOrderByIdAsc(resolvedOrderId);
        if (currentTickets.isEmpty()) {
            throw notFound("订单下无船票记录");
        }

        List<TicketSnapshot> snapshots = currentTickets.stream()
                .map(TicketSnapshot::from)
                .toList();
        Map<Long, String> seatNos = loadSeatNos(snapshots.stream()
                .map(TicketSnapshot::seatId)
                .toList());
        List<EvaluatedTicket> evaluated = snapshots.stream()
                .map(snapshot -> new EvaluatedTicket(
                        snapshot,
                        evaluateFailureReason(snapshot.status(), snapshot.scheduleId(), targetSchedule, now)))
                .toList();

        if (evaluated.stream().anyMatch(item -> "班次未开售".equals(item.failReason()))) {
            throw new BizException("该班次尚未发布，暂不可检票",
                    HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (evaluated.stream().anyMatch(item -> "班次已取消".equals(item.failReason()))) {
            throw new BizException("该班次已取消，不可检票",
                    HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }

        boolean hasCheckable = evaluated.stream().anyMatch(item -> item.failReason() == null);
        List<CheckInViews.SubmitItemView> items = new ArrayList<>();
        int successCount = 0;
        int failedCount = 0;
        int skippedCount = 0;

        if (hasCheckable) {
            for (EvaluatedTicket item : evaluated) {
                TicketSnapshot snapshot = item.snapshot();
                String seatNo = seatNos.get(snapshot.seatId());
                if (item.failReason() == null) {
                    ProcessedTicket processed = markTicketOrRecordFailure(
                            snapshot, seatNo, targetSchedule, now, sellerId);
                    items.add(processed.view());
                    if (processed.success()) {
                        successCount++;
                    } else {
                        failedCount++;
                    }
                } else {
                    skippedCount++;
                    items.add(new CheckInViews.SubmitItemView(
                            null,
                            snapshot.id(),
                            snapshot.orderId(),
                            snapshot.scheduleId(),
                            seatNo,
                            snapshot.passengerName(),
                            snapshot.status(),
                            "SKIPPED",
                            item.failReason(),
                            null));
                }
            }
        } else {
            for (EvaluatedTicket item : evaluated) {
                TicketSnapshot snapshot = item.snapshot();
                CheckInViews.SubmitItemView failure = storeFailure(
                        snapshot,
                        seatNos.get(snapshot.seatId()),
                        snapshot.status(),
                        item.failReason(),
                        now,
                        sellerId);
                items.add(failure);
                failedCount++;
            }
        }

        if (successCount > 0) {
            long remainingPaid = ticketRepository.countByOrderIdAndStatusIn(
                    resolvedOrderId, List.of("已支付"));
            long checkedCount = ticketRepository.countByOrderIdAndStatusIn(
                    resolvedOrderId, List.of("已检票", "已完成"));
            if (remainingPaid == 0 && checkedCount > 0) {
                ordersRepository.markCheckedIn(resolvedOrderId);
                orderStatus = ordersRepository.findById(resolvedOrderId)
                        .map(Orders::getStatus)
                        .orElse(orderStatus);
            }
        }

        UserReference seller = userDirectoryService.findById(sellerId).orElse(null);
        return new CheckInViews.SubmitView(
                modeOf(ticketId),
                scheduleReference,
                resolvedOrderId,
                orderStatus,
                successCount,
                failedCount,
                skippedCount,
                seller,
                List.copyOf(items));
    }

    @Transactional(readOnly = true)
    public PageView<CheckInViews.RecordView> listRecords(Long scheduleId, String status, PageQuery pageQuery) {
        if (scheduleId == null || scheduleId <= 0) {
            throw validation("班次 ID 必须为正整数");
        }
        String normalizedStatus = normalizeCheckInStatus(status);
        if (!scheduleRepository.existsById(scheduleId)) {
            throw notFound("班次不存在");
        }

        Page<CheckIn> page = checkInRepository.findPage(
                scheduleId, normalizedStatus, pageQuery.pageable(Sort.unsorted()));
        Set<Long> ticketIds = page.getContent().stream()
                .map(CheckIn::getTicketId)
                .collect(Collectors.toSet());
        Map<Long, Ticket> tickets = ticketRepository.findAllById(ticketIds).stream()
                .collect(Collectors.toMap(Ticket::getId, ticket -> ticket));
        Map<Long, String> seatNos = loadSeatNos(tickets.values().stream()
                .map(Ticket::getSeatId)
                .toList());
        Map<Long, UserReference> users = loadUsers(page.getContent().stream()
                .map(CheckIn::getSellerId)
                .toList());

        List<CheckInViews.RecordView> records = page.getContent().stream()
                .map(checkIn -> {
                    Ticket ticket = tickets.get(checkIn.getTicketId());
                    return new CheckInViews.RecordView(
                            checkIn.getId(),
                            checkIn.getTicketId(),
                            ticket == null ? null : ticket.getOrderId(),
                            ticket == null ? null : ticket.getScheduleId(),
                            ticket == null ? null : seatNos.get(ticket.getSeatId()),
                            ticket == null ? null : ticket.getPassengerName(),
                            checkIn.getStatus(),
                            checkIn.getFailReason(),
                            checkIn.getCheckTime(),
                            users.get(checkIn.getSellerId()));
                })
                .toList();

        return new PageView<>(
                page.getTotalElements(),
                page.getNumber() + 1,
                page.getSize(),
                records);
    }

    @Transactional(readOnly = true)
    public CheckInViews.SummaryView summary(Long scheduleId) {
        if (scheduleId == null || scheduleId <= 0) {
            throw validation("班次 ID 必须为正整数");
        }
        Schedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> notFound("班次不存在"));
        long checkedInCount = ticketRepository.countByScheduleIdAndStatusIn(
                scheduleId, List.of("已检票", "已完成"));
        long uncheckedCount = ticketRepository.countByScheduleIdAndStatusIn(
                scheduleId, List.of("已支付"));
        return new CheckInViews.SummaryView(
                toScheduleReference(schedule),
                checkedInCount + uncheckedCount,
                checkedInCount,
                uncheckedCount);
    }

    /**
     * 核验失败原因的唯一判定入口。返回 null 表示可检票。
     */
    String evaluateFailureReason(String ticketStatus,
                                 Long ticketScheduleId,
                                 Schedule targetSchedule,
                                 LocalDateTime now) {
        if ("已退票".equals(ticketStatus)) {
            return "已退票";
        }
        if ("待支付".equals(ticketStatus) || "已取消".equals(ticketStatus)) {
            return "未支付";
        }
        if ("已检票".equals(ticketStatus) || "已完成".equals(ticketStatus)) {
            return "已检票";
        }
        if (!Objects.equals(ticketScheduleId, targetSchedule.getId())) {
            return "非本次班";
        }
        if ("待发布".equals(targetSchedule.getStatus())) {
            return "班次未开售";
        }
        if ("已取消".equals(targetSchedule.getStatus())) {
            return "班次已取消";
        }
        if ("已发船".equals(targetSchedule.getStatus())
                || "已完成".equals(targetSchedule.getStatus())
                || !targetSchedule.getDepartTime().isAfter(now)) {
            return "已过期";
        }
        if ("已支付".equals(ticketStatus)) {
            return null;
        }
        return "票状态异常";
    }

    private CheckInViews.PreviewView buildPreview(String mode,
                                                  Schedule targetSchedule,
                                                  Orders order,
                                                  List<Ticket> tickets) {
        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        Map<Long, String> seatNos = loadSeatNos(tickets.stream().map(Ticket::getSeatId).toList());
        List<CheckInViews.PreviewItemView> items = tickets.stream()
                .map(ticket -> {
                    String failReason = evaluateFailureReason(
                            ticket.getStatus(), ticket.getScheduleId(), targetSchedule, now);
                    return new CheckInViews.PreviewItemView(
                            ticket.getId(),
                            ticket.getOrderId(),
                            ticket.getScheduleId(),
                            seatNos.get(ticket.getSeatId()),
                            ticket.getPassengerName(),
                            ticket.getStatus(),
                            failReason == null,
                            failReason);
                })
                .toList();
        int checkableCount = (int) items.stream().filter(CheckInViews.PreviewItemView::checkable).count();
        return new CheckInViews.PreviewView(
                mode,
                toScheduleReference(targetSchedule),
                order.getId(),
                order.getStatus(),
                items.size(),
                checkableCount,
                items.size() - checkableCount,
                items);
    }

    private ProcessedTicket markTicketOrRecordFailure(TicketSnapshot snapshot,
                                                      String seatNo,
                                                      Schedule targetSchedule,
                                                      LocalDateTime now,
                                                      Long sellerId) {
        int updated = ticketRepository.markCheckedIn(snapshot.id());
        if (updated == 1) {
            CheckIn record = new CheckIn();
            record.setTicketId(snapshot.id());
            record.setSellerId(sellerId);
            record.setCheckTime(now);
            record.setStatus("成功");
            record.setFailReason(null);
            try {
                record = checkInRepository.saveAndFlush(record);
            } catch (DataAccessException | PersistenceException ex) {
                if (hasSqlState(ex, "45000")) {
                    throw new BizException("该票已成功检票，不能重复检票",
                            HttpStatus.CONFLICT, ex, ErrorCodes.CONFLICT);
                }
                throw ex;
            }
            return new ProcessedTicket(
                    new CheckInViews.SubmitItemView(
                            record.getId(),
                            snapshot.id(),
                            snapshot.orderId(),
                            snapshot.scheduleId(),
                            seatNo,
                            snapshot.passengerName(),
                            "已检票",
                            "SUCCESS",
                            null,
                            now),
                    true);
        }

        Ticket latest = ticketRepository.findById(snapshot.id()).orElse(null);
        String latestStatus = latest == null ? snapshot.status() : latest.getStatus();
        String latestReason = latest == null
                ? "已检票"
                : evaluateFailureReason(latest.getStatus(), latest.getScheduleId(), targetSchedule, now);
        if (latestReason == null) {
            latestReason = "已检票";
        }
        CheckInViews.SubmitItemView failure = storeFailure(
                snapshot, seatNo, latestStatus, latestReason, now, sellerId);
        return new ProcessedTicket(failure, false);
    }

    private CheckInViews.SubmitItemView storeFailure(TicketSnapshot snapshot,
                                                      String seatNo,
                                                      String ticketStatus,
                                                      String failReason,
                                                      LocalDateTime now,
                                                      Long sellerId) {
        CheckIn record = new CheckIn();
        record.setTicketId(snapshot.id());
        record.setSellerId(sellerId);
        record.setCheckTime(now);
        record.setStatus("失败");
        record.setFailReason(failReason);
        record = checkInRepository.saveAndFlush(record);
        return new CheckInViews.SubmitItemView(
                record.getId(),
                snapshot.id(),
                snapshot.orderId(),
                snapshot.scheduleId(),
                seatNo,
                snapshot.passengerName(),
                ticketStatus,
                "FAILED",
                failReason,
                now);
    }

    private List<ScheduleReference> toScheduleReferences(List<Schedule> schedules) {
        if (schedules == null || schedules.isEmpty()) {
            return List.of();
        }
        Set<Long> routeIds = schedules.stream()
                .map(Schedule::getRouteId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<Long> shipIds = schedules.stream()
                .map(Schedule::getShipId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> routeNames = routeRepository.findAllById(routeIds).stream()
                .collect(Collectors.toMap(Route::getId, Route::getRouteName));
        Map<Long, String> shipNames = shipRepository.findAllById(shipIds).stream()
                .collect(Collectors.toMap(Ship::getId, Ship::getShipName));
        return schedules.stream()
                .map(schedule -> ScheduleReference.from(
                        schedule,
                        routeNames.get(schedule.getRouteId()),
                        shipNames.get(schedule.getShipId())))
                .toList();
    }

    private ScheduleReference toScheduleReference(Schedule schedule) {
        return toScheduleReferences(List.of(schedule)).getFirst();
    }

    private Map<Long, String> loadSeatNos(Collection<Long> seatIds) {
        Set<Long> ids = seatIds == null ? Set.of() : seatIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        return seatRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Seat::getId, Seat::getSeatNo));
    }

    private Map<Long, UserReference> loadUsers(Collection<Long> userIds) {
        Set<Long> ids = userIds == null ? Set.of() : userIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userDirectoryService.findAllByIds(ids).stream()
                .collect(Collectors.toMap(UserReference::id, user -> user));
    }

    private void validateTarget(Long scheduleId, Long ticketId, Long orderId) {
        if (scheduleId == null || scheduleId <= 0) {
            throw validation("班次 ID 必须为正整数");
        }
        if ((ticketId == null) == (orderId == null)) {
            throw validation("ticketId 与 orderId 必须二选一");
        }
        if ((ticketId != null && ticketId <= 0) || (orderId != null && orderId <= 0)) {
            throw validation("票号或订单号必须为正整数");
        }
    }

    private String normalizeScheduleStatus(String status) {
        String normalized = normalizeBlank(status);
        if (normalized != null && !SCHEDULE_STATUSES.contains(normalized)) {
            throw validation("班次状态不合法");
        }
        return normalized;
    }

    private String normalizeCheckInStatus(String status) {
        String normalized = normalizeBlank(status);
        if (normalized != null && !CHECK_IN_STATUSES.contains(normalized)) {
            throw validation("检票状态仅支持 成功 或 失败");
        }
        return normalized;
    }

    private static String normalizeBlank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static String modeOf(Long ticketId) {
        return ticketId != null ? MODE_TICKET : MODE_ORDER;
    }

    private static boolean hasSqlState(Throwable throwable, String sqlState) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 20; depth++) {
            if (current instanceof SQLException sqlException
                    && sqlState.equals(sqlException.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static BizException validation(String message) {
        return new BizException(message, HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
    }

    private static BizException notFound(String message) {
        return new BizException(message, HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND);
    }

    private record TicketSnapshot(
            Long id,
            Long orderId,
            Long scheduleId,
            Long seatId,
            String passengerName,
            String status) {

        private static TicketSnapshot from(Ticket ticket) {
            return new TicketSnapshot(
                    ticket.getId(),
                    ticket.getOrderId(),
                    ticket.getScheduleId(),
                    ticket.getSeatId(),
                    ticket.getPassengerName(),
                    ticket.getStatus());
        }
    }

    private record EvaluatedTicket(TicketSnapshot snapshot, String failReason) {
    }

    private record ProcessedTicket(CheckInViews.SubmitItemView view, boolean success) {
    }
}
