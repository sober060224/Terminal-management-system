# temporary/

本目录存放**可复现的本地运行环境与验收产物**，内容不进版本库（`.gitignore` 仅放行本文件）。目录路径相对仓库根固定，脚本执行不会污染仓库外的目录。

| 路径 | 内容 | 生成方式 |
|---|---|---|
| `mysql-local/data/` | 仓库内自建 MySQL 实例的数据目录（固定端口 `3307`） | 首次运行 `start.cmd` 前手动执行 `mysqld --initialize-insecure --datadir=temporary\mysql-local\data` |
| `ferry-db.port` | 当前自建 MySQL 监听端口号（`3307`） | `start.cmd` 启动时自动写入，`demo-seed.cmd` 与各验收脚本按此对齐 |
| `dbpractice-m0/` | M0 / 数据库 / 接口文档验收日志 | `verify\verify-db.cmd`、`verify\verify-api-doc.cmd`、`verify\verify-m0.cmd`、`verify\verify-m0-browser.cmd` |
| `dbpractice-m1b/` | M1b 接口与浏览器验收日志及截图 | `verify\verify-m1b.cmd`、`verify\verify-m1b-browser.cmd` |
| `dbpractice-m2/` | M2 接口与浏览器验收日志及截图 | `verify\verify-m2.cmd`、`verify\verify-m2-browser.cmd` |
| `dbpractice-m3/` | M3 接口与浏览器验收日志、截图（`shots/`）、`fixture.json` | `verify\verify-m3.cmd`、`verify\verify-m3-browser.cmd` |
| `dbpractice-m4/` | M4 接口与浏览器验收日志、截图（`shots/`） | `verify\verify-m4.cmd`、`verify\verify-m4-browser.cmd` |
| `dbpractice-m5/` | M5 接口与浏览器验收日志、截图（`shots/`） | `verify\verify-m5.cmd`、`verify\verify-m5-browser.cmd` |
| `gh-msg/` | 本地临时 GitHub Issue / PR / Review 正文文件（UTF-8 无 BOM、LF） | 使用 `gh -F` / `--body-file` 时临时写入 |

## 常用重建流程

```cmd
REM 1. 启动自建 MySQL（固定 3307，不连 3306）与后端（8089）
start.cmd

REM 2. 首次或重置时导入 database.sql（root 空密码时去掉 -p）
mysql -u root -p -P 3307 --default-character-set=utf8mb4 < database.sql

REM 3. 填充演示数据并按需跑验收脚本（默认读取 temporary\ferry-db.port）
demo-seed.cmd
verify\verify-db.cmd
verify\verify-m5.cmd
verify\verify-m5-browser.cmd
```

常用覆盖变量：`FERRY_MYSQL_HOME`、`FERRY_MYSQL_BIN`、`MYSQL_DATA_DIR`、`DB_PORT`、`FERRY_ARTIFACTS`、`FERRY_CHROME` / `CHROME_PATH`、`FERRY_BASE`（说明见 [../README.md](../README.md)）。删除本目录下生成的产物后重新运行对应脚本即可重建。
