package com.gdou.ferry.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

/**
 * 船舶实体
 *
 * <p>逻辑删除口径与 {@link Route} 相同（需求 2.2 功能2）：{@code deleted = 0} 表示在用，
 * 删除时写入本行 id，配合唯一键 {@code uk_ship_name (ship_name, deleted)} 允许「删掉后可重建同名船」。
 */
@Entity
@Table(name = "ship")
@SQLRestriction("deleted = 0")
@Getter
@Setter
public class Ship {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ship_name", nullable = false, length = 50)
    private String shipName;

    /**
     * 定位港：新建船舶时填写的所在港口。
     * 有班次时实际位置优先按班次推导；没有任何有效班次时用它作为在港位置。
     */
    @Column(name = "home_port", nullable = false, length = 50)
    private String homePort;

    @Column(name = "total_seats", nullable = false)
    private Integer totalSeats;

    @Column(name = "ship_type", nullable = false, length = 20)
    private String shipType;

    /** 需求 2.2 功能2 的「描述」，可空（数据库列为 VARCHAR(200) NULL）。 */
    @Column(length = 200)
    private String description;

    @Column(nullable = false, length = 10)
    private String status = "正常";

    /** 逻辑删除标记：0 = 未删除；非 0 = 删除时写入的本行 id。 */
    @Column(name = "deleted", nullable = false)
    private Long deleted = 0L;

    public boolean isDeleted() {
        return deleted != null && deleted != 0L;
    }
}
