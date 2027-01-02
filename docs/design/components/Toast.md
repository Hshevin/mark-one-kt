<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Toast · 轻提示

在视口底部显示一条非模态轻提示。悬停、聚焦、按住操作按钮或打开模态浮层时暂停计时。

```kotlin
fun Ui.toast(id: String, state: ToastState)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `state` | `ToastState` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleToast(notice: ToastState, copy: () -> Boolean, send: () -> (() -> Unit)) {
    button("copy", "复制") {
        if (copy()) notice.show("已复制到剪贴板")
    }
    button("send", "发送") {
        val undo = send()
        notice.show("已发送给平板电脑", "撤销", key = "send", action = undo)
    }
    toast("notice", notice)
}
```

在窗口工厂中创建 val notice = ToastState()，将它传给页面。

```sh
./marki preview Toast
./marki inspect Toast --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Toast.kt#L99) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L435) · [组件索引](README.md) · [接入指南](../README.md)
