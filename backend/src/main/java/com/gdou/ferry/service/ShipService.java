package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.PageQuery;
import com.gdou.ferry.dto.AdminForms;
import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.entity.ShipBlockedSeat;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipBlockedSeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 模块二·功能2：船舶管理。
 *
 * <p>前置校验与 {@link RouteService} 同构（需求 2.3-4）：
 * 有未完成班次不许删；只有历史班次也不许物理删（外键会拦），提示改为停用；
 * 已有班次时不许改总座位数（改了就和既有班次的座位表对不上）。
 *
 * <p>并发（PR #8 审阅 P2-2 / P2-3）：编辑、删除、以及「按这艘船排班次」都先锁船舶行，
 * 保证区间重叠判定与座位数读取看到的是同一份最新配置。
 *
 * <p>座位配置（船级不可用座位）：新建/编辑船舶时可把任意座位设为不可用；新建班次触发器和换船重建
 * 都按它生成座位状态。编辑船舶时若增删了不可用座位，会把尚未发船的「待发布 / 售票中」班次的
 * 对应座位同步；若这些座位已经卖出或被锁定则拒绝修改。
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
    private final ShipBlockedSeatRepository blockedSeatRepository;
    private final SeatRepository seatRepository;
    private final SeatGenerator seatGenerator;

    public ShipService(ShipRepository shipRepository,
                       ScheduleRepository scheduleRepository,
                       ConfigLock configLock,
                       ShipBlockedSeatRepository blockedSeatRepository,
                       SeatRepository seatRepository,
                       SeatGenerator seatGenerator) {
        this.shipRepository = shipRepository;
        this.scheduleRepository = scheduleRepository;
        this.configLock = configLock;
        this.blockedSeatRepository = blockedSeatRepository;
        this.seatRepository = seatRepository;
        this.seatGenerator = seatGenerator;
    }

    @Transactional(readOnly = true)
    public PageView<AdminViews.ShipView> search(String name, Integer page, Integer size) {
        Page<Ship> result = shipRepository.search(blankToNull(name), PageQuery.toPageable(page, size));
        List<Long> shipIds = result.getContent().stream().map(Ship::getId).toList();
        Map<Long, List<String>> blockedByShip = new HashMap<>();
        if (!shipIds.isEmpty()) {
            for (ShipBlockedSeat blocked : blockedSeatRepository.findByShipIdInOrderByShipIdAscIdAsc(shipIds)) {
                blockedByShip.computeIfAbsent(blocked.getShipId(), key -> new ArrayList<>()).add(blocked.getSeatNo());
            }
        }
        List<AdminViews.ShipView> items = result.getContent().stream()
                .map(ship -> AdminViews.ShipView.from(ship, blockedByShip.getOrDefault(ship.getId(), List.of())))
                .toList();
        return new PageView<>(result.getTotalElements(), result.getNumber() + 1, result.getSize(), items);
    }

    @Transactional(readOnly = true)
    public AdminViews.ShipView detail(Long id) {
        Ship ship = load(id);
        return AdminViews.ShipView.from(ship, blockedSeats(id));
    }

    @Transactional
    public AdminViews.ShipView create(AdminForms.ShipForm form) {
        if (shipRepository.existsByShipName(form.shipName().trim())) {
            throw new BizException("船舶名称已存在", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        int totalSeats = form.totalSeats() == null ? 0 : form.totalSeats();
        List<String> blocked = normalizeBlockedSeats(form.blockedSeatNos(), totalSeats);
        Ship ship = new Ship();
        apply(ship, form);
        Ship saved = shipRepository.save(ship);
        replaceBlockedSeats(saved.getId(), blocked);
        return AdminViews.ShipView.from(saved, blocked);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminViews.ShipView update(Long id, AdminForms.ShipForm form) {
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

        int oldTotal = ship.getTotalSeats() == null ? 0 : ship.getTotalSeats();
        int newTotal = form.totalSeats() != null ? form.totalSeats() : oldTotal;
        List<String> oldBlocked = blockedSeats(id);
        boolean blockedProvided = form.blockedSeatNos() != null;
        List<String> newBlocked;
        if (blockedProvided) {
            newBlocked = normalizeBlockedSeats(form.blockedSeatNos(), newTotal);
        } else {
            if (!allSeatsWithin(oldBlocked, newTotal)) {
                throw new BizException("已有不可用座位超出新的总座位数，请先在座位图中调整",
                        HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
            }
            newBlocked = oldBlocked;
        }

        syncActiveScheduleSeats(id, oldBlocked, newBlocked);

        apply(ship, form);
        Ship saved = shipRepository.save(ship);
        if (blockedProvided || !newBlocked.equals(oldBlocked)) {
            replaceBlockedSeats(id, newBlocked);
        }
        return AdminViews.ShipView.from(saved, newBlocked);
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

    // ------------------------------------------------------------------ 座位配置

    private List<String> blockedSeats(Long shipId) {
        return blockedSeatRepository.findByShipIdOrderByIdAsc(shipId).stream()
                .map(ShipBlockedSeat::getSeatNo)
                .toList();
    }

    /**
     * 把未完成班次（待发布 / 售票中）的座位状态同步到新的船级配置：
     * 新增不可用座位若已售/锁定则拒绝；未发船班次的可选座位会置为不可用，恢复时再置回可选。
     */
    private void syncActiveScheduleSeats(Long shipId, List<String> oldBlocked, List<String> newBlocked) {
        Set<String> oldSet = new HashSet<>(oldBlocked);
        Set<String> newSet = new HashSet<>(newBlocked);
        Set<String> added = new HashSet<>(newSet);
        added.removeAll(oldSet);
        Set<String> removed = new HashSet<>(oldSet);
        removed.removeAll(newSet);
        if (added.isEmpty() && removed.isEmpty()) {
            return;
        }
        List<Long> scheduleIds = scheduleRepository
                .findByShipIdAndStatusIn(shipId, RouteService.UNFINISHED_STATUSES).stream()
                .map(Schedule::getId)
                .toList();
        if (scheduleIds.isEmpty()) {
            return;
        }
        if (!added.isEmpty()) {
            if (seatRepository.countSeatConflicts(scheduleIds, added) > 0) {
                throw new BizException("存在已售或被锁定的座位，不能设为不可用",
                        HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
            }
            seatRepository.blockSeats(scheduleIds, added);
        }
        if (!removed.isEmpty()) {
            seatRepository.unblockSeats(scheduleIds, removed);
        }
    }

    /** 校验并归一化不可用座位号：格式合法、不重复、不超出总座位数；返回按座号顺序排列的列表。 */
    private List<String> normalizeBlockedSeats(List<String> raw, int totalSeats) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> allSeats = seatGenerator.seatNumbers(totalSeats);
        Set<String> generated = new HashSet<>(allSeats);
        Set<String> normalized = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.isBlank()) {
                throw new BizException("座位号不能为空", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
            }
            String seatNo = value.trim().toUpperCase(Locale.ROOT);
            if (!seatNo.matches("^[A-Z]{1,2}[1-4]$")) {
                throw new BizException("座位号格式不正确：" + seatNo,
                        HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
            }
            if (!normalized.add(seatNo)) {
                throw new BizException("不可用座位重复：" + seatNo,
                        HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
            }
            if (!generated.contains(seatNo)) {
                throw new BizException("座位号超出总座位数：" + seatNo,
                        HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
            }
        }
        return allSeats.stream().filter(normalized::contains).toList();
    }

    private boolean allSeatsWithin(List<String> blocked, int totalSeats) {
        if (blocked.isEmpty()) {
            return true;
        }
        Set<String> generated = new HashSet<>(seatGenerator.seatNumbers(totalSeats));
        return blocked.stream().allMatch(generated::contains);
    }

    private void replaceBlockedSeats(Long shipId, List<String> blocked) {
        blockedSeatRepository.deleteByShipId(shipId);
        if (blocked.isEmpty()) {
            return;
        }
        List<ShipBlockedSeat> rows = blocked.stream().map(seatNo -> {
            ShipBlockedSeat row = new ShipBlockedSeat();
            row.setShipId(shipId);
            row.setSeatNo(seatNo);
            return row;
        }).toList();
        blockedSeatRepository.saveAll(rows);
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
