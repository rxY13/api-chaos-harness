# api-chaos-harness

[![回归测试](https://github.com/rxY13/api-chaos-harness/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/rxY13/api-chaos-harness/actions/workflows/ci.yml)

**多步状态机契约、并发不变量校验与边界值回归测试工作台**。以 10 件库存为起点，验证订单审批能否抵抗重复提交、保持库存守恒，并给出可离线查看的断言明细。

仅用于内置本机模拟业务。服务绑定 `127.0.0.1`，Java 仅请求自身端口的固定路由，CLI 使用数字回环地址。两端均不跟随重定向，不接受外部目标 URL。

[单文件报告样例](docs/report.html) · [实测与复现](docs/BENCHMARK.md) · [边界用例](src/main/resources/suite-bva.json)

## 快速运行

使用 JDK 21、Maven 3.9、Python 3.11 或 3.13。在仓库根目录执行以下命令。

```sh
mvn verify
java -jar target/api-chaos-harness-1.0.0.jar
```

打开 [本机控制台](http://127.0.0.1:18621/)，选择 3 件，点击「运行回归」。六步流程应剩 7 件。并发组使用独立库存，预期剩 1 件。下载报告后可断网打开。另开终端进行批量复核。

```sh
python -X utf8 cli/regress.py
python -X utf8 cli/benchmark.py
python -X utf8 -m pip install pytest==8.3.4
python -X utf8 -m pytest -q cli
```

CLI 默认测试 1、5、10 件，可指定 `--low 3 --high 3`。失败时返回非零退出码，已收到的失败报告只保存数值摘要到 `snapshots/`。如更换本地服务端口，同步设置环境变量 `FIXTURE_PORT`。停止服务后运行 `python -X utf8 cli/e2e.py` 可自动启动打包程序、执行三组回归并关闭子进程。

## 架构与断言

```mermaid
flowchart LR
  UI[浏览器 / Python CLI] --> R[Runs 回归编排]
  R --> S[状态机与边界用例]
  R --> C[ConcurrentSuite 并发审批]
  S --> L[LocalApi 回环 HTTP]
  C --> L
  L --> O[Orders 会话库存]
  R --> D[Sanitizer 脱敏与差异]
  D --> DB[(H2 / PostgreSQL)]
  DB --> H[历史记录与离线 HTML]
```

| 分组 | 通过条件 |
|---|---|
| [六步契约](src/main/resources/suite.json) | 初始化、拒绝 0 和 11 件、建单、审批、拒绝重复审批。逐步检查状态码、响应头、字段类型和值、耗时 |
| 17 项边界用例 | 缺省、空值、类型、上下界、16 和 17 个 Unicode 码点、格式字符、未建单审批 |
| 同一订单 | 4 个线程通过栅栏，1 次 200、3 次 409，只扣 3 件 |
| 多订单 | 4 笔各 3 件，每笔请求两次。3 笔成功、1 笔待审，售出 9 件，剩余 1 件 |
| 会话隔离 | 另一模拟会话使用本轮令牌查询应返回 403 |

每次只允许一轮回归，重入返回 409。单会话最多 100 笔订单。请求体上限 4 KiB，Java 与 Python 回归客户端响应上限 256 KiB。失败时展开报告查看请求摘要、响应领域字段和差异。敏感键递归替换为 `[REDACTED]`，不记录原始 Cookie 和令牌。

## 数据与验收

`POST /runs` 接收 `{"units":3}` 并返回报告及数据库自增编号。默认写入 H2 文件 `data/history.mv.db`。订单只在会话中存在。`GET /runs` 读取最近 30 条并跳过无法解析的记录，`GET /report/{id}` 可导出更早的记录。

JUnit 使用随机回环端口，默认内存 H2。使用 PostgreSQL 时先准备独立测试库，测试会写入样例数据。PowerShell 示例用本机测试角色，按实际环境调整。

```powershell
$env:TEST_DB = 'jdbc:postgresql://127.0.0.1:18639/ach_d41?user=ach41&connectTimeout=3&socketTimeout=5'
mvn verify
Remove-Item Env:TEST_DB
```

| 本地验证 | 结果 |
|---|---|
| JUnit 5 · H2 / PostgreSQL 17.12 | 各 49 项，0 失败，0 跳过 |
| pytest · Python 3.13 | 40 项，0 失败，0 跳过 |
| 打包 JAR + CLI | 3 组通过 |
| 无头 Chrome | 在线控制台、离线报告通过 |
| 多单审批 240 次 | 314.21 次/秒，P50 / P95 / P99 为 10.58 / 35.88 / 55.16 ms |

[CI](.github/workflows/ci.yml) 在 Ubuntu 和 Windows 上组合 Python 3.11、3.13，运行 JUnit、pytest 与打包后 CLI 回归。另有 Ubuntu PostgreSQL 任务。

图表使用随包提供的 Apache ECharts 5.6.0，见[许可证](docs/ECharts-LICENSE.txt)与[声明](docs/ECharts-NOTICE.txt)。
