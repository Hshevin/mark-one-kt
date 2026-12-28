# 局部标识与稳定键

[IdScope](components/IdScope.md) 给一段声明增加局部路径，不增加容器或间距。[Keyed](components/Keyed.md) 以业务键定位同一条数据。两者可以嵌套。原有不在作用域里的字符串保持原样。使用 `./marki preview IdScope` 查看两组设置，`./marki preview Keyed` 可交换记录顺序。

```kotlin
package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private class Person(val id: String, name: String) {
    val name = TextField("name", "姓名", name)
}

fun preview(): Ui.() -> Unit {
    val people = mutableListOf(Person("p/1", "林"), Person("p2", "周"))
    val key = StableKey<Person>("person") { it.id }
    return {
        idScope("contacts") {
            button("reverse", "交换顺序") { people.reverse() }
            for (person in people) keyed(key, person) { item ->
                panel("card") {
                    textField(item.name)
                    button("remove", "删除 " + item.name.text, subject = item.id) {
                        people.remove(item)
                    }
                }
            }
        }
    }
}
```

`StableKey<T>` 的提取函数接收 T 类型。返回非空且跨重绘稳定的字符串。不同业务种类用不同命名空间。显示标题、位置、随机数或对象地址不适合做键。一个原生编辑器对应一个 TextField，重复表单把字段放在各自的模型里。保密值不应出现在键或 ID 中。

在作用域内用 `ids["remove"]` 查询完整标识。在外部用 `UiIds.Root.scope("contacts").keyed(key, people.first())["remove"]`。上例第一项为 `contacts/person[p%2F1]/remove`。路径对百分号、斜杠和方括号转义。普通控件的参数只传局部名称。在 `custom` 里直接向 Scene 登记命中或语义时，先取到需要的完整字符串，不要让事件闭包保留整个 Ui。

虚拟列表在作用域内自动将行 ID 限定在该列表下，只检查当前访问的行。表格和树沿用数据模型的唯一行键。冲突会报告路径、两个组件类型和父容器中的位置。作用域只负责控件名称。可变操作仍须提供 `subject` 并在事件执行前核对对象。既有 `Scene.scope` 继续限定操作目标。
