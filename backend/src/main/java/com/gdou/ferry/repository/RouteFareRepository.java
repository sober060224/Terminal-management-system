package com.gdou.ferry.repository;

import com.gdou.ferry.entity.RouteFare;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RouteFareRepository extends JpaRepository<RouteFare, Long> {

    /** 某条未删除航线当前的票价标准（逻辑删除由实体的 @SQLRestriction 过滤）。 */
    Optional<RouteFare> findByRouteId(Long routeId);

    /** 票价标准列表：一次取回多条航线的标准，避免逐条查询。 */
    List<RouteFare> findByRouteIdIn(Collection<Long> routeIds);
}
