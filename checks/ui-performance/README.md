# 普通 UI 的调用与像素对照

这是独立的 Kotlin/Native 旧式消费端。它经组合构建只引用公开产物，不依赖 Gallery、测试内部符号或稳定区域新接口。每个进程用三条路径分别绘制每个场景。每条路径跨帧保留自己的 `Surface`、`UiState` 和字段，调用 `Surface.frame`、`Surface.describe`、`UiState.paint`。关闭动画，不开窗口。

## 复跑

在仓库根目录使用 JDK 21 和 Python 3.9+，选择本地可信的候选提交。默认基线为 `a8fea75240312c905a5bcfe8ebabf3a8742eb34c`。要证明跳过了视口外绘制，给下方命令加 `--require-culling`。首次准备依赖时省略 `--offline`。

```sh
NEW=$(git rev-parse HEAD)
python3 -B checks/ui-performance/run.py "$NEW" --offline
```

脚本冻结当前探针，从本地 Git 分别导出两个版本，忽略框架的未提交改动。每端用独立项目缓存、单工作线程、禁用构建缓存的 Debug 构建，执行两次并逐字节核对进程输出。可用 `--baseline <提交>` 指定其他基线。每轮在仓库的 `tmp` 下新建目录，路径写入标准错误。`result.json` 记录完整提交、探针源码指纹、环境和结论，`baseline` 与 `candidate` 内含构建日志、原始帧和复跑帧。以该目录为 `D` 可单独重放跳绘检查。

```sh
python3 -B checks/ui-performance/compare.py "$D/baseline/frames.jsonl" "$D/candidate/frames.jsonl" --require-culling
```

只测当前工作树时可直接构建。在 macOS ARM64 上执行

```sh
./gradlew -p checks/ui-performance --project-cache-dir "$PWD/tmp/ui-perf-cache" \
    --no-build-cache --max-workers=1 linkDebugExecutableMacosArm64
checks/ui-performance/build/bin/macosArm64/debugExecutable/UiPerformance.kexe > tmp/frames.jsonl
```

## 判读

- `FORM` 使用普通 `form` 的 128 个字段和提示，`ROWS` 使用 256 个嵌套不等高行，`TEXT` 使用重复中英文、组合字符和 emoji。三者均不使用虚拟列表。共 39 帧，涵盖重复绘制、页中、滚轮、末页、返回、加高、窄窗、深色、紧凑、字号、字重、1.25 倍缩放及文字改动和恢复。
- `calls` 统计到达 `DrawingCanvas` 代理的实际调用。每次原样转交系统离屏画布，包含被裁掉的绘制。`distinctWidths` 只统计不同的文字、字号和粗体参数组合，不能用来推算缓存命中。
- `observerCalls` 来自带 `LayoutObserver` 的完整诊断帧，含观察器额外触发的测量。`visibleRows` 按字段框、行框或段落框与视口的正面积交集计算，首尾下标从 0 起。`visibleLabels` 按行框统计，不作为调用计数。
- `nativeCalls: null` 表示未包装原生画布的调用次数无法从公共接口读取。计数代理属于未知测量环境，跨帧缓存可被保守禁用。此处只验证原生路径的结果，不声明原生缓存收益、耗时或稳定区域的复用次数。
- 同一进程内逐字节比较三条路径的 `copyRgba()`，并比较命中 ID 与矩形、可见控件完整描述和滚动范围。跨进程比较使用 FNV-1a 64 位摘要。仅在同机、同字体、同工具链、同探针下比较，像素摘要不跨平台通用。
- 比较器要求完整帧集和一致的布局、像素、命中和语义，普通画布四项调用数不能增加。加 `--require-culling` 时，每帧 `Canvas.text` 还须同时少于旧版和该帧完整诊断值。相同结果只做重复性或文字失效对照时省略该选项。成功退出 0，差异退出 1，输入错误退出 2。

## 本机样例

macOS ARM64 27.3.1、JDK 21.0.13.1、Kotlin/Native 2.2.21。上述默认基线与 `318c2bff26ca185be8311ba73d32295c01e5652b` 的 39 个场景均通过。下表为 512 × 320 浅色舒适布局，首帧、页中和页尾的三组读数用斜线分隔。最后一列是两个版本在计数代理上的共同读数。

| 场景 | 可见项 | 基线 text | 候选 text | labelWidth |
| --- | --- | --- | --- | --- |
| 128 个表单字段 | 3 / 4 / 3 | 344 / 344 / 344 | 10 / 11 / 10 | 1289 |
| 256 条不等高行 | 6 / 6 / 5 | 769 / 769 / 769 | 17 / 19 / 17 | 3171 |
| 16 个段落，首帧 | 6 | 32 | 13 | 240 |

页面高度改为 640 后，不等高行首屏可见 11 条，候选的 `text` 增至 33 次，基线仍为 769 次。边缘还会绘制可能伸入视口的组合标记和邻行字形。仅用来说明实际绘制调用随可见内容改变。公开画布看不到框架内部访问了多少个节点。
