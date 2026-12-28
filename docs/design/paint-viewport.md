# 普通滚动页面的绘制范围

普通的 `column`、`row`、`panel` 和表单可继续使用不等高内容和自动换行。页面先按完整内容计算滚动距离。绘制阶段按布局结果筛选可见子树，保留边缘上只露出一部分的控件。嵌入其他 `Scene.inside` 时也会考虑外层在两个方向上的裁剪。

- 页面仍按原顺序声明和注册 ID。滚动几百行的表单无需改成等高列表。需要避免声明大量数据行时，使用[虚拟列表](components/List.md)或[表格与树](data.md)。
- 自绘回调只在当前裁剪范围内有可见区域时执行。绘制次数不能表示业务事件，修改数据放在事件回调中。
- 输入和读屏使用现有的实际可见范围。键盘操作依然可以让藏在页面下方的虚拟控件滚动到所选条目。完全滚出视口的普通字段按原有规则结束本次编辑，回到视口时继续使用应用持有的 `TextField`。
- 显式传入 `LayoutObserver` 时保留完整的排版诊断和文字测量。用普通帧测量跳绘，诊断帧可用于对照像素。
- 退出图像的捕获和变换合成层保留完整源图。`Scene.transformed` 只改变绘制，命中和读屏仍在原坐标系。遇到这类绘制变换或路径裁剪时，整个声明区域都会绘制。
- 原生子视图即使完全滚出视口也向宿主注册，以保持已有实例。屏外可以跳过占位框和内建说明。自定义说明可能带有伸进视口的字形，因此会先调用回调，再判断是否绘字。回调应只返回文字。

## 绘制遍历

[布局](../../src/commonMain/kotlin/io/github/hshevin/marki/design/Layout.kt)在子项定位完成后更新[绘制范围](../../src/commonMain/kotlin/io/github/hshevin/marki/design/PaintViewport.kt)。范围覆盖子树，包括超出容器高度的多行正文和被挤窄的控件。超过 8 项的组再逐级合并相邻区间。移动、重排或改变子项数量时随布局重建范围。索引只保存几何信息。

裁剪边穿过物理像素内部时，相邻控件可能在这个像素上同时留下颜色。绘制范围向外取整到物理像素，命中和语义继续使用原裁剪范围。

画布只提供文字前进宽度，缺少整行实际着墨范围。回退字体、组合附标和某些字符的笔画可能越过行框。文字筛选在左右各留一个字号，从行中心向上下各保留两个字号再加一个逻辑单位，同时覆盖原行框。子树索引用单行高度作为自定义字号的上界。多行正文依旧按行高直接定位需要取出的行，可能多画相邻行。换行、总高度、滚动定位和整段文字的读屏名称不变。

连续叠加的附标可能越过任意多行，固定的保护范围无法覆盖。[文字判定](../../src/commonMain/kotlin/io/github/hshevin/marki/Ink.kt)会保留含组合标记、分行控制符或 Unicode 行、段分隔符的绘字调用。单个 UTF-16 码元不能判断补充平面字符的类别，因此代理项也走这条路径，包括许多表情符号。列表中每一项都含这类字符时，绘制次数可能随总行数增长。

正文先按既有规则拆分 CR、LF 和 CRLF。排版后记录仍有上述字符的行号，绘制时按原顺序与视口内的行合并，重合的行只画一次。普通行仍能跳过。按钮、开关和字段按实际显示的文字判断，非空密码只绘制掩码。保留绘字不会扩大命中或读屏范围。

[Frame](../../src/commonMain/kotlin/io/github/hshevin/marki/design/Frame.kt) 按声明顺序进入与视口相交的区间，跳过其余区间。变换、表单注册、原生子视图和虚拟控件的绑定仍需执行，包含它们的分支会继续下探。普通页面首次布局和构建范围仍需线性工作。大量相互重叠的控件、需要维护绑定的分支或完整诊断可能使绘制遍历也访问全部子项。

## 复测

在仓库根目录使用 JDK 21。下列命令编译并运行 macOS ARM64 测试，无需操作桌面。Linux 和 Windows 链接任务分别为 `linkDebugTestLinuxX64` 和 `linkDebugTestMingwX64`，对应运行各自的 `debugTest/test.kexe` 和 `debugTest/test.exe`。

```sh
./gradlew --project-cache-dir "$PWD/tmp/viewport-gradle" --no-build-cache --max-workers=2 :linkDebugTestMacosArm64
build/bin/macosArm64/debugTest/test.kexe --ktest_filter='*design.*Viewport*:*marki.InkTest.*'
```

[行绘制探针](../../src/commonTest/kotlin/io/github/hshevin/marki/design/ViewportProbeTest.kt)也能在修改前的代码上运行。下面将基线导出到临时目录，仅补入同一份探针。

