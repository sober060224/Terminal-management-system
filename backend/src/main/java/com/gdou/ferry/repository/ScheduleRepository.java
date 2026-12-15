package com.gdou.ferry.repository;

import com.gdou.ferry.entity.Schedule;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ScheduleRepository extends JpaRepository<Schedule, Long> {

    List<Schedule> findByStatusOrderByDepartTimeAsc(String status);

    /**
     * ADR-0002：班次写操作前先悲观锁班次行。调用方须处于事务中。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Schedule s where s.id = :id")
    Optional<Schedule> findByIdForUpdate(@Param("id") Long id);

    /**
     * 班次列表（需求 2.2 功能3）：按航线 / 船舶 / 发船时间半开区间 [dateFrom, dateToExclusive) / 状态过滤。
     * 与 {@link #findForCheckIn} 保持一致，避免对 {@code depart_time} 施加日期函数阻断 {@code idx_schedule_depart}。
     */
    @Query("select s from Schedule s where "
            + "(:routeId is null or s.routeId = :routeId) and "
            + "(:shipId is null or s.shipId = :shipId) and "
            + "(:status is null or s.status = :status) and "
            + "(:dateFrom is null or s.departTime >= :dateFrom) and "
            + "(:dateToExclusive is null or s.departTime < :dateToExclusive)")
    Page<Schedule> search(@Param("routeId") Long routeId,
                           @Param("shipId") Long shipId,
                           @Param("status") String status,
                           @Param("dateFrom") LocalDateTime dateFrom,
                           @Param("dateToExclusive") LocalDateTime dateToExclusive,
                           Pageable pageable);

    /**
     * 同船时间区间重叠检查（需求 2.3-1）。
     *
     * <p>数据库的 {@code uk_ship_depart (ship_id, depart_time)} 只能拦住「完全相同时刻」，
     * 区间重叠表达不了（docs/archive/PLAN.md §6 已登记为已知风险），所以在应用层用
     * {@code NOT (arriveTime <= depart AND departTime >= arrive)} 判定，
     * 即两个半开区间 [depart, arrive) 有交集就冲突。excludeId 用于改班次时排除自身。
     */
    @Query("select count(s) > 0 from Schedule s where s.shipId = :shipId "
            + "and s.id <> :excludeId "
            + "and not (s.arriveTime <= :departTime or s.departTime >= :arriveTime)")
    boolean existsOverlapping(@Param("shipId") Long shipId,
                              @Param("departTime") LocalDateTime departTime,
                              @Param("arriveTime") LocalDateTime arriveTime,
                              @Param("excludeId") Long excludeId);

    /** 某航线下处于给定状态的班次数：删除航线 / 改航程时长的守卫。 */
    long countByRouteIdAndStatusIn(Long routeId, Collection<String> statuses);

    /** 某船舶下处于给定状态的班次数：删除船舶 / 改座位数的守卫。 */
    long countByShipIdAndStatusIn(Long shipId, Collection<String> statuses);

    /** 某船舶下处于给定状态的班次列表：编辑船舶座位配置时同步未完成班次的座位状态。 */
    List<Schedule> findByShipIdAndStatusIn(Long shipId, Collection<String> statuses);

    /** 某航线下的全部班次（航线详情用），按发船时间升序。 */
    List<Schedule> findByRouteIdOrderByDepartTimeAsc(Long routeId);

    /** 该航线下是否有过任何班次（含历史）：删除航线、改航程时长的守卫。 */
    boolean existsByRouteId(Long routeId);

    /** 该船舶下是否有过任何班次（含历史）：删除船舶、改座位数的守卫。 */
    boolean existsByShipId(Long shipId);

    /** 港口空闲船只与实时态势图用：取当前在途班次（未删除、非已取消）。 */
    @Query("select s from Schedule s where s.shipId in :shipIds and s.status <> '已取消' "
            + "and s.departTime <= :now and s.arriveTime > :now order by s.departTime desc, s.id desc")
    List<Schedule> findActiveAt(@Param("shipIds") Collection<Long> shipIds, @Param("now") LocalDateTime now);

    /** 港口空闲船只与实时态势图用：每艘船最近一次已到达班次（未删除、非已取消）。 */
    @Query("select s from Schedule s where s.shipId in :shipIds and s.status <> '已取消' "
            + "and s.arriveTime = (select max(s2.arriveTime) from Schedule s2 "
            + "where s2.shipId = s.shipId and s2.status <> '已取消' and s2.arriveTime <= :now)")
    List<Schedule> findLatestArrivedBefore(@Param("shipIds") Collection<Long> shipIds, @Param("now") LocalDateTime now);

    /** 港口空闲船只与实时态势图用：每艘船最早一次尚未发船班次（未删除、非已取消）。 */
    @Query("select s from Schedule s where s.shipId in :shipIds and s.status <> '已取消' "
            + "and s.departTime = (select min(s2.departTime) from Schedule s2 "
            + "where s2.shipId = s.shipId and s2.status <> '已取消' and s2.departTime > :now)")
    List<Schedule> findEarliestUpcomingAfter(@Param("shipIds") Collection<Long> shipIds, @Param("now") LocalDateTime now);

    /** 港口空闲船只排班时段冲突用：与 existsOverlapping 同口径（含已取消但未删除的班次）。 */
    @Query("select distinct s.shipId from Schedule s where s.shipId in :shipIds "
            + "and s.departTime < :arriveTime and s.arriveTime > :departTime")
    List<Long> findShipIdsOverlapping(@Param("shipIds") Collection<Long> shipIds,
                                      @Param("departTime") LocalDateTime departTime,
                                      @Param("arriveTime") LocalDateTime arriveTime);

    /** 实时航线图近期可售班次用：取售票中且尚未发船的班次，按发船时间升序。 */
    @Query("select s from Schedule s where s.status = '售票中' and s.departTime > :now "
            + "order by s.departTime asc, s.id asc")
    List<Schedule> findOnSaleUpcoming(@Param("now") LocalDateTime now);

    /** 状态推进用：待发布 → 售票中。条件更新保证并发下只有一方改到行。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Schedule s set s.status = '售票中' where s.id = :id and s.status = '待发布'")
    int markOnSale(@Param("id") Long id);

    /** 状态推进用：售票中 → 已发船（发船时间已到）。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Schedule s set s.status = '已发船' "
            + "where s.id = :id and s.status = '售票中' and s.departTime <= :now")
    int markDeparted(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 状态推进用：已发船 → 已完成（到达时间已到）。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Schedule s set s.status = '已完成' "
            + "where s.id = :id and s.status = '已发船' and s.arriveTime <= :now")
    int markCompleted(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 定时任务用：售票中且发船时间已过的班次。 */
    List<Schedule> findByStatusAndDepartTimeLessThanEqual(String status, LocalDateTime time);

    /** 定时任务用：已发船且到达时间已过的班次。 */
    List<Schedule> findByStatusAndArriveTimeLessThanEqual(String status, LocalDateTime time);

    /** 检票选班次用：支持可选状态与发船时间半开区间 [dateFrom, dateToExclusive)，按发船时间与 id 升序。 */
    @Query("select s from Schedule s where "
            + "(:dateFrom is null or s.departTime >= :dateFrom) and "
            + "(:dateToExclusive is null or s.departTime < :dateToExclusive) and "
            + "(:status is null or s.status = :status) "
            + "order by s.departTime asc, s.id asc")
    List<Schedule> findForCheckIn(@Param("dateFrom") LocalDateTime dateFrom,
                                  @Param("dateToExclusive") LocalDateTime dateToExclusive,
                                  @Param("status") String status);
}
