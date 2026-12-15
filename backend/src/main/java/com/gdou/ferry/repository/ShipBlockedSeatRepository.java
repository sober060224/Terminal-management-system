package com.gdou.ferry.repository;

import com.gdou.ferry.entity.ShipBlockedSeat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ShipBlockedSeatRepository extends JpaRepository<ShipBlockedSeat, Long> {

    List<ShipBlockedSeat> findByShipIdOrderByIdAsc(Long shipId);

    List<ShipBlockedSeat> findByShipIdInOrderByShipIdAscIdAsc(Collection<Long> shipIds);

    /** 换船重建座位时按船查不可用座位。 */
    List<ShipBlockedSeat> findByShipId(Long shipId);

    /** 覆盖保存船舶座位配置前清掉旧记录（配置表，不做逻辑删除）。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from ShipBlockedSeat b where b.shipId = :shipId")
    int deleteByShipId(@Param("shipId") Long shipId);
}
