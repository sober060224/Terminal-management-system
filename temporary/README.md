# temporary/

本目录保存被 Git 忽略、可在本地重建的运行状态；唯一受跟踪文件是本说明。清理或重建前先执行根目录 `stop.cmd`，并确认 `8089` 与 `3307` 已释放。

## 固定保留

| 路径 | 说明 |
|---|---|
| `mysql-local/data/` | 仓库独立 MySQL `3307` 数据目录，包含本地演示库，不得作为普通临时文件删除 |
| `README.md` | 本说明，受 Git 跟踪 |

## 可再生内容

其余条目都属于可复现的本地状态，可按需整体清理：`gh-msg/` 中的长正文镜像、`dbpractice-*/` 验收日志与截图、临时冒烟脚本、`ferry-db.port` 以及一次性人工脚本。清理这些内容不会影响数据库数据或受跟踪文档。

## 启动与停止

按根目录说明完成前端构建和环境准备后，在仓库根目录执行：

```powershell
.\start.cmd
```

脚本启动仓库独立 MySQL `3307` 与后端 `8089`。停止服务：

```powershell
pwsh -NoLogo -NoProfile -File .\stop.cmd
```

完整验证命令、Edge `CHROME_PATH` 配置与当前基线见 [../README.md](../README.md)。
