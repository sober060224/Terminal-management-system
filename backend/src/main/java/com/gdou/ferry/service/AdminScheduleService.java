package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.PageQuery;
import com.gdou.ferry.dto.AdminForms;
import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.entity.Orders;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Seat;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.entity.Ticket;
import com.gdou.ferry.repository.OrdersRepository;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import com.gdou.ferry.repository.TicketRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 模块二·功能3：班次管理。
 *
 * <p>覆盖需求 2.2 功能3（列表 / 新增 / 批量生成 / 编辑 / 取消 / 详情）、
 * 2.3 业务规则（同船时段不冲突、发船后不可改、取消触发全额退票）、
 * 2.4 状态流转（待发布 → 售票中 → 已发船 → 已完成，售票中 → 已取消）。
 *
 * <p>并发与锁：全局锁顺序 <b>route → ship → schedule → orders → ticket → seat</b>。
 * 区间重叠判定与配置读取都在 ship / route 行锁内完成，所以两个管理员同时排同一艘船
 * 也无法排出重叠班次（PR #8 审阅 P2-2 / P2-3，见 {@link ConfigLock}）。
 * 数据库唯一键只能拦「同船同刻」，区间不重叠只能靠应用层（docs/archive/PLAN.md §6）。
 */
@Service
public class AdminScheduleService {

    /** 班次状态全集（api.md §8.4.1）。 */
    static final List<String> ALL_STATUSES = List.of("待发布", "售票中", "已发船", "已完成", "已取消");

    /** 可被取消的班次状态：已发船之后不能取消。 */
    static final List<String> CANCELLABLE_STATUSES = List.of("待发布", "售票中");

    /**
     * 取消班次时可退票的票状态。
     *
     * <p>比普通退票宽一档：普通退票只认「已支付」，但取消班次是运营方原因，
     * 提前检票（07:40 检票、08:00 开船）与「发船前可取消」在时间上重叠，
     * 只退「已支付」会漏掉已检票的票（PR #11 审阅 P1-1）。
     */
    static final List<String> REFUNDABLE_STATUSES = List.of("已支付", "已检票");

    /** 可被删除的班次状态：已发船之后、以及正在售票的班次都不允许直接删除。 */
    static final List<String> DELETABLE_STATUSES = List.of("待发布", "已取消");

    /** 取消班次时写进 ticket.refund_reason 的原因（不进普通退票原因白名单）。 */
    static final String CANCEL_REFUND_REASON = "班次取消";

    /** 批量生成的最大天数跨度（含首尾），防止一次刷爆库。 */
    static final int MAX_BATCH_DAYS = 62;

    private final ScheduleRepository scheduleRepository;
    private final RouteRepository routeRepository;
    private final ShipRepository shipRepository;
    private final SeatRepository seatRepository;
    private final TicketRepository ticketRepository;
    private final OrdersRepository ordersRepository;
    private final ScheduleLock scheduleLock;
    private final ConfigLock configLock;
    private final SeatGenerator seatGenerator;
    private final ScheduleViewAssembler viewAssembler;
    private final OrderService orderService;
    private final Clock clock;

