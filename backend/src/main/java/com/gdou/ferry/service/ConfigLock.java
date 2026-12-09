package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 模块二的资源级悲观锁：航线行、船舶行。
 *
 * <p>为什么需要它（PR #8 审阅 P2-2 / P2-3）：
 * <ul>
 *   <li><b>区间重叠</b>：{@code existsOverlapping()} 是普通查询，两个管理员同时给同一艘船排
 *       08:00–10:00 与 09:00–11:00，双方都查不到对方未提交的班次，最后两条都落库。
 *       数据库唯一键只能拦「同船同刻」，拦不住区间重叠。</li>
 *   <li><b>配置一致性</b>：改航线航程时长 / 改船舶座位数 与 建班次 并发时，班次可能按旧配置
 *       算出去到时间或写死旧座位数。</li>
 * </ul>
 *
 * <p>解法：把「读配置 → 校验 → 写班次」整段放进同一组行锁里，锁顺序固定为
 * <b>route → ship → schedule → orders → ticket → seat</b>（在 ADR-0002 的
 * schedule 之后补上 route / ship 两级，全系统只有这一种顺序，不会成环）。
 *
 * <p>两个入口都是 {@code Propagation.MANDATORY}：调用方必须在事务里，
 * 否则锁在方法返回（自动提交）时就没了，等于没锁——与 {@link ScheduleLock} 同一套理由。
 */
@Component
public class ConfigLock {

    private final RouteRepository routeRepository;
    private final ShipRepository shipRepository;

    public ConfigLock(RouteRepository routeRepository, ShipRepository shipRepository) {
        this.routeRepository = routeRepository;
        this.shipRepository = shipRepository;
    }

    /** 锁航线行；航线不存在返回 404。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Route lockRoute(Long routeId) {
        requireTransaction();
        return routeRepository.findByIdForUpdate(routeId)
                .orElseThrow(() -> new BizException("航线不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
    }

    /** 锁船舶行；船舶不存在返回 404。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Ship lockShip(Long shipId) {
        requireTransaction();
        return shipRepository.findByIdForUpdate(shipId)
                .orElseThrow(() -> new BizException("船舶不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
    }

    /**
     * 兜底断言：直接 new 出来（不走代理）时 MANDATORY 不生效，
     * 脱离事务调用会让 FOR UPDATE 的锁随自动提交消失。
     */
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("ConfigLock 必须在事务内调用");
        }
    }
}
