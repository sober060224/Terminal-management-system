package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.dto.AdminForms;
import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.entity.ShipBlockedSeat;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipBlockedSeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 船舶座位配置（船级不可用座位）单测。
 */
@ExtendWith(MockitoExtension.class)
class ShipServiceSeatConfigTest {

    @Mock
    private ShipRepository shipRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private ConfigLock configLock;
    @Mock
    private ShipBlockedSeatRepository blockedSeatRepository;
    @Mock
    private SeatRepository seatRepository;

    private ShipService service;

    @BeforeEach
    void setUp() {
        service = new ShipService(shipRepository, scheduleRepository, configLock,
                blockedSeatRepository, seatRepository, new SeatGenerator(null, null));
    }

    @Test
    void 新建船舶保存不可用座位并按座号排序返回() {
        when(shipRepository.existsByShipName("新船")).thenReturn(false);
        when(shipRepository.save(any(Ship.class))).thenAnswer(invocation -> {
            Ship ship = invocation.getArgument(0);
            ship.setId(5L);
            return ship;
        });
        when(blockedSeatRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        AdminViews.ShipView view = service.create(form("新船", 8, List.of("B2", "A1")));

        assertEquals(List.of("A1", "B2"), view.blockedSeatNos());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ShipBlockedSeat>> captor = ArgumentCaptor.forClass(List.class);
        verify(blockedSeatRepository).saveAll(captor.capture());
        assertEquals(List.of("A1", "B2"),
                captor.getValue().stream().map(ShipBlockedSeat::getSeatNo).toList());
        assertTrue(captor.getValue().stream().allMatch(row -> row.getShipId() == 5L));
    }

    @Test
    void 新建船舶座位号超出总座位数返回400() {
        when(shipRepository.existsByShipName("新船")).thenReturn(false);

        BizException e = assertThrows(BizException.class,
                () -> service.create(form("新船", 4, List.of("B2"))));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals("座位号超出总座位数：B2", e.getMessage());
        verify(shipRepository, never()).save(any(Ship.class));
    }

    @Test
    void 新建船舶不可用座位重复返回400() {
        when(shipRepository.existsByShipName("新船")).thenReturn(false);

        BizException e = assertThrows(BizException.class,
                () -> service.create(form("新船", 4, List.of("A1", "A1"))));

        assertEquals("不可用座位重复：A1", e.getMessage());
    }

    @Test
    void 编辑船舶把已售座位设为不可用返回409() {
        Ship ship = ship();
        when(configLock.lockShip(1L)).thenReturn(ship);
        when(blockedSeatRepository.findByShipIdOrderByIdAsc(1L)).thenReturn(List.of());
        when(scheduleRepository.findByShipIdAndStatusIn(1L, List.of("待发布", "售票中")))
                .thenReturn(List.of(schedule(10L, 1L)));
        when(seatRepository.countSeatConflicts(List.of(10L), Set.of("A1"))).thenReturn(1L);

        BizException e = assertThrows(BizException.class,
                () -> service.update(1L, form("粤港01", 4, List.of("A1"))));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals("存在已售或被锁定的座位，不能设为不可用", e.getMessage());
        verify(seatRepository, never()).blockSeats(anyList(), any());
        verify(shipRepository, never()).save(any(Ship.class));
    }

    @Test
    void 编辑船舶新增不可用座位会同步未完成班次() {
        Ship ship = ship();
        when(configLock.lockShip(1L)).thenReturn(ship);
        when(blockedSeatRepository.findByShipIdOrderByIdAsc(1L)).thenReturn(List.of());
        when(scheduleRepository.findByShipIdAndStatusIn(1L, List.of("待发布", "售票中")))
                .thenReturn(List.of(schedule(10L, 1L)));
        when(seatRepository.countSeatConflicts(List.of(10L), Set.of("A2"))).thenReturn(0L);
        when(shipRepository.save(any(Ship.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(blockedSeatRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        AdminViews.ShipView view = service.update(1L, form("粤港01", 4, List.of("A2")));

        verify(seatRepository).blockSeats(List.of(10L), Set.of("A2"));
        assertEquals(List.of("A2"), view.blockedSeatNos());
    }

    @Test
    void 编辑船舶恢复可用座位会同步未完成班次() {
        Ship ship = ship();
        stubBlockedRow(1L, "A1");
        when(configLock.lockShip(1L)).thenReturn(ship);
        when(blockedSeatRepository.findByShipIdOrderByIdAsc(1L))
                .thenReturn(List.of(blockedRow(1L, "A1")));
        when(scheduleRepository.findByShipIdAndStatusIn(1L, List.of("待发布", "售票中")))
                .thenReturn(List.of(schedule(10L, 1L)));
        when(shipRepository.save(any(Ship.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminViews.ShipView view = service.update(1L, form("粤港01", 4, List.of()));

        verify(seatRepository).unblockSeats(List.of(10L), Set.of("A1"));
        assertEquals(List.of(), view.blockedSeatNos());
        verify(blockedSeatRepository).deleteByShipId(1L);
    }

    @Test
    void 不传blockedSeatNos时保持原配置() {
        Ship ship = ship();
        when(configLock.lockShip(1L)).thenReturn(ship);
        when(blockedSeatRepository.findByShipIdOrderByIdAsc(1L))
                .thenReturn(List.of(blockedRow(1L, "A1")));
        when(shipRepository.save(any(Ship.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminForms.ShipForm form = new AdminForms.ShipForm(
                "粤港01", "广州港", 4, "高速船", null, "正常", null);
        AdminViews.ShipView view = service.update(1L, form);

        assertEquals(List.of("A1"), view.blockedSeatNos());
        verify(blockedSeatRepository, never()).deleteByShipId(any());
        verify(seatRepository, never()).blockSeats(anyList(), any());
    }

    @Test
    void 已有不可用座位超出新总座位数且未传配置时返回400() {
        Ship ship = ship();
        when(configLock.lockShip(1L)).thenReturn(ship);
        when(blockedSeatRepository.findByShipIdOrderByIdAsc(1L))
                .thenReturn(List.of(blockedRow(1L, "A4")));
        when(scheduleRepository.existsByShipId(1L)).thenReturn(false);

        AdminForms.ShipForm form = new AdminForms.ShipForm(
                "粤港01", "广州港", 2, "高速船", null, "正常", null);
        BizException e = assertThrows(BizException.class, () -> service.update(1L, form));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals("已有不可用座位超出新的总座位数，请先在座位图中调整", e.getMessage());
    }

    // ------------------------------------------------------------------ 工具

    private void stubBlockedRow(Long shipId, String seatNo) {
        when(blockedSeatRepository.findByShipIdOrderByIdAsc(shipId))
                .thenReturn(List.of(blockedRow(shipId, seatNo)));
    }

    private static AdminForms.ShipForm form(String name, int totalSeats, List<String> blocked) {
        return new AdminForms.ShipForm(name, "广州港", totalSeats, "高速船", null, "正常", blocked);
    }

    private static Ship ship() {
        Ship ship = new Ship();
        ship.setId(1L);
        ship.setShipName("粤港01");
        ship.setHomePort("广州港");
        ship.setTotalSeats(4);
        ship.setShipType("高速船");
        ship.setStatus("正常");
        return ship;
    }

    private static ShipBlockedSeat blockedRow(Long shipId, String seatNo) {
        ShipBlockedSeat row = new ShipBlockedSeat();
        row.setShipId(shipId);
        row.setSeatNo(seatNo);
        return row;
    }

    private static Schedule schedule(Long id, Long shipId) {
        Schedule schedule = new Schedule();
        schedule.setId(id);
        schedule.setShipId(shipId);
        return schedule;
    }
}
