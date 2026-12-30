<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# MenuButton · 菜单

每次打开时创建菜单项。菜单沿用 MenuState 的方向键、Esc、焦点与滚动。

```kotlin
fun Ui.menuButton(
    id: String, label: String, enabled: Boolean = true, size: Size = Size.Natural, entries: () -> List<MenuEntry>,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `label` | `String` | 必填 |
| `enabled` | `Boolean` | `true` |
| `size` | `Size` | `Size.Natural` |
| `entries` | `() -> List<MenuEntry>` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleMenuButton(rename: () -> Unit) {
    menuButton("actions", "操作") {
        listOf(MenuEntry("rename", "重命名", choose = rename))
    }
}
```

每次打开都根据当前数据构建菜单。在 choose 内可用同一 UiState 的 showMenu 直接打开下一菜单。

```sh
./marki preview MenuButton
./marki inspect MenuButton --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Buttons.kt#L64) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L39) · [组件索引](README.md) · [接入指南](../README.md)
