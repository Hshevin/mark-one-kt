# 桌面兼容性与性能验收

[命令入口](../tools/validation/validate.py)只依赖 Python 3.9+ 标准库。构建需要 Git、JDK 21 和[对应平台的工具链](../README.md#运行示例)。运行需要可见的桌面会话。本地必须能读取基线 `8b6d69c1af776b1b24c5153f9ba6275e4266634b` 和候选提交。只对信任的提交及其构建产物运行这些命令。

## 在实机上验证一个提交

先提交要测的框架变更。工具从 Git 导出指定版本，忽略框架的未提交改动。两个版本使用当前目录的[同一套探针](../checks/validation)，以及从基线提取的完整 [Kotlin 消费端](../checks/consumer)、[设计系统消费端](../checks/design)和 GTK C 编译用例。每个消费者都单独执行自己的 Gradle 构建，通过公开坐标使用被测框架。无须发布。

每次选择新的结果目录。三个系统分别运行，保持电源模式、显示器、缩放、字体、窗口管理器和其他负载稳定。会打开并自动关闭多次窗口，期间不要操作探针或切换前台应用。给每台计算机指定稳定的非敏感标签。

```sh
# macOS ARM64。Linux x64 将 T 改为 linuxX64，机器名换成该 Linux 设备。
V=tools/validation/validate.py
BASE=8b6d69c1af776b1b24c5153f9ba6275e4266634b
NEW=$(git rev-parse HEAD)
T=macosArm64
D=$(mktemp -d "${TMPDIR:-/tmp}/marki-accept.XXXXXXXX")
python3 -B "$V" build --ref "$BASE" --target "$T" --out "$D/base"
python3 -B "$V" build --ref "$NEW" --target "$T" --out "$D/new"
python3 -B "$V" run "$D/new/$T" --baseline "$D/base/$T" --kind physical --machine mac-lab-1 --out "$D/pair"
```

```powershell
# Windows x64。选择短路径以便 Kotlin/Native 展开工具链。
$V = "tools/validation/validate.py"
$BASE = "8b6d69c1af776b1b24c5153f9ba6275e4266634b"
$NEW = git rev-parse HEAD
$D = "C:\tmp\marki-" + [guid]::NewGuid().ToString("N").Substring(0,8)
py -3 -B $V build --ref $BASE --target mingwX64 --out "$D\base"
if ($LASTEXITCODE) { throw "baseline build failed" }
py -3 -B $V build --ref $NEW --target mingwX64 --out "$D\new"
if ($LASTEXITCODE) { throw "candidate build failed" }
py -3 -B $V run "$D\new\mingwX64" --baseline "$D\base\mingwX64" --kind physical --machine win-lab-1 --out "$D\pair"
```

- 私有工具链和 Gradle 用户目录默认放在输出目录的同级 `validation-cache`。可显式传入 `--cache`。每次导出使用新的项目缓存和临时目录，禁用 Gradle 构建缓存，限制为两个工作线程和 3 GiB Java 堆。首次联网准备依赖，之后可加 `--offline`。离线构建前须已有完整的 Wrapper、依赖和 Kotlin/Native 工具链。
- 只建立基线可省略 `--baseline`。单次运行仍检查交互和进程退出码。要判断回归，请传入基线或用 `compare` 对照另一份匹配报告。相同产物可传给两端做重复性对照。默认每端 7 个独立样本。配对至少 5 个，单次冒烟可传 `--samples 1`。
- `build` 自动识别 `RasterImage.fromNative` 和 `OffscreenBuffer`。集成时可加 `--tiles` 强制要求图像入口和可更新缓冲区。旧版只编译窗口与合成输入对照。缺少可更新缓冲区的中间版不记录条带和整面重绘时间。
- 可以复制整个目标目录到对应桌面运行。保留可执行权限，另带上 `tools/validation`。运行前校验可执行文件和 API 清单的 SHA-256。链接环境记录在 `link`，运行环境单独记录在 `runtime`。交叉链接本身不提供运行证据。

## 同时验收绘图和数据控件

跨版本对照保留旧版消费端。新版本另行构建[绘图示例](drawing.md#运行示例)、[图块示例](tiles.md)、[表格与树](design/data.md)及[模态输入用例](../CONTRIBUTING.md#独立窗口的模态字段)。运行 `./marki check`，用 `./marki inspect Table --row 100000 --width 340 --height 440 --theme dark --scale 1.25 --json` 核对 `data.layoutCells` 和 `data.labels`。未编辑时，两个值应等于可见单元格数。行读取数可包含读屏所需的邻行。核心测试 `DataViewportTest` 会在 100 万行、1 万列的模型上检查布局、测量和绘制次数。

跨版本基线若还没有图像接口，首次测到的图块数据会列入 `new_baselines`。要比较图块变化，应再用 `compare` 比较同一环境中两个已有图像接口的版本。单独保留这些结果，避免把缺少对应指标的旧版当作零耗时。

## 汇总与重放

将三个系统生成的整个 `pair` 目录分别收集到 `tmp/accept/mac`、`tmp/accept/linux` 和 `tmp/accept/windows`。以下示例在仓库根目录运行。

```sh
python3 -B tools/validation/validate.py matrix --ref "$(git rev-parse HEAD)" \
  tmp/accept/mac tmp/accept/linux tmp/accept/windows --out tmp/accept/review
python3 -B tools/validation/validate.py compare tmp/accept/mac/baseline tmp/accept/mac/candidate --out tmp/accept/replay
python3 -B tools/validation/validate.py api "$D/base/$T" "$D/new/$T" --out "$D/api-review"
python3 -B -m unittest discover -s tools/validation -v
```

`matrix` 从各端报告重新判定。只接受同一候选完整 SHA、固定基线、相同探针和匹配架构的三份实机配对。缺失系统列入 `missing`。虚拟机使用 `--kind vm`，Wine 使用 `--kind wine`，两者列入 `other`。脚本会拒绝架构不符或识别到虚拟硬件、Rosetta、Wine、容器或 Xvfb 的实机声明。识别存在盲区，`physical` 需要操作者确认确为物理设备和真实显示会话。

| 结果 | 查看内容 |
| --- | --- |
| `build.json` 和 `logs/` | 构建主机、提交、消费者 Git 树、实际命令和退出码，包含原始 KLIB 转储及编译诊断 |
| `<target>/artifact.json` 和 `api.json` | 目标、编译器、探针及二进制指纹，按平台排序的 ABI、Kotlin 源码接口及公开 C 头文件声明 |
| `pair/{baseline,candidate}/report.json` 和同目录日志 | 运行主机、窗口尺寸、缩放、测试数和失败名称、操作计数、每个进程的 CPU 与内存、逐帧原始纳秒值 |
| `pair/result.json` | 两端中位数与中位绝对偏差、绝对和百分比差异、阈值、回归项、首次出现的指标、同版本图像入口和局部重绘对照 |

退出码 0 表示所选步骤通过，1 表示构建、测试、采样、兼容性或回归检查失败，2 表示参数或环境无效、两份数据不可比或实机矩阵缺项。即使框架测试失败，也继续运行独立消费端和探针。两端相同的失败会在 `persisting` 中单列，任何未通过的测试都保留失败状态。不要用新一轮成功覆盖旧日志。

## 判定范围

[接口检查](../tools/validation/api.py)读取每个目标的 `klib dump-abi -signature-version 2` 和 `dump-metadata`。ABI 记录包括带所有者的符号、类型和编译器生成的成员。元数据补充命名参数、默认参数是否存在、可见性、受保护成员、类型别名和枚举顺序。只收集公开可达类型的成员。两组记录有重叠，不能相加作为接口数。

`added` 列出新增记录。既有记录消失或变更进入 `removed_or_changed`，旧类型新增抽象成员或封闭类型、枚举增加分支进入 `risky_additions`。两类都要求复核并使检查失败。纯新增通常通过。严格签名比较可能报告仍兼容的改动，也不能穷举重载歧义、注解、默认表达式或内联实现的行为变化。C 清单覆盖现有头文件的静态内联签名和结构体，Linux 另用 `-Werror` 编译旧 GTK 宿主及 AT-SPI 客户端。独立消费者验证旧源码重新编译、链接和运行，未验证预编译第三方 KLIB 的所有组合。

框架测试和两套冻结的消费程序为 Debug 构建。[Release 探针](../checks/validation/src/probe/Probe.kt)还编译旧式 `Canvas` 和 `Scene` 子类。它打开默认固定布局，先测 360 × 480 窄窗，后测 768 × 512 标准窗口。使用合成的 AppKit 响应器事件、GTK 控件事件和 Win32 客户区消息操作自己的原生窗口。文字通过 NSTextView、GtkEntry 或 EDIT 的原生编辑接口写入，核对 MarkI 回调和字段值。检查拖动后 Esc 取消且未提交、按钮单击、F6 / Tab / 空格 / Esc、Tab 进入原生编辑器、原生文字变更和退出编辑、深色外观、读屏名称、长文本列表选中、关闭恰好一次。真实输入法、外接设备、跨屏移动和读屏软件实际播报仍需额外验证。

- 首帧从探针进入窗口场景开始，到首次 `WindowContent.paint` 中场景绘制与控件描述完成为止。排除进程加载、检查结果输出和合成器上屏时间。
- 10 万行虚拟列表每条原生滚轮消息移动 36 个逻辑单位，核对首行和偏移。等待这一行的绘制回调后才发下一个事件。每端先丢弃一个预热进程，每个被测进程再跳过前 12 帧，保留 96 帧。分别计算事件发出至绘制完成、相邻完成时刻间隔、绘制回调本身的耗时。P95 用升序第 92 个值。回调频率不等于显示器帧率。
- 时间用单调时钟，进程 CPU 用用户态加内核态。macOS 和 Linux 使用 `getrusage`，驻留量分别使用 Mach 和 `/proc/self/statm`。Windows 使用 `GetProcessTimes` 和 `GetProcessMemoryInfo`。短阶段可能低于系统 CPU 计时分辨率。峰值是进程从启动至该阶段的高水位，不能单独证明泄漏。图块程序在全部计时完成并记录峰值后，额外记录一次主动回收前后的驻留量。

先在进程内计算每项指标，跨进程取中位数。配对顺序逐轮交换。只有候选值超过基线加上「相对增量与绝对增量中的较大者」才判为变慢。绝对量用于限制短时抖动，相对量用于保留不同设备的成本比例。这些是初始排查阈值，未承诺在任意机器上达到某一性能水平。

| 指标 | 相对增量 | 绝对增量 |
| --- | ---: | ---: |
| 首帧 | 25% | 20 ms |
| 滚轮至绘制完成 P95、完成间隔 P95 | 20% | 2 ms |
| 绘制时间 P95 | 30% | 0.5 ms |
| 每个滚动帧所用进程 CPU | 25% | 0.25 ms |
| 窗口峰值、图像显示和重绘阶段峰值 | 15% | 8 MiB |
| 生成一块图像 | 25% | 4 ms |
| 每次平移、缩放、条带重绘 | 25% | 0.5 ms |
| 每次整面重绘 | 25% | 1 ms |

只比较相同运行环境、工具链、探针、尺寸、缩放、样本数下已有的指标。新功能第一次记录在 `new_baselines`，后续用具有该接口的提交再做配对。输入生成对照、同版本入口差异、CPU 分阶段明细和回收后驻留量用来解释结果。出现可疑差异时，保留原报告，在稳定负载下用新目录复验。

## 大图块与局部重绘

[合成输入](../checks/validation/src/probe/Inputs.kt)固定为 2048² 的不对称色块。每行 8192 字节像素和 64 字节填充。BGRX 的 X 字节随坐标变化，含零。预乘 BGRA 使用 0、85、170、255 四个透明度。全程使用通用像素和图形接口，不需要文档、PDFium、应用源码或网络服务。

1. `inputs` 只测原生生产和转直通 RGBA。`rgba` 再调用 `fromRgba`。`native` 直接填充 `fromNative` 借出的框架缓冲区。每条路径使用独立进程。总生成时间包含分配、生产、必要转换和导入。分阶段时间已包含在总时间内。
2. [复用测试](../checks/validation/src/tiles/Tiles.kt)对同一张图记录首次显示，再做原尺寸平移、缩至一半、放大两倍各 24 次。移动源矩形，输出到新的 768 × 512 离屏目标。每阶段结束后才读回校验。新修订就绪后关闭旧图，核对旧帧仍可绘制、邻近像素保留和两次导入均已关闭。
3. [重绘测试](../checks/validation/src/retained/Repaint.kt)使用两个等大的 2048² `OffscreenBuffer`。初始内容相同。同一标记在 2048 × 64 条带内移动，分别执行 8 次 `paint(dirty)` 和 8 次整面 `paint`。通过 `finish()` 交出所有权，计时外逐字节比较两张图的全部 16 MiB RGBA。另测小块覆盖后的透明像素和半透明叠层。
4. 每块有效像素为 16 MiB，带填充的生产缓冲区为 16.125 MiB。`caller_conversion_bytes_per_tile` 仅计算调用端转换所写字节，转 RGBA 为 16 MiB，直接填充为 0。它不包含输入写入、读取、框架内部预乘、原地更新 X、平台上传或最终校验。条带与整面的逻辑像素量分别为 0.5 MiB 和 16 MiB。进程最终峰值含两次用于校验的 16 MiB 读回，显示与重绘门槛使用读回前分别记录的峰值。硬件带宽与实际平台复制次数未采集。用实际墙钟、CPU 和驻留量评估收益。

## 补充环境

Mac 上可以一次交叉链接三个目标。将前面两条 `build` 的单目标参数替换成 `--target macosArm64 linuxX64 mingwX64 --linux-sysroot /absolute/path/to/linux-sdk`。在对应桌面分别运行。

已有内部 VZ 只读模板时，可选用[客机脚本](../tools/validation/vz.sh)。它将静态内核、启动镜像、Debian 归档和 Wine 测试辅助文件复制到新目录，只挂载本次副本。以模板中的 Xvfb、Rosetta 和 Wine 11 为补充对照。模板未随仓库分发。其他 Linux 虚拟机可以直接对目标产物执行 `run --kind vm`，Wine 环境使用 `run --kind wine`。

```sh
tools/validation/vz.sh "$TEMPLATE" linuxX64 "$D/base" "$D/new" "$D/debian" 5
tools/validation/vz.sh "$TEMPLATE" mingwX64 "$D/base" "$D/new" "$D/wine" 5
```

## 失败对照

用加入动态标签前的真实历史提交验证删除检测。下面第一次构建应因冻结的消费端引用 `TabStrip` 等符号而失败。框架的 API 清单已先写出，第二条命令仍应列出缺失声明并返回 1。只想快速提取 API 时可给 `build` 加 `--api-only`，这种产物不能送入 `run`。

```sh
python3 -B "$V" build --ref 17c683510271e427fe2b7300287b057321092f18 --target "$T" --out "$D/older"
python3 -B "$V" api "$D/base/$T" "$D/older/$T" --out "$D/breaking"
```

## 首次实测

2026-12-28 在 Mac17,14（Apple M5 Max，18 个逻辑核心，48 GiB，macOS 27.3.1 26C91）上用 JDK 21.0.13.1、Gradle 8.13 和 Kotlin/Native 2.2.21 构建。基线为 `8b6d69c1af776b1b24c5153f9ba6275e4266634b`。候选为绘图分支的中间提交 `fc8b2d3cd3a3fb0a55f7cd86a0f278e0c48a8c31`。集成版仍须对自己的提交运行上述命令。

三个目标都已链接。每个目标各新增 132 条 ABI 记录和 120 条 Kotlin 记录。未发现删除、变更或高风险新增，14 条 C 声明未变。历史失败对照在 macOS 检出 100 条 ABI 和 103 条 Kotlin 缺失记录，冻结的消费端因 `TabStrip` 等符号缺失而编译失败。

| 运行环境 | 基线用例 | 绘图版用例 | 实机状态 |
| --- | ---: | ---: | --- |
| macOS ARM64 本机 AppKit | 237/237 | 259/259 | 通过 |
| Linux x64 交叉链接，Debian VZ 客机内 Rosetta 与 Xvfb | 201/201 | 223/223 | 缺 Linux x64 实机 |
| Windows x64 交叉链接，同一客机配置内 Wine 11.0 | 219/221 | 242/244 | 缺 Windows x64 实机 |

两套客机均使用 Debian 内核 6.1.0-50-arm64、4 个虚拟 CPU、1600 × 1000 Xvfb 和 1 倍缩放。每版各测 5 个进程。两套旧消费端、窄窗、标准窗及图块检查均通过。Wine 使用隔离的测试字体与软件绘图。两版都把原生多行编辑器名称“评论”读成了内容“Draft”，且系统 UI Automation 调用 `GetCurrentPatternAs(Invoke)` 返回 `0x80004001`。保留两个失败，Wine 单项未通过。三端实机矩阵缺两项，返回 2。

客机数据仅用于各自环境内的复验。以下前三列数值按基线到绘图版列出。最后一列是绘图版 BGRX 直接填充的首次记录。Wine 下该路径的平移中位数达到 143.37 ms/帧，需在实际 Windows 显卡和驱动上复测。

| 补充环境 | 首帧 ms | 滚轮至绘制 P95 ms | 窗口峰值 MiB | 图块显示峰值 MiB |
| --- | ---: | ---: | ---: | ---: |
| Debian VZ | 319.59 → 306.85 | 17.51 → 17.98 | 117.18 → 117.18 | 38.22 |
| Wine 11.0 | 784.96 → 833.24 | 4.23 → 3.58 | 292.45 → 292.82 | 497.63 |

macOS 实机在 2 倍缩放下每版测 7 个进程。两套旧消费端、固定布局、窄窗与标准窗的原生交互均通过。同一基线二次配对通过。以下为独立进程指标的中位数，宿主同时有其他负载，首帧的中位绝对偏差分别为 11.74 和 20.81 ms。

| 指标 | 基线 | 绘图版 | 本轮上限 |
| --- | ---: | ---: | ---: |
| 首帧 ms | 148.71 | 166.69 | 185.89 |
| 滚轮至绘制 P95 ms | 8.14 | 8.17 | 10.14 |
| 完成间隔 P95 ms | 8.49 | 8.51 | 10.49 |
| 绘制 P95 ms | 1.31 | 1.29 | 1.81 |
| 滚动 CPU ms/帧 | 1.83 | 1.77 | 2.29 |
| 窗口峰值 MiB | 127.14 | 126.61 | 146.21 |

基线缺少图像入口。下表为绘图版首次建立的 macOS 合成图块基准。生成列给出墙钟和进程 CPU 毫秒数。首次显示、平移、两种缩放和两种重绘均为单帧墙钟毫秒数。四种组合每个样本的局部与整面结果均逐字节相等。

| 来源与入口 | 生成墙钟 / CPU | 首次显示 | 平移 | 缩至一半 | 放大两倍 | 条带 | 整面 | 显示峰值 MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| BGRX 转 RGBA | 54.92 / 49.97 | 1.556 | 0.177 | 0.563 | 0.542 | 0.022 | 0.664 | 76.05 |
| BGRX 直接填充 | 23.79 / 21.80 | 1.298 | 0.155 | 0.517 | 0.508 | 0.022 | 0.496 | 43.92 |
| 预乘 BGRA 转 RGBA | 54.18 / 51.06 | 1.490 | 0.202 | 0.569 | 0.526 | 0.034 | 0.957 | 76.05 |
| 预乘 BGRA 直接填充 | 23.96 / 21.80 | 1.359 | 0.203 | 0.547 | 0.517 | 0.036 | 0.963 | 44.02 |

另用优化前的 `53cfd9926a00092530e51feb2227bef26e150946` 作配对基线。首轮有窗口在预定交互前收到额外滚轮事件，该轮判为失败。保留报告后在新目录重跑，每端 7 个进程，通过 38 项性能检查。直接填充 BGRX 时，显示峰值从 201.45 降至 44.05 MiB，缩至一半从 1.928 降至 0.679 ms/帧，生成耗时从 23.50 变为 23.74 ms。反向重放检出显示峰值、重绘峰值和缩小耗时三项回归，退出码为 1。

后续比较图块性能时，保留上表对应的整份运行目录。相同机器、探针和样本数下可直接重放。需要控制当时负载时，用同一版探针重新构建绘图版本，改用 `run --baseline` 交替运行。

```sh
python3 -B "$V" compare "$DRAWING_PAIR/candidate" "$D/pair/candidate" --out "$D/tile-review"
```
