package com.gdou.ferry.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 班次实体
 *
 * <p>逻辑删除（需求 2.2 功能3）：{@code deleted = 0} 表示在用，删除时写入本行 id。
 * 唯一键 {@code uk_ship_depart (ship_id, depart_time, deleted)} 因此允许
 * 「删掉某天的班次后用同一时刻重新建一条」，同时仍然拦住两辆在用的重合班次。
 */
@Entity
@Table(name = "schedule")
@SQLRestriction("deleted = 0")
@Getter
@Setter
public class Schedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "route_id", nullable = false)
    private Long routeId;

    @Column(name = "ship_id", nullable = false)
    private Long shipId;

    @Column(name = "depart_time", nullable = false)
    private LocalDateTime departTime;

    @Column(name = "arrive_time", nullable = false)
    private LocalDateTime arriveTime;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Column(name = "total_seats", nullable = false)
    private Integer totalSeats;

    @Column(name = "sold_seats", nullable = false)
    private Integer soldSeats = 0;

    @Column(nullable = false, length = 10)
    private String status = "待发布";

    /** 逻辑删除标记：0 = 未删除；非 0 = 删除时写入的本行 id。 */
    @Column(name = "deleted", nullable = false)
    private Long deleted = 0L;

    public boolean isDeleted() {
        return deleted != null && deleted != 0L;
    }
}
