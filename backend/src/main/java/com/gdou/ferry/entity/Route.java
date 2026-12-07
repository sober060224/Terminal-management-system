package com.gdou.ferry.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

/**
 * 航线实体
 *
 * <p>逻辑删除（需求 2.2 功能1）：{@link #deleted} 为 0 表示在用，删除时写入本行 id。
 * 之所以不用布尔位，是因为唯一键 {@code uk_route_name (route_name, deleted)} 要靠它
 * 区分「已删除的同名航线」与「新航线」——写 id 才能让多条已删除记录彼此也不撞唯一键。
 *
 * <p>{@link SQLRestriction} 让所有按实体的查询自动带上 {@code deleted = 0}，
 * 列表、详情、删除守卫都不会再看到已删除记录。
 */
@Entity
@Table(name = "route")
@SQLRestriction("deleted = 0")
@Getter
@Setter
public class Route {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "route_name", nullable = false, length = 100)
    private String routeName;

    @Column(name = "start_port", nullable = false, length = 50)
    private String startPort;

    @Column(name = "end_port", nullable = false, length = 50)
    private String endPort;

    @Column(name = "duration_min", nullable = false)
    private Integer durationMin;

    /** 需求 2.2 功能1 的「航线描述」，可空（数据库列为 VARCHAR(200) NULL）。 */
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
