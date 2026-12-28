# 按视口绘制大图

[等高线示例](../checks/tiles) 把一幅 16,381 × 12,287 的虚拟地形按需画进原生窗口。拖动或按方向键平移，滚轮以指针为中心缩放，也可用标题栏的加减按钮。点「新地形」会使上一版像素立即失效。示例只依赖 MarkI 的公开 API，调度和缓存策略全部在消费端。

## 运行

从仓库根目录构建。跨编译 Linux 时照常加 `-PlinuxSysroot=/绝对路径`。

| 运行环境 | 构建 | 可执行文件 |
| --- | --- | --- |
| macOS ARM64 | `./gradlew -p checks/tiles linkDebugExecutableMacosArm64` | `checks/tiles/build/bin/macosArm64/debugExecutable/Tiles.kexe` |
| Linux x64 | `./gradlew -p checks/tiles linkDebugExecutableLinuxX64` | `checks/tiles/build/bin/linuxX64/debugExecutable/Tiles.kexe` |
| Windows x64 | `.\gradlew.bat -p checks/tiles linkDebugExecutableMingwX64` | `checks\tiles\build\bin\mingwX64\debugExecutable\Tiles.exe` |

直接运行可操作窗口。追加 `--smoke` 会在首屏、缩放预览、清晰图和新修订都显示后自动关闭。追加 `--check` 会运行[独立断言](../checks/tiles/src/nativeMain/kotlin/tiles/Check.kt)，无需用户操作。两项分别运行。

## 从窗口到像素

1. [窗口](../checks/tiles/src/nativeMain/kotlin/tiles/Main.kt) 维护视口、缩放和内容版本。只有 `scene.supportsDrawing` 时才会请求图块，纯命中布局不会启动后台绘图。物理像素倍率等于缩放乘以屏幕密度。
2. [TileSet](../checks/tiles/src/nativeMain/kotlin/tiles/TileSet.kt) 只枚举视口与预取边缘的网格。先按是否可见分组，再按距视口中心的距离排序。每个内容实例独占一套缓存，键包含修订、物理倍率、起点和尺寸。右边和下边的图块按剩余尺寸截短。
3. [TileLoader](../checks/tiles/src/nativeMain/kotlin/tiles/TileLoader.kt) 一次只向 `SerialQueue` 交一块。完成后回到主线程重新检查目标是否仍在当前列表，再选择下一块。快速平移不会排出一长串旧任务。失败的块暂时跳过，离开预取范围后再回来或变更修订时可重试。
4. 使用 `RasterImage.fromNative` 同步填充框架分配的内存。示例将每行补齐至 64 字节，按实际 `stride` 找到行首，只写有效像素。每像素按 B、G、R、X 排列，示例将 X 置零，显示时仍完全不透明。透明图层应选 `BGRA_PREMULTIPLIED` 并在写入前将颜色通道乘以透明度。禁止让地址逃出回调。
5. 缩放时把旧图按当前逻辑尺寸绘制为预览，再覆盖已到达的新图。相邻图块共享同一条取整后的像素边界。可见区域全部就绪时就释放预览，无需等待预取完成。缩放反转时若旧图重新匹配目标，可直接复用。内容换版后不显示旧版预览。
6. 图像由接收方独占使用。缓存淘汰、过时返回、窗口关闭都显式 `close()`。投递槽以原子操作协调后台完成和主线程取消，即使事件循环停止也不会遗留已生成的图像。例子不让工作线程接触 `Scene`、窗口或原生绘制上下文。

## 验证重点

- 在同一块 2,048 × 2,048 的 BGRX 图像内平移 32 次。检查每次仍持有原对象，且没有新绘制请求。这一块的紧排行像素占 16 MiB。
- 在新倍率只完成一块时打断缩放。检查过时返回、反向缩放、旧图释放、边缘尺寸、切换修订和窗口关闭前后交付。
- 在 1、1.25、2 倍下用 `OffscreenBuffer` 画一组图块，释放源图后只更新顶栏。逐像素检查顶栏内外，验证未更新区域与上一帧一致，图块拼接处没有露出背景。这里的 `snapshot()` 只用于离屏比对，正常窗口不会每帧复制完整图像。
