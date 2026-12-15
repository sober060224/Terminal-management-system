package com.gdou.ferry.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 模块二·港口空闲船只与三端实时航线态势图视图（docs/api.md §8.7）。
 *
 * <p>只读的调度与态势数据：当前船舶位置由「航线起止港 + 班次时间」推导，不新增表也不写库；
 * 管理端保留全量调度与排班时段占用判断，售票员与乘客端通过 {@link LiveMapView} 做严格字段隔离。
 */
public final class PortViews {

    private PortViews() {
    }

    /**
     * 管理员调度查询结果（GET /api/admin/ports/idle-ships）。
     *
     * @param asOf       计算位置所用的服务器当前时间（精确到秒）
     * @param windowFrom 查询的排班时段起点（未传则为 null）
     * @param windowTo   查询的排班时段终点（未传则为 null）
     * @param ports      各港口（含空闲与不可用船只）
     * @param inTransit  当前在途的船只
     * @param unlocated  没有可推导位置的船只（例如新建后还没排过班次）
     * @param routes     全部未删除航线（含停运航线，前端按开关/虚线区分）
     */
    public record PortIdleShipsView(
            LocalDateTime asOf,
            LocalDateTime windowFrom,
            LocalDateTime windowTo,
            List<PortGroup> ports,
            List<ShipLocation> inTransit,
            List<ShipLocation> unlocated,
            List<RouteInfo> routes) {
    }

    /** 一个港口下的船只分组（管理员视角）。 */
    public record PortGroup(
            String port,
            int idleCount,
            List<ShipLocation> idleShips,
            List<ShipLocation> busyShips) {
    }

    /**
     * 一艘船的位置快照（管理员视角）。
     *
     * @param locationType    AT_PORT（在港）/ IN_TRANSIT（在途）/ UNLOCATED（未定位）
     * @param port            在港时所在的港口；在途或未定位时为 null
     * @param idle            是否可安排：非在途（AT_PORT 或 UNLOCATED）、船舶状态正常、且查询时段内没有重叠班次
     * @param busyReason      不可安排的原因；可安排时为 null
     * @param progressPercent 在途进度 0—100；不在途时为 null
     * @param scheduleId      关联的在途或参考班次 ID；无参考班次时为 null
     */
    public record ShipLocation(
            Long id,
            String shipName,
            String shipType,
            Integer totalSeats,
            String status,
            String locationType,
            String port,
            boolean idle,
            String busyReason,
            Long routeId,
            String routeName,
            String startPort,
            String endPort,
            LocalDateTime departTime,
            LocalDateTime arriveTime,
            Integer progressPercent,
            Long scheduleId) {
    }

    /** 地图连线用的轻量航线信息。 */
    public record RouteInfo(
            Long id,
            String routeName,
            String startPort,
            String endPort,
            Integer durationMin,
            String status) {
    }

    /**
     * 乘客 / 售票员三端分权实时航线态势图（GET /api/ports/map、GET /api/seller/ports/map）。
     *
     * <p>仅包含正常运营航线与正常运营船舶，不暴露停运航线、维修/停用船、未定位船、内部 busyReason 与草稿班次。
     *
     * @param scope     视角标识：PASSENGER / SELLER
     * @param asOf      服务器当前时间（精确到秒）
     * @param ports     运营港口概况（含在泊正常船只与近期可售班次）
     * @param inTransit 当前在途船只（含实时进度与预计到达时间）
     * @param routes    正常运营航线列表
     */
    public record LiveMapView(
            String scope,
            LocalDateTime asOf,
            List<LivePortGroup> ports,
            List<LiveTransitShip> inTransit,
            List<RouteInfo> routes) {
    }

    /** 单个运营港口的态势分组（乘客/售票员视角）。 */
    public record LivePortGroup(
            String port,
            int dockedCount,
            List<LiveDockedShip> dockedShips,
            int upcomingCount,
            List<LiveUpcomingSchedule> upcomingSchedules) {
    }

    /** 停泊在港的正常运营船舶。 */
    public record LiveDockedShip(
            Long shipId,
            String shipName,
            String shipType,
            Integer totalSeats,
            Long nextScheduleId,
            String nextRouteName,
            LocalDateTime nextDepartTime) {
    }

    /**
     * 当前正在航线上的船只。
     * 乘客视角下 {@code soldSeats}/{@code remainingSeats}/{@code checkedInCount} 均为 null；
     * 售票员视角下填充实时已售、余票与已检票数。
     */
    public record LiveTransitShip(
            Long scheduleId,
            Long shipId,
            String shipName,
            String shipType,
            Integer totalSeats,
            Long routeId,
            String routeName,
            String startPort,
            String endPort,
            LocalDateTime departTime,
            LocalDateTime arriveTime,
            int progressPercent,
            String scheduleStatus,
            Long soldSeats,
            Long remainingSeats,
            Long checkedInCount) {
    }

    /**
     * 港口近期可售班次。
     * 乘客视角下 {@code soldSeats}/{@code checkedInCount} 为 null，保留 {@code price} 与 {@code remainingSeats}；
     * 售票员视角下同时返回已售与已检票数。
     */
    public record LiveUpcomingSchedule(
            Long scheduleId,
            Long routeId,
            String routeName,
            String startPort,
            String endPort,
            Long shipId,
            String shipName,
            LocalDateTime departTime,
            LocalDateTime arriveTime,
            BigDecimal price,
            Integer totalSeats,
            Long soldSeats,
            Long remainingSeats,
            Long checkedInCount) {
    }
}
