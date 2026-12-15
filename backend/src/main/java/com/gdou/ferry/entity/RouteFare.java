package com.gdou.ferry.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;

/**
 * 航线票价标准（模块二）：基础票价 + 航程附加费。
 *
 * <p>只作为「新增 / 批量排班」时的默认票价建议，标准价 = basePrice + extraFee。
 * 班次上保存的 {@code schedule.price} 仍是最终成交价快照，订单、退票、改签、统计都不读这张表。
 *
 * <p>按航线绑定而不是按港口对：航程时长是航线的属性，同一对港口如果有不同时长的航线，可以分别定价。
 * 逻辑删除口径与 route / ship / schedule 一致。
 */
@Entity
@Table(name = "route_fare")
@SQLRestriction("deleted = 0")
@Getter
@Setter
public class RouteFare {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "route_id", nullable = false)
    private Long routeId;

    @Column(name = "base_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal basePrice;

    @Column(name = "extra_fee", nullable = false, precision = 10, scale = 2)
    private BigDecimal extraFee = BigDecimal.ZERO;

    /** 逻辑删除标记：0 = 未删除；非 0 = 删除时写入的本行 id。 */
    @Column(name = "deleted", nullable = false)
    private Long deleted = 0L;

    /** 标准价 = 基础价 + 航程附加费，不落库，计算时保留两位小数。 */
    public BigDecimal standardPrice() {
        BigDecimal base = basePrice == null ? BigDecimal.ZERO : basePrice;
        BigDecimal extra = extraFee == null ? BigDecimal.ZERO : extraFee;
        return base.add(extra).setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
