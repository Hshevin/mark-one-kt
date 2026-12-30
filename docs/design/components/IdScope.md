<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# IdScope · 局部标识

给一组控件添加可嵌套的局部名称，不引入布局容器。子项仍用局部 ID。

```kotlin
fun Ui.idScope(id: String, content: Ui.() -> Unit)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleIdScope(save: (String) -> Unit) {
    for (section in listOf("local", "cloud")) idScope(section) {
        button("save", "保存 $section") { save(section) }
    }
}
```

在作用域内使用局部名。只有对接外部查看器或自绘命中时才需要用 ids 查询完整标识。

```sh
./marki preview IdScope
./marki inspect IdScope --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/IdScope.kt#L156) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L9) · [组件索引](README.md) · [接入指南](../README.md)
