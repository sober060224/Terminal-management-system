package com.gdou.ferry.repository;

import com.gdou.ferry.entity.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

    List<Ticket> findByOrderIdOrderByIdAsc(Long orderId);

    /** 订单列表用：一次取回多单的票，避免按单查询。 */
    List<Ticket> findByOrderIdInOrderByIdAsc(Collection<Long> orderIds);

    /** 退票后判断这张单还有没有有效票（已退票、已取消的票不算）。 */
    long countByOrderIdAndStatusIn(Long orderId, Collection<String> statuses);

    /**
     * 一人一票判重：该乘船人在该班次是否已有未作废（非已退票/已取消）的票。
     * excludeTicketId：改签时传本票 id，把自己排除在外（同班次路径本身已先拦，这里是口径完整）。
     * 新增下单传 0L（自增主键从 1 开始，0 不会命中任何票）。
     */
    @Query("select count(t) > 0 from Ticket t where t.idCard = :idCard and t.scheduleId = :scheduleId "
            + "and t.id <> :excludeTicketId and t.status in ('已支付', '已检票', '已完成')")
    // 这条 JPQL 与 OrderService.ACTIVE_TICKET_STATUSES 是同一口径的两份写法，改一处必须改另一处
    // （verify-P0 的 P0-02 残留：同一不变量写两遍，本轮只加提示不改结构）。
    boolean existsActiveTicket(@Param("idCard") String idCard, @Param("scheduleId") Long scheduleId,
                               @Param("excludeTicketId") Long excludeTicketId);

    /**
     * 退票与改签共用：只有仍是「已支付」的票能落退票流水，重复提交返回 0 行。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Ticket t set t.status = '已退票', t.refundAmount = :refundAmount, "
            + "t.refundReason = :refundReason, t.refundTime = :refundTime "
            + "where t.id = :id and t.status = '已支付'")
    int markRefunded(@Param("id") Long id, @Param("refundAmount") BigDecimal refundAmount,
                     @Param("refundReason") String refundReason, @Param("refundTime") LocalDateTime refundTime);

    /**
     * 取消班次专用：可退的状态比普通退票宽一档。
     *
     * <p>普通退票只认「已支付」（已经检过的票不能再退），但班次取消是运营方原因：
     * 提前检票（07:40 检票、08:00 开船）与「发船前可取消」正好有时间重叠，
     * 只退「已支付」会漏掉这些「已检票」的票——旅客既坐不上船，也拿不到钱
     * （PR #11 审阅 P1-1）。所以这里单独开一条「已支付 / 已检票」都能退的更新，
     * 不去放宽 {@link #markRefunded} 的口径。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Ticket t set t.status = '已退票', t.refundAmount = :refundAmount, "
            + "t.refundReason = :refundReason, t.refundTime = :refundTime "
            + "where t.id = :id and t.status in ('已支付', '已检票')")
    int markRefundedByCancel(@Param("id") Long id, @Param("refundAmount") BigDecimal refundAmount,
                             @Param("refundReason") String refundReason,
                             @Param("refundTime") LocalDateTime refundTime);

    /** 取消班次用：该班次某状态的票（按 id 升序，锁顺序稳定）。状态传「已支付」或「待支付」。 */
    List<Ticket> findByScheduleIdAndStatusOrderByIdAsc(Long scheduleId, String status);

    /** 取消班次用：一次取回该班次所有可退状态的票（已支付 / 已检票），仍然按 id 升序。 */
    List<Ticket> findByScheduleIdAndStatusInOrderByIdAsc(Long scheduleId, Collection<String> statuses);

    /**
     * 删除班次的前置守卫：该班次是否还有未完成订单对应的票（待支付 / 已支付 / 已检票）。
     * 已退票、已取消、已完成的票不算未完成。
     */
    @Query("select count(t) from Ticket t where t.scheduleId = :scheduleId "
            + "and t.status in ('待支付', '已支付', '已检票')")
    long countUnfinishedByScheduleId(@Param("scheduleId") Long scheduleId);

    /** 班次是否有任何售票记录（含已退票/已取消）：换船守卫。 */
    boolean existsByScheduleId(Long scheduleId);

    /** 班次是否有有效票（已支付/已检票/已完成）：改发船时间与船舶的守卫。 */
    @Query("select count(t) > 0 from Ticket t where t.scheduleId = :scheduleId "
            + "and t.status in ('已支付', '已检票', '已完成')")
    boolean existsActiveTicketBySchedule(@Param("scheduleId") Long scheduleId);

    /** 检票落状态：只有仍是「已支付」的票能置为「已检票」，重复检票返回 0 行。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Ticket t set t.status = '已检票' where t.id = :id and t.status = '已支付'")
    int markCheckedIn(@Param("id") Long id);

    /** 检票统计用：统计某班次处于给定状态集合的票数。 */
    long countByScheduleIdAndStatusIn(Long scheduleId, Collection<String> statuses);

    /** 批量按班次统计已检票/已完成票数（售票员实时航线态势用）。 */
    interface ScheduleCount {
        Long getScheduleId();

        long getTotal();
    }

    @Query("select t.scheduleId as scheduleId, count(t) as total from Ticket t "
            + "where t.scheduleId in :scheduleIds and t.status in ('已检票', '已完成') "
            + "group by t.scheduleId")
    List<ScheduleCount> countCheckedInByScheduleIds(@Param("scheduleIds") Collection<Long> scheduleIds);
}
