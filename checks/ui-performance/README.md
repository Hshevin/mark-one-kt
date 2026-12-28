# 普通 UI 的调用与像素对照

这是独立的 Kotlin/Native 旧式消费端。它经组合构建只引用公开产物，不依赖 Gallery、测试内部符号或稳定区域新接口。每个场景运行三遍。每条路径跨帧保留自己的 `Surface`、`UiState` 和字段，调用 `Surface.frame`、`Surface.describe`、`UiState.paint`。关闭动画，不开窗口。

在仓库根目录选用 JDK 21 和 Python 3.9+。下面在 macOS ARM64 本机以同一份当前探针测两个可信提交。默认以当前 HEAD 为候选，可将 `NEW` 替换为其他完整提交。用新目录保存每次结果。

```sh
BASE=a8fea75240312c905a5bcfe8ebabf3a8742eb34c
NEW=$(git rev-parse HEAD)
mkdir -p tmp
D=$(mktemp -d "$PWD/tmp/ui-perf.XXXXXX")
for ref in "$BASE" "$NEW"; do
    P="$D/$ref"
    mkdir -p "$P/core" "$P/probe" "$P/temp"
    git archive "$ref" | tar -xf - -C "$P/core"
    cp -R checks/ui-performance/src checks/ui-performance/*.gradle.kts "$P/probe/"
    TMPDIR="$P/temp" ./gradlew -p "$P/probe" -PmarkiSource="$P/core" \
        --project-cache-dir "$P/cache" --no-build-cache --max-workers=1 linkDebugExecutableMacosArm64
    "$P/probe/build/bin/macosArm64/debugExecutable/UiPerformance.kexe" > "$P/frames.jsonl"
done
python3 -B checks/ui-performance/compare.py "$D/$BASE/frames.jsonl" "$D/$NEW/frames.jsonl" --require-culling
```

只测当前工作树可直接使用 `./gradlew -p checks/ui-performance --project-cache-dir "$PWD/tmp/ui-perf-cache" --no-build-cache --max-workers=1 linkDebugExecutableMacosArm64`，二进制位于 `checks/ui-performance/build/bin/macosArm64/debugExecutable/UiPerformance.kexe`。离线构建可加 `--offline`。

- `FORM` 使用普通 `form` 的 128 个字段和提示，`ROWS` 使用 256 个嵌套不等高行，`TEXT` 使用重复中英文、组合字符和 emoji。三者均不使用虚拟列表。共 39 帧，涵盖重复绘制、页中、滚轮、末页、返回、加高、窄窗、深色、紧凑、字号、字重、1.25 倍缩放及文字改动和恢复。
- `calls` 统计到达 `DrawingCanvas` 代理的实际调用。每次原样转交系统离屏画布，包含被裁掉的绘制。`distinctWidths` 只统计不同的文字、字号和粗体参数组合，不能用来推算缓存命中。
- `observerCalls` 来自带 `LayoutObserver` 的完整诊断帧，含观察器额外触发的测量。`visibleRows` 按字段框、行框或段落框与视口的正面积交集计算，首尾下标从 0 起。`visibleLabels` 按行框统计，不作为调用计数。
- `nativeCalls: null` 表示未包装原生画布的调用次数无法从公共接口读取。计数代理属于未知测量环境，跨帧缓存可被保守禁用。此处只验证原生路径的结果，不声明原生缓存收益、耗时或稳定区域的复用次数。
- 同一进程内逐字节比较三条路径的 `copyRgba()`，并比较命中 ID 与矩形、可见控件完整描述和滚动范围。跨进程比较使用 FNV-1a 64 位摘要。仅在同机、同字体、同工具链、同探针下比较，像素摘要不跨平台通用。
- 比较器要求完整帧集和一致的布局、像素、命中和语义，普通画布四项调用数不能增加。加 `--require-culling` 时，每帧 `Canvas.text` 还须同时少于旧版和该帧完整诊断值。相同结果只做重复性或文字失效对照时省略该选项。成功退出 0，差异退出 1，输入错误退出 2。