```sh
mkdir -p tmp
base=$(mktemp -d "$PWD/tmp/viewport-base.XXXXXX")
git archive a8fea75240312c905a5bcfe8ebabf3a8742eb34c | tar -x -C "$base"
probe=src/commonTest/kotlin/io/github/hshevin/marki/design/ViewportProbeTest.kt
cp "$probe" "$base/$probe"
(
    cd "$base"
    ./gradlew --project-cache-dir "$base/tmp/gradle" --no-build-cache --max-workers=2 :linkDebugTestMacosArm64
    build/bin/macosArm64/debugTest/test.kexe --ktest_filter='*ViewportProbeTest*'
)
```

在 macOS ARM64 上，以 320 × 150 逻辑视口、1.25 倍缩放绘制 2,048 行。行高依次循环 32、40、48，每行包含一个按钮和一块自绘色样。下表三列依次为页首、页中和页尾，计数发生在画布栅格化之前。

| 每帧计数 | 页首 | 页中 | 页尾 |
| --- | ---: | ---: | ---: |
| 基线与当前的行声明 | 2,048 | 2,048 | 2,048 |
| 基线的行绘制与文字绘制，各 | 2,048 | 2,048 | 2,048 |
| 当前的行绘制回调 | 4 | 5 | 4 |
| 当前的文字绘制，含可能外伸的字形 | 5 | 5 | 5 |
| 基线的填充与圆形绘制之和 | 24,586 | 24,587 | 24,586 |
| 当前的填充与圆形绘制之和 | 70 | 71 | 70 |
| 基线与当前的自绘回调 | 4 | 5 | 4 |
| 基线与当前的命中和读屏条目，各含滚动条 | 5 | 6 | 5 |

[范围测试](../../src/commonTest/kotlin/io/github/hshevin/marki/design/PaintViewportTest.kt)独立记录已排版的 2,048 个变高按钮在绘制查询中的子项读取次数。全扫描三帧各读 2,048 项，索引各读 8 项，其中分别有 4、5、4 项与逻辑视口相交。该数值不含布局时建立索引的读取。测试还比较重排、删除、嵌套裁剪、画布平移和旋转、动效溢出，并在本机离屏画布逐字节核对完整帧与跳绘帧。

同一范围测试用含 4,096 行的单个正文控件和 3 行高的视口检查跳转。页首、页中、页尾分别读取并绘制 4、5、4 行，完整诊断帧各读取并记录 4,096 行。计数只包括绘制阶段。

[文字测试](../../src/commonTest/kotlin/io/github/hshevin/marki/design/ViewportInkTest.kt)用 4 档缩放比较默认字号下横向外伸、组合附标及段落上下边界，共 140 组。2,048 个短按钮或单行标题在 4 行高视口中分别提交 5、6、5 次文字绘制，诊断帧各提交 2,048 次。

[附标和分行测试](../../src/commonTest/kotlin/io/github/hshevin/marki/design/ViewportUnboundedInkTest.kt)在 180 × 32 的视口下逐字节对照 17 组叠加附标和 216 组正文、按钮。另在 4,096 行正文中给第 3、2,050 和 4,092 行加入叠加附标。页首、页中、页尾分别读取 6、7、7 行，诊断仍按原顺序读取全部 4,096 行。

[交互测试](../../src/commonTest/kotlin/io/github/hshevin/marki/design/ViewportInteractionTest.kt)覆盖键盘、编辑器、滚动中取消按压、菜单、对话框和屏外虚拟控件。512 个原生视图只露出一个时，自定义说明求值 512 次，普通帧只绘制一次常规占位文字，屏外填充和圆形绘制为零。完整诊断帧绘制 512 个占位并执行 6,132 次屏外形状绘制。

### 分数像素回归

[输入框测试](../../src/nativeTest/kotlin/io/github/hshevin/marki/design/FractionalViewportTest.kt)将 4 个字段放入一行高的裁剪区，组合 4 档缩放、5 个起点和 5 个滚动偏移，逐字节比较 100 组跳绘帧与完整帧，同时比较文字参数、语义和命中。每组保留中间字段和上下邻行的字形，仅中间字段可交互。默认每档缩放下为同一行文字生成一次原生字形图，两帧共用，以隔离系统字体绘制的偶发变化。

要同时核对每帧独立生成的系统字形，使用下列命令。两种方式均要求 RGBA 完全一致。若独立绘字时出现差异，按失败信息中的缩放、起点、偏移和首个差异像素，分别核对字形与裁剪边缘。

```sh
MARKI_VIEWPORT_NATIVE_TEXT=1 build/bin/macosArm64/debugTest/test.kexe --ktest_filter='*FractionalViewportTest*'
```
