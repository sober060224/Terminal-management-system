package com.gdou.ferry.repository;

import com.gdou.ferry.entity.CheckIn;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 检票记录查询。
 *
 * <p>{@code check_in} 表没有 schedule_id 列，因此班次过滤必须关联 ticket，
 * 并把过滤、计数和分页都下推到数据库；排序固定为检票时间倒序、记录 id 倒序。
 */
public interface CheckInRepository extends JpaRepository<CheckIn, Long> {

    @Query(value = "select c from CheckIn c, Ticket t where "
            + "t.id = c.ticketId and t.scheduleId = :scheduleId "
            + "and (:status is null or c.status = :status) "
            + "order by c.checkTime desc, c.id desc",
            countQuery = "select count(c) from CheckIn c, Ticket t where "
                    + "t.id = c.ticketId and t.scheduleId = :scheduleId "
                    + "and (:status is null or c.status = :status)")
    Page<CheckIn> findPage(@Param("scheduleId") Long scheduleId,
                           @Param("status") String status,
                           Pageable pageable);
}
