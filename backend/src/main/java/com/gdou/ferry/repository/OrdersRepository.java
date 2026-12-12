package com.gdou.ferry.repository;

import com.gdou.ferry.entity.Orders;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrdersRepository extends JpaRepository<Orders, Long> {

    /**
     * 我的订单（分页）。status 为空表示不过滤；筛选下推到数据库，页码才有意义。
     */
    @Query("select o from Orders o where o.passengerId = :passengerId "
            + "and (:status is null or o.status = :status)")
    Page<Orders> searchMine(@Param("passengerId") Long passengerId,
                            @Param("status") String status,
                            Pageable pageable);

    /**
     * 售票员/管理员订单列表（分页）。sellerId 为空表示不限经手人（管理员）；
     * 班次条件命中订单原班次或任一票的班次（改签后同单跨班次）；
     * 乘船人姓名按票模糊匹配。条件全部下推到数据库，否则分页只能截全表。
     */
    @Query(value = "select o from Orders o where "
            + "(:sellerId is null or o.sellerId = :sellerId) "
            + "and (:status is null or o.status = :status) "
            + "and (:dateFrom is null or o.createTime >= :dateFrom) "
            + "and (:dateTo is null or o.createTime < :dateTo) "
            + "and (:scheduleId is null or o.scheduleId = :scheduleId "
            + "     or exists (select t.id from Ticket t where t.orderId = o.id and t.scheduleId = :scheduleId)) "
            + "and (:passengerName is null "
            + "     or exists (select n.id from Ticket n where n.orderId = o.id "
            + "                and n.passengerName like concat('%', :passengerName, '%'))) ",
            countQuery = "select count(o) from Orders o where "
            + "(:sellerId is null or o.sellerId = :sellerId) "
            + "and (:status is null or o.status = :status) "
            + "and (:dateFrom is null or o.createTime >= :dateFrom) "
            + "and (:dateTo is null or o.createTime < :dateTo) "
            + "and (:scheduleId is null or o.scheduleId = :scheduleId "
            + "     or exists (select t.id from Ticket t where t.orderId = o.id and t.scheduleId = :scheduleId)) "
            + "and (:passengerName is null "
            + "     or exists (select n.id from Ticket n where n.orderId = o.id "
            + "                and n.passengerName like concat('%', :passengerName, '%')))")
    Page<Orders> searchForSeller(@Param("sellerId") Long sellerId,
                                 @Param("status") String status,
                                 @Param("dateFrom") LocalDateTime dateFrom,
                                 @Param("dateTo") LocalDateTime dateTo,
                                 @Param("scheduleId") Long scheduleId,
                                 @Param("passengerName") String passengerName,
                                 Pageable pageable);

    /**
     * 退改签取订单行悲观锁：同一订单的两张票并发退时串行化，避免各自读到旧 total_amount 互相覆盖。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Orders o where o.id = :id")
    Optional<Orders> findByIdForUpdate(@Param("id") Long id);

    /**
     * 状态迁移用条件更新：并发支付、取消、超时清理里只有一方能改到行，返回受影响行数。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Orders o set o.status = '已支付', o.payTime = :now, o.expireAt = null "
            + "where o.id = :id and o.status = '待支付' and (o.expireAt is null or o.expireAt > :now)")
    int markPaid(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Orders o set o.status = '已取消' where o.id = :id and o.status = '待支付'")
    int markCancelled(@Param("id") Long id);

    @Query("select o.id from Orders o where o.status = :status and o.expireAt < :expireAt")
    List<Long> findIdsByStatusAndExpireAtBefore(@Param("status") String status,
                                                @Param("expireAt") LocalDateTime expireAt);

    /**
     * 窗口代退/代改签要能定位乘客自己在线上买的票：按乘船人身份证跨经手人查，
     * 一张订单可能有多位乘客，所以按票的 id_card 匹配后 distinct。
     */
    @Query("select distinct o from Orders o, Ticket t "
            + "where t.orderId = o.id and t.idCard = :idCard order by o.createTime desc, o.id desc")
    List<Orders> findByTicketIdCard(@Param("idCard") String idCard);

    /** 检票联动：订单内已无「已支付」票且至少存在 1 张「已检票/已完成」票时调用。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Orders o set o.status = '已检票' where o.id = :id and o.status = '已支付'")
    int markCheckedIn(@Param("id") Long id);
}