    public AdminScheduleService(ScheduleRepository scheduleRepository,
                                RouteRepository routeRepository,
                                ShipRepository shipRepository,
                                SeatRepository seatRepository,
                                TicketRepository ticketRepository,
                                OrdersRepository ordersRepository,
                                ScheduleLock scheduleLock,
                                ConfigLock configLock,
                                SeatGenerator seatGenerator,
                                ScheduleViewAssembler viewAssembler,
                                OrderService orderService,
                                Clock clock) {
        this.scheduleRepository = scheduleRepository;
        this.routeRepository = routeRepository;
        this.shipRepository = shipRepository;
        this.seatRepository = seatRepository;
        this.ticketRepository = ticketRepository;
        this.ordersRepository = ordersRepository;
        this.scheduleLock = scheduleLock;
        this.configLock = configLock;
        this.seatGenerator = seatGenerator;
        this.viewAssembler = viewAssembler;
        this.orderService = orderService;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 查询

    @Transactional(readOnly = true)
    public PageView<AdminViews.AdminScheduleRowView> search(Long routeId, Long shipId,
                                                            LocalDate dateFrom, LocalDate dateTo,
                                                            String status, Integer page, Integer size) {
        Page<Schedule> result = scheduleRepository.search(
                routeId, shipId, blankToNull(status),
                dateFrom == null ? null : dateFrom.atStartOfDay(),
                dateTo == null ? null : dateTo.atTime(LocalTime.MAX),
                PageQuery.toPageable(page, size, Sort.by(Sort.Direction.ASC, "departTime")));
        // 分页头沿用归一化后的值（PageQuery 已把非法 page/size 拉回边界，PR #8 审阅 P2-6）
        return new PageView<>(result.getTotalElements(), result.getNumber() + 1, result.getSize(),
                viewAssembler.toRows(result.getContent()));
    }

    @Transactional(readOnly = true)
    public AdminViews.AdminScheduleDetailView detail(Long id) {
        Schedule schedule = load(id);
        return new AdminViews.AdminScheduleDetailView(
                viewAssembler.toRow(schedule),
                viewAssembler.seatStates(id));
    }

    // ------------------------------------------------------------------ 新增

    /**
     * 新增班次：到达时间由航线航程算出，座位数取自船舶。
     *
     * <p>座位由数据库触发器 {@code trg_schedule_generate_seats} 在同一事务里生成，
     * Java 侧不重复生成（两条生成路径必须只有一条）。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminViews.AdminScheduleRowView create(AdminForms.ScheduleForm form) {
        // 锁顺序 route → ship：与「改航程时长 / 改座位数」串行，也与同船的区间重叠判定串行
        Route route = configLock.lockRoute(form.routeId());
        checkRouteUsable(route);
        Ship ship = configLock.lockShip(form.shipId());
        LocalDateTime depart = form.departTime();
        LocalDateTime arrive = arriveTime(depart, route.getDurationMin());
        checkShipUsable(ship);
        if (!depart.isAfter(LocalDateTime.now(clock))) {
            throw new BizException("发船时间不能早于当前时间", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        checkNoOverlap(ship.getId(), depart, arrive, 0L);

        Schedule schedule = new Schedule();
        schedule.setRouteId(route.getId());
        schedule.setShipId(ship.getId());
        schedule.setDepartTime(depart);
        schedule.setArriveTime(arrive);
        schedule.setPrice(form.price());
        schedule.setTotalSeats(ship.getTotalSeats());
        schedule.setStatus("待发布");
        schedule = scheduleRepository.save(schedule);
        return viewAssembler.toRow(schedule);
    }

    /**
     * 批量生成班次：逐日生成，冲突的日期跳过并回报原因。
     *
     * <p>不走存储过程 {@code sp_generate_schedules}：那个过程用 INSERT IGNORE，
     * 只能跳过「同船同刻」，表达不了区间重叠，也回报不了跳过原因（口径见 deviations.md）。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminViews.BatchResultView batchGenerate(AdminForms.BatchScheduleForm form) {
        if (form.dateFrom().isAfter(form.dateTo())) {
            throw new BizException("日期范围不合法", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
        long days = form.dateTo().toEpochDay() - form.dateFrom().toEpochDay() + 1;
        if (days > MAX_BATCH_DAYS) {
            throw new BizException("批量生成最多 " + MAX_BATCH_DAYS + " 天", HttpStatus.BAD_REQUEST,
                    ErrorCodes.VALIDATION_ERROR);
        }
        Route route = configLock.lockRoute(form.routeId());
        checkRouteUsable(route);
        Ship ship = configLock.lockShip(form.shipId());
        checkShipUsable(ship);
        LocalDateTime now = LocalDateTime.now(clock);

        List<AdminViews.BatchResultView.Skipped> skipped = new ArrayList<>();
        int created = 0;
        LocalDate day = form.dateFrom();
        while (!day.isAfter(form.dateTo())) {
            LocalDateTime depart = LocalDateTime.of(day, form.departTime());
            LocalDateTime arrive = arriveTime(depart, route.getDurationMin());
            // PR #8 审阅 P2-4：过去的日期不能生成班次。单条新增会 409，
            // 批量这里按「跳过并回报原因」处理，与批量本身的语义一致（可重放、不整批失败）。
            if (!depart.isAfter(now)) {
                skipped.add(new AdminViews.BatchResultView.Skipped(day.toString(), "发船时间早于当前时间"));
            } else if (scheduleRepository.existsOverlapping(ship.getId(), depart, arrive, 0L)) {
                skipped.add(new AdminViews.BatchResultView.Skipped(day.toString(), "该船舶在该时段已有班次"));
            } else {
                Schedule schedule = new Schedule();
                schedule.setRouteId(route.getId());
                schedule.setShipId(ship.getId());
                schedule.setDepartTime(depart);
                schedule.setArriveTime(arrive);
                schedule.setPrice(form.price());
                schedule.setTotalSeats(ship.getTotalSeats());
                schedule.setStatus("待发布");
                scheduleRepository.save(schedule);
                created++;
            }
            day = day.plusDays(1);
        }
        return new AdminViews.BatchResultView(created, skipped);
    }

    // ------------------------------------------------------------------ 编辑

    /**
     * 编辑班次。
     *
     * <p>守卫顺序（先说最致命的）：
     * <ol>
     *   <li>已发船 / 已完成 / 已取消 → 只能查看（需求 2.3-2）；</li>
     *   <li>实际已到发船时间（状态字段还没被定时任务推进）→ 一律不能改（PR #11 审阅 P2-1）；</li>
     *   <li>有有效票时不能改发船时间与船舶（乘客已经按旧时间买票了）；</li>
     *   <li>有任何售票记录时不能换船（座位表与船不匹配，历史票没法交代）；</li>
     *   <li>改后的时段不能与同船其他班次重叠。</li>
     * </ol>
     *
     * <p>「只改票价」不能碰船舶（PR #11 审阅 P2-1）：表单没传 {@code shipId} 时，
     * 即使快照里读到的船已经被别的管理员换掉，也不回写 {@code shipId}、不重建座位，
     * 否则会把一次并发的换船静默回滚成旧船。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminViews.AdminScheduleRowView update(Long id, AdminForms.ScheduleUpdateForm form) {
        // 先无锁读 routeId / shipId：routeId 建好后不可变，只用来确定加锁目标。
        // 之后按全局锁顺序 route → ship → schedule 依次加锁（PR #8 审阅 P2-2 / P2-3）。
        Schedule snapshot = load(id);
        Long routeId = snapshot.getRouteId();
        boolean shipRequested = form.shipId() != null;
        Long targetShipId = shipRequested ? form.shipId() : snapshot.getShipId();
        Route route = configLock.lockRoute(routeId);
        Ship ship = configLock.lockShip(targetShipId);
        Schedule schedule = scheduleLock.lock(id);

        if (!"待发布".equals(schedule.getStatus()) && !"售票中".equals(schedule.getStatus())) {
            throw new BizException("班次已发船或已关闭，不能修改", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        // PR #11 审阅 P2-1：状态是定时任务推进的，任务延迟或没跑时会滞后。
        // 只要实际已到发船时间，本次编辑整体拒绝——不能拿「只改票价」绕过 2.3-2。
        if (!schedule.getDepartTime().isAfter(LocalDateTime.now(clock))) {
            throw new BizException("班次已到发船时间，不能修改", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }

        LocalDateTime depart = form.departTime() != null ? form.departTime() : schedule.getDepartTime();
        // 锁内重新读当前船舶：并发的换船可能已经提交，不能拿锁外快照做判断
        Long currentShipId = schedule.getShipId();
        boolean shipChanged = shipRequested && !ship.getId().equals(currentShipId);
        boolean timeChanged = form.departTime() != null && !form.departTime().equals(schedule.getDepartTime());

        if (shipChanged) {
            if (ticketRepository.existsActiveTicketBySchedule(id)) {
                throw new BizException("班次已售票，不能修改发船时间或船舶", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
            }
            if (ticketRepository.existsByScheduleId(id)) {
                throw new BizException("班次已有售票记录，不能更换船舶", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
            }
        } else if (timeChanged && ticketRepository.existsActiveTicketBySchedule(id)) {
            throw new BizException("班次已售票，不能修改发船时间或船舶", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }

        // 只有真的要换船时才校验目标船的状态；只改票价不该被「目标船在维修」挡下
        if (shipChanged) {
            checkShipUsable(ship);
        }

        LocalDateTime newDepart = depart;
        LocalDateTime newArrive = arriveTime(depart, route.getDurationMin());
        // 改到过去时间仍然拒绝（与新增同一条规则，docs/api.md §8.4.4）
        if (timeChanged && !newDepart.isAfter(LocalDateTime.now(clock))) {
            throw new BizException("发船时间不能早于当前时间", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        checkNoOverlap(shipChanged ? ship.getId() : currentShipId, newDepart, newArrive, id);

        schedule.setDepartTime(newDepart);
        schedule.setArriveTime(newArrive);
        if (form.price() != null) {
            schedule.setPrice(form.price());
        }
        if (shipChanged) {
            // 换船：座位按新船的座位数重建（旧船座位数与新船对不上）
            schedule.setShipId(ship.getId());
            schedule.setTotalSeats(ship.getTotalSeats());
            seatGenerator.rebuild(id, ship.getTotalSeats());
        }
        schedule = scheduleRepository.save(schedule);
        return viewAssembler.toRow(schedule);
    }

    // ------------------------------------------------------------------ 状态流转

    /**
     * 发布班次：待发布 → 售票中。
     *
     * <p>PR #8 审阅 P2-1：不能只看状态字段。定时任务没跑或延迟时，班次可能仍标着「待发布」
     * 却早已过了发船时间，发布后会被立即当成「售票中」卖票。所以发布时按发船时间再校验一次。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminViews.AdminScheduleRowView publish(Long id) {
        Schedule schedule = scheduleLock.lock(id);
        if (!"待发布".equals(schedule.getStatus())) {
            throw new BizException("班次不在待发布状态，不能发布", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (!schedule.getDepartTime().isAfter(LocalDateTime.now(clock))) {
            throw new BizException("发船时间已过，不能发布", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (scheduleRepository.markOnSale(id) == 0) {
            throw new BizException("班次不在待发布状态，不能发布", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        return viewAssembler.toRow(scheduleRepository.findById(id).orElseThrow());
    }

    /**
     * 取消班次（需求 2.3-3）：所有已购票自动全额退票。
     *
     * <p>锁顺序：schedule → orders → ticket → seat（ADR-0002）。
     * <ol>
     *   <li>已支付 / 已检票的票 → 已退票，实退金额 = 票面全额，原因「班次取消」，座位释放；</li>
     *   <li>对应订单总额递减实退额，没有有效票的订单转「已退票」；</li>
     *   <li>待支付的订单 → 已取消（座位释放）；</li>
     *   <li>班次 → 已取消。</li>
     * </ol>
     *
     * <p>「已检票」也要退（PR #11 审阅 P1-1）：提前检票与「发船前可取消」在时间上重叠，
     * 只退「已支付」会让这些乘客既上不了船也拿不到钱。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminViews.CancelResultView cancel(Long id) {
        Schedule schedule = scheduleLock.lock(id);
        if (!CANCELLABLE_STATUSES.contains(schedule.getStatus())) {
            if ("已发船".equals(schedule.getStatus()) || "已完成".equals(schedule.getStatus())) {
                throw new BizException("已发船的班次不能取消", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
            }
            throw new BizException("只有待发布或售票中的班次可以取消", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        // PR #8 审阅 P2-1：状态字段可能滞后。实际已到发船时间就不能再取消，
        // 否则会把「已经开走的船」做全额退款。
        if (!schedule.getDepartTime().isAfter(now)) {
            throw new BizException("已发船的班次不能取消", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }

        int refundedTickets = 0;
        BigDecimal refundedAmount = BigDecimal.ZERO;
        for (Ticket ticket : ticketRepository.findByScheduleIdAndStatusInOrderByIdAsc(id, REFUNDABLE_STATUSES)) {
            Orders order = ordersRepository.findByIdForUpdate(ticket.getOrderId()).orElse(null);
            if (order == null) {
                continue;
            }
            // 全额退：取消班次不收手续费（与普通退票的三档手续费不同）。
            // 走 markRefundedByCancel：它的 WHERE 认「已支付 / 已检票」，
            // 不把普通退票的「只退已支付」口径放宽。
            if (ticketRepository.markRefundedByCancel(ticket.getId(), ticket.getPrice(),
                    CANCEL_REFUND_REASON, now) == 0) {
                continue;
            }
            refundedTickets++;
            refundedAmount = refundedAmount.add(ticket.getPrice());
            seatRepository.releaseByOrder(ticket.getSeatId(), order.getId());
            order.setTotalAmount(order.getTotalAmount().subtract(ticket.getPrice()));
            if (ticketRepository.countByOrderIdAndStatusIn(order.getId(),
                    OrderService.ACTIVE_TICKET_STATUSES) == 0) {
                order.setStatus("已退票");
            }
            ordersRepository.save(order);
        }

        int cancelledOrders = 0;
        for (Ticket ticket : ticketRepository.findByScheduleIdAndStatusOrderByIdAsc(id, "待支付")) {
            if (orderService.cancelAsSystem(ticket.getOrderId())) {
                cancelledOrders++;
            }
        }

        schedule.setStatus("已取消");
        scheduleRepository.save(schedule);
        return new AdminViews.CancelResultView(id, refundedTickets, refundedAmount, cancelledOrders);
    }

    /**
     * 删除班次（需求 2.2 功能3）：**逻辑删除**，不做物理删除。
     *
     * <p>守卫：
     * <ul>
     *   <li>已发船 / 已完成 → 409「已发船或已完成的班次不能删除」；</li>
     *   <li>售票中 → 409「售票中的班次不能删除，请先取消班次」（先走取消退票，再删）；</li>
     *   <li>还有待支付 / 已支付 / 已检票的票 → 409「该班次还有未完成订单，请先取消班次」；</li>
     *   <li>其余（待发布 / 已取消且无未完成订单）→ 把 {@code deleted} 写成该行 id。</li>
     * </ul>
     *
     * <p>删除后 {@code @SQLRestriction("deleted = 0")} 让列表、详情、区间重叠判定都看不到它；
     * 唯一键 {@code uk_ship_depart (ship_id, depart_time, deleted)} 允许同一时刻重新排班。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        Schedule schedule = scheduleLock.lock(id);
        if ("已发船".equals(schedule.getStatus()) || "已完成".equals(schedule.getStatus())) {
            throw new BizException("已发船或已完成的班次不能删除", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if ("售票中".equals(schedule.getStatus())) {
            throw new BizException("售票中的班次不能删除，请先取消班次", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (!DELETABLE_STATUSES.contains(schedule.getStatus())) {
            throw new BizException("该状态的班次不能删除", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (ticketRepository.countUnfinishedByScheduleId(id) > 0) {
            throw new BizException("该班次还有未完成订单，请先取消班次", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        schedule.setDeleted(schedule.getId());
        scheduleRepository.save(schedule);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 到达时间 = 发船时间 + 航程时长；跨零点时加 1 天（docs/archive/PLAN.md §1.1，不支持跨两日）。
     */
    static LocalDateTime arriveTime(LocalDateTime depart, int durationMin) {
        LocalDateTime arrive = depart.plusMinutes(durationMin);
        if (!arrive.isAfter(depart)) {
            arrive = arrive.plusDays(1);
        }
        return arrive;
    }

    private void checkShipUsable(Ship ship) {
        if (!"正常".equals(ship.getStatus())) {
            throw new BizException("该船舶当前状态不是正常，不能新建班次", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
    }

    private void checkRouteUsable(Route route) {
        if (!"正常".equals(route.getStatus())) {
            throw new BizException("航线已停运，不能新建班次", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
    }

    private void checkNoOverlap(Long shipId, LocalDateTime depart, LocalDateTime arrive, Long excludeId) {
        if (scheduleRepository.existsOverlapping(shipId, depart, arrive, excludeId)) {
            throw new BizException("该船舶在该时段已有班次", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
    }

    private Schedule load(Long id) {
        return scheduleRepository.findById(id)
                .orElseThrow(() -> new BizException("班次不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 供测试用：座位状态查询。 */
    @Transactional(readOnly = true)
    public List<Seat> seatsOf(Long scheduleId) {
        return seatRepository.findByScheduleIdOrderByIdAsc(scheduleId);
    }
}
