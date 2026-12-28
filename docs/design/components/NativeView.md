<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# NativeView · 原生子视图

在布局内放置真实平台子视图。为无宿主、无法创建及暂时不能合成的情况提供替代说明。自定义说明在屏外也可能求值。

```kotlin
fun Ui.nativeView(
    id: String, name: String, host: NativeViewHost, size: Size = Size(height = 180.0),
    subject: String? = null, fallback: (NativeViewState) -> String = defaultNativeFallback,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `host` | `NativeViewHost` | 必填 |
| `size` | `Size` | `Size(height = 180.0)` |
| `subject` | `String?` | `null` |
| `fallback` | `(NativeViewState) -> String` | `defaultNativeFallback` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleNativeView(host: NativeViewHost) {
    nativeView("notes", "原生备注", host, size = Size(height = 44.0)) { reason ->
        if (reason == NativeViewState.UNAVAILABLE) "当前环境没有此控件" else "原生备注预览"
    }
    button("focus", "编辑备注") { host.requestFocus() }
}
```

宿主在窗口工厂里创建，使用同一对象跨帧声明。离屏预览会显示替代文字。

```sh
./marki preview NativeView
./marki inspect NativeView --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Native.kt#L8) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L221) · [组件索引](README.md) · [接入指南](../README.md)
