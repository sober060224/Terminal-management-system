# 文档导航

本目录维护「轮渡码头客运管理系统」的现行契约、口径差异、架构决策记录（ADR）、课程参考资料与历史归档文档。日常启动与测试命令见 [../README.md](../README.md)。

## 现行规范与契约

| 文档 | 说明 |
|---|---|
| [api.md](api.md) | 后端接口契约与响应示例（`verify\verify-api-doc.cmd` 校验依据） |
| [deviations.md](deviations.md) | 实现与课程需求文档之间的 27 条口径差异与状态速查（答辩口径） |

## 架构决策记录（ADR）

| 编号 | 决策主题 | 状态 |
|---|---|---|
| [0001](adr/0001-order-table-renamed.md) | 订单表命名为 `orders` 而非 MySQL 保留字 `order` | 已采纳 |
| [0002](adr/0002-schedule-write-serialization.md) | 班次写操作统一悲观锁与 `schedule → orders → ticket → seat` 锁顺序 | 已采纳 |
| [0003](adr/0003-seat-hold-via-order-id.md) | 座位占用统一依赖 `seat.order_id` 与惰性状态判断（单时钟） | 已采纳 |
| [0004](adr/0004-rebook-without-new-table.md) | 改签通过 `ticket.changed_from_ticket_id` 链表留痕，不建第 9 张表 | 已采纳 |
| [0005](adr/0005-schedule-lifecycle-and-cancel-refund.md) | 班次生命周期与取消全额退票的实施口径 | 已采纳 |
| [0006](adr/0006-logical-delete-for-route-ship-schedule.md) | 航线 / 船舶 / 班次采用逻辑删除 | 已采纳 |
| [0007](adr/0007-ticket-passenger-snapshot.md) | `ticket` 冗余保存下单时刻乘客姓名、证件与手机快照 | 已采纳 |

## 参考资料与历史归档

| 文档 | 说明 |
|---|---|
| [reference/GLOSSARY.md](reference/GLOSSARY.md) | 项目业务术语与统计口径统一表 |
| [reference/数据库实践-需求.html](reference/数据库实践-需求.html) | 课程原始需求规格（V1.0） |
| [archive/PLAN.md](archive/PLAN.md) | 初期实施计划（已归档；保留 `D1`–`D7`、`§0`、`§1`、`§1.1`、`§3`、`§4`、`§5`、`§6`、`§7` 编号供代码注释、ADR 与许可留痕回溯） |

## 其他目录文档

- [../README.md](../README.md)：仓库总览、启动步骤、验收命令与环境变量
- [../prepare-defense-README.md](../prepare-defense-README.md)：根目录答辩前准备脚本使用说明
- [../temporary/README.md](../temporary/README.md)：本地自建 MySQL 数据目录与各模块验收产物说明
