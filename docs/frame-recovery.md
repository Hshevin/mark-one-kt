# 原生绘制失败与恢复

重复 ID、布局参数不合法或用户绘制函数抛出异常时，处理方式取决于谁拥有调用栈。

| 入口 | 行为 |
| --- | --- |
| Kotlin 直接调用 `UiState.paint`、`Surface.frame`、`frameRetained`、`WinView.paint` 或离屏绘制 | 异常直接交给调用者。可在单元测试中检查异常类型和错误详情 |
| 独立窗口的 AppKit、GTK 和 Win32 绘制回调，原生窗口的输入预布局，排队执行的重绘预布局 | 由当前窗口的 `frameRecovery` 接住本次绘制的 `Exception` |
| `MacView` 的 `drawRect`、`updateLayer` 和 `GtkView` 的系统绘制回调 | 由当前 `Surface` 的同一个入口处理 |
| 宿主自己注册的原生绘制回调，包括接收 WM_PAINT 的窗口过程 | 在回调内用 `surface.frameRecovery.guard { … }` 包住一次同步绘制。与平台成对的释放操作仍须放在 `finally` |

这条边界只处理绘制和输入布局。窗口工厂、普通操作和后台任务的错误应在各自的调用处处理。`Error`、断言失败、原生故障和进程级错误会照常传播。

## 报告一次，修正后再试

`Window.frameRecovery` 和同一窗口的 `Surface.frameRecovery` 是同一个对象。在创建窗口内容时可以安装错误报告。未安装时框架打印异常和堆栈。报告本身若抛出另一个 `Exception`，框架会打印原始错误及报告错误。

```kotlin
window.frameRecovery.onFailure = { failure ->
    reportLayoutError(failure)
}

// 用户确认已修正模型后，在 UI 线程上执行。
if (window.frameRecovery.failed) {
    replaceRows(validRows)
    window.frameRecovery.retry()
}
```

一次失败会撤销当前表面的命中、未执行的读屏请求和动作，取消手势，暂时隐藏编辑器及原生子视图。其他窗口继续工作。报告回调中、正常状态或关闭后，`retry()` 返回 `false`。系统曝光、焦点或读屏刷新、框架动画计时都不会重跑错误声明。

没有安装 `onFailure` 时，失败后有两种请求恢复的方式。

- 修改普通属性、外部数据或首帧模型后，调用 `surface.invalidate()` 或 `window.invalidate()`。在 250 毫秒内的请求合并为一次整帧重试。`invalidateArea` 遇到失败帧也会请求整帧。宿主只向系统请求曝光时，框架收不到模型修改信号。
- 上一次成功绘制所观察的 `stateOf` 值第一次实际改变时，会立即请求整帧，并撤销尚未执行的首次延迟请求。

若仍失败，两条路径共享延迟和一次待执行请求。后续每次重试都要有新的应用请求或状态变化，等待时间逐次加倍，最长 4 秒。计时器不会自行续约。显示完整一帧后恢复初始策略。显式重试、安装错误处理器或关闭表面会撤销待执行的请求。持续调用 `invalidate()` 仍会持续申请重试，动画应使用 `nextFrame`，避免在绘制内修改数据。

安装 `onFailure` 后，恢复时机完全由应用控制。可在报告返回后，由菜单、另一个视图或 `window.post` 中的一次明确操作调用 `retry()`。重试请求整帧，数据仍错误时会再报告一次。不要在每次报告时无条件安排重试。

目标画布可能已经写入部分像素。保留前一帧画面取决于宿主和缓冲方式。需要原子呈现的宿主应先画到自己的临时缓冲，只在 `guard` 成功后提交。恢复时正常声明同一字段可继续使用其编辑器，移除字段仍走正常卸载流程。业务回调已经产生的外部副作用不会回滚。

## 回归

`FrameRecoveryTest` 覆盖直接调用、撤销和显式重试。`MacFrameRecoveryTest` 使用不接收鼠标事件的后台窗口和缓存绘制。`FrameLoopTest` 会启动独立应用，须在隔离的图形会话中单独运行。将 `MARKI_TEST_FRAME_LOOP=1` 传给原生测试程序并指定 `--ktest_filter=*FrameLoopTest*`。它在启动后 300 毫秒插入重复 ID，900 毫秒处检查事件循环仍在运行，修正后重试并核对新命中及读屏节点，再关闭窗口。

macOS 上使用单独的新进程，在测试应用准备显示窗口前禁止应用激活。测试使用框架原有的 `runWindow` 主循环，检查 `becameActive=false`、只报告一次、恢复命中及读屏节点并正常关闭。

```sh
MARKI_TEST_BACKGROUND_LOOP=1 build/bin/macosArm64/debugTest/test.kexe \
    '--ktest_filter=*MacBackgroundLoopTest*'
```

如果 AppKit 拒绝禁用激活，单独的测试进程以 77 退出，该项需另行复验。
