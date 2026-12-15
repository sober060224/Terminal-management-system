package com.gdou.ferry.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 模块二·港口空闲船只视图（docs/api.md §8.7）。
 *
 * <p>只读的调度辅助数据：当前船舶位置由「航线起止港 + 班次时间」推导，
 * 不新增表也不写库；可选的发船/到达时间窗口用来判断某艘船在安排新班次时是否空闲。
 */
public final class PortViews {

    private PortViews() {
    }

    /**
     * 一次调度查询的完整结果。
     *
     * @param asOf      计算位置所用的服务器当前时间
     * @param windowFrom 查询的排班时段起点（未传则为 null）
     * @param windowTo   查询的排班时段终点（未传则为 null）
     * @param ports      各港口（含空闲与不可用船只）
     * @param inTransit  当前在途的船只
     * @param unlocated  没有可推导位置的船只（例如新建后还没排过班次）
     * @param routes     当前有效航线（供地图画连线）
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

    /** 一个港口下的船只分组。 */
    public record PortGroup(
            String port,
            int idleCount,
            List<ShipLocation> idleShips,
            List<ShipLocation> busyShips) {
    }

    /**
     * 一艘船的位置快照。
     *
     * @param locationType     AT_PORT（在港）/ IN_TRANSIT（在途）/ UNLOCATED（未定位）
     * @param port             在港时所在的港口；在途或未定位时为 null
     * @param idle             是否可安排：在港、状态正常、且查询时段内没有重叠班次
     * @param busyReason       不可安排的原因；可安排时为 null
     * @param progressPercent  在途进度 0—100；不在途时为 null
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
            Integer progressPercent) {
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
}
