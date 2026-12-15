package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.PageQuery;
import com.gdou.ferry.dto.AdminForms;
import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 模块二·功能2：船舶管理。
 *
 * <p>前置校验与 {@link RouteService} 同构（需求 2.3-4）：
 * 有未完成班次不许删；只有历史班次也不许物理删（外键会拦），提示改为停用；
 * 已有班次时不许改总座位数（改了就和既有班次的座位表对不上）。
 *
 * <p>并发（PR #8 审阅 P2-2 / P2-3）：编辑、删除、以及「按这艘船排班次」都先锁船舶行，
 * 保证区间重叠判定与座位数读取看到的是同一份最新配置。
 */
@Service
public class ShipService {

    /** 船舶类型的合法取值（需求 2.2 功能2）。 */
    static final List<String> SHIP_TYPES = List.of("普通船", "高速船", "豪华船");

    /** 船舶状态的合法取值。 */
    static final List<String> SHIP_STATUSES = List.of("正常", "维修", "停用");

    private final ShipRepository shipRepository;
    private final ScheduleRepository scheduleRepository;
    private final ConfigLock configLock;

    public ShipService(ShipRepository shipRepository,
                       ScheduleRepository scheduleRepository,
                       ConfigLock configLock) {
        this.shipRepository = shipRepository;
        this.scheduleRepository = scheduleRepository;
        this.configLock = configLock;
    }

    @Transactional(readOnly = true)
    public PageView<AdminViews.ShipView> search(String name, Integer page, Integer size) {
        Page<Ship> result = shipRepository.search(blankToNull(name), PageQuery.toPageable(page, size));
        return new PageView<>(result.getTotalElements(), result.getNumber() + 1, result.getSize(),
                result.getContent().stream().map(AdminViews.ShipView::from).toList());
    }

    @Transactional(readOnly = true)
    public AdminViews.ShipView detail(Long id) {
        return AdminViews.ShipView.from(load(id));
    }

    @Transactional
    public Ship create(AdminForms.ShipForm form) {
        if (shipRepository.existsByShipName(form.shipName().trim())) {
            throw new BizException("船舶名称已存在", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        Ship ship = new Ship();
        apply(ship, form);
        return shipRepository.save(ship);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Ship update(Long id, AdminForms.ShipForm form) {
        Ship ship = configLock.lockShip(id);
        String newName = form.shipName().trim();
        if (!newName.equals(ship.getShipName()) && shipRepository.existsByShipNameAndIdNot(newName, id)) {
            throw new BizException("船舶名称已存在", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (form.totalSeats() != null
                && !form.totalSeats().equals(ship.getTotalSeats())
                && scheduleRepository.existsByShipId(id)) {
            throw new BizException("该船舶已有班次，不能修改总座位数", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        apply(ship, form);
        return shipRepository.save(ship);
    }

    /**
     * 删除船舶：先校验前置条件，再做**逻辑删除**（与 {@link RouteService#delete} 同口径，
     * 需求 2.2 功能2，PR #11 审阅 P1-1）。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        Ship ship = configLock.lockShip(id);
        if (scheduleRepository.countByShipIdAndStatusIn(id, RouteService.UNFINISHED_STATUSES) > 0) {
            throw new BizException("该船舶还有未完成班次，不能删除", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (scheduleRepository.existsByShipId(id)) {
            throw new BizException("该船舶已有历史班次，请将状态改为停用", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        ship.setDeleted(ship.getId());
        shipRepository.save(ship);
    }

    private Ship load(Long id) {
        return shipRepository.findById(id)
                .orElseThrow(() -> new BizException("船舶不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
    }

    private void apply(Ship ship, AdminForms.ShipForm form) {
        ship.setShipName(form.shipName().trim());
        ship.setHomePort(form.homePort().trim());
        if (form.totalSeats() != null) {
            ship.setTotalSeats(form.totalSeats());
        }
        if (form.shipType() != null && !form.shipType().isBlank()) {
            ship.setShipType(form.shipType());
        }
        ship.setDescription(blankToNull(form.description()));
        if (form.status() != null && !form.status().isBlank()) {
            ship.setStatus(form.status());
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
