package com.gdou.ferry.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 船舶不可用座位配置：一条记录表示某艘船的某个座位被管理员设为不可用。
 *
 * <p>只是「船级模板」：新建班次时数据库触发器按它把座位置为「不可用」；
 * 编辑船舶时若存在未完成班次，也会按增删的座位号同步这些班次的座位状态。
 */
@Entity
@Table(name = "ship_blocked_seat")
@Getter
@Setter
public class ShipBlockedSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ship_id", nullable = false)
    private Long shipId;

    @Column(name = "seat_no", nullable = false, length = 10)
    private String seatNo;
}
