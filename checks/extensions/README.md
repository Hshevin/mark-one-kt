# 用公开接口写控件

这是单独的 Kotlin/Native 工程。它只依赖 `io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT` 和测试用的 `kotlin.test`。默认使用 `includeBuild("../..")`，也可传 `-PmarkiRepo=/本机的仓库目录` 读取已发布的 Maven 产物。三个目标的源码和测试相同。

- [Grid.kt](src/commonMain/kotlin/extensions/Grid.kt) 用 `LayoutPolicy` 根据可用宽度和子项最小宽度确定列数，逐行取最大高度。网格内放置已有控件和自定义控件。
- [ExtensionsTest.kt](src/commonTest/kotlin/extensions/ExtensionsTest.kt) 还把 `collectionItem` 放进双列网格，核对上下行的读屏揭示与真实绘制，并通过 `UiState.showMenu` 打开菜单。
- [DropDown.kt](src/commonMain/kotlin/extensions/DropDown.kt) 用 `Ui.control` 计算自然尺寸并按分配宽度切换单双行，在本地坐标绘制标题、选中值、焦点和箭头。应用定义选项和选择动作，调用 `openMenu` 复用菜单层。
- [Quality.kt](src/commonMain/kotlin/extensions/Quality.kt) 按文字尺寸绘制导出质量滑块。用 `RangeInput` 从局部位置计算预览值，拖动时可越过边缘，Esc 还原，松开提交。F6 后可用方向键和 Home、End 调整。
- [Main.kt](src/commonMain/kotlin/extensions/Main.kt) 用 `remember` 保留面板搜索字段，用 `inputGroup` 处理回车，应用维护导出选项和搜索结果。两个下拉按钮分别启用和禁用。
- [ExtensionsTest.kt](src/commonTest/kotlin/extensions/ExtensionsTest.kt) 以公开 `SurfacePeer` 和原生离屏画布模拟已有宿主。它不手动把按键、滚轮和失焦转发给单个控件。测试比较新建与复用布局的像素、命中、语义，核对输入法、焦点、关闭、目标替换和取消。

从 MarkI 根目录执行。

```sh
./gradlew -p checks/extensions linkDebugExecutableMacosArm64 linkDebugTestMacosArm64
checks/extensions/build/bin/macosArm64/debugTest/test.kexe
checks/extensions/build/bin/macosArm64/debugExecutable/MarkIExtensions.kexe
```

Linux 目标用 `LinuxX64` 和 `linuxX64`，Windows 用 `MingwX64` 和 `mingwX64`，扩展名改为 `.exe`。跨平台传参见[构建说明](../../CONTRIBUTING.md#验证)。离屏测试不会创建真实输入框，单独运行示例窗口可以检查系统文字输入和读屏。
