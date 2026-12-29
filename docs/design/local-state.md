# 组件的局部状态

折叠详情、搜索草稿、拖动预览等组件内部数据可用 [remember](components/Remember.md) 保留。文档、共享选区、要保存的设置和跨窗复用的对象仍由应用管理。局部状态只活到这次挂载结束。

```kotlin
private val expanded = LocalKey<ObservableState<Boolean>>("expanded")
private val document = StableKey<String>("document") { it }

fun Ui.documentRows(ids: List<String>) {
    column("documents") {
        for (id in ids) keyed(document, id) {
            val open = remember(expanded) { stateOf(false) }
            button("toggle", id, selected = open.value) { open.value = !open.value }
            if (open.value) text("detail", "正在查看 $id")
        }
    }
}
```

每个 `UiState` 各自保存数据，`idScope`、`keyed`、`region` 和外层 `Scene.scope` 确定局部身份。重复行用稳定业务键，换行号或调整顺序不会重置状态。`LocalKey<T>` 是带类型的描述符，放在声明块外复用。即使两个描述符同名也不会混用值。同一作用域同一轮声明不能重复使用同名槽，改变 `key` 也不会绕开这项检查。

- **保留与重建**　`remember(slot, key = documentId) { ... }` 只在初次使用、更换描述符、业务键或挂载身份改变时新建。`key` 按相等性比较，使用不可变值。初始化返回独立对象，避免在初始化中写入模型、启动异步任务或借用当前画布。
- **观察与复用**　`stateOf` 让读取者在变化时更新。`remember` 可以存一个 `ObservableState`、`TextField` 或普通对象，单独存放普通变量不会自动刷新。[region](regions.md) 仍按读取和外部输入决定能否跳过声明。换键所依据的普通数据要随 `inputs` 传入。命中缓存、滚动到视口外、改变主题或仅测量布局都不会单独销毁状态。
- **提交和失败**　预布局和实际绘制都可以完成一次声明。同一表面中较晚的区域抛错时，本次新建值被释放，上次已提交的值和订阅继续保留。失败回滚针对值的归属，不能撤销用户代码已经改写的对象内容。因此只在事件里写入。已调用 `clear()` 或关闭的区域不会因回滚而复活。
- **卸载**　成功的下一次声明省略一项、更换键、撤下区域、显式 `ui.clear()` 或关闭表面都会释放相应值。无宿主预览或自行转发事件的视图由调用方在结束时显式 `clear()`。新挂载会创建新值。

## 可取消的异步操作

用描述符的释放回调撤销当前值持有的操作。以下局部对象记录自己是否已被撤下。外部服务的回调仍需回到 UI 线程，核实对象身份再更新。已注销的状态不再令旧表面重画。

```kotlin
private class Draft {
    val text = stateOf("")
    var request: Cancellation? = null
    var closed = false

    fun release() {
        closed = true
        request?.cancel()
        request = null
    }
}

private val draft = LocalKey("draft", Draft::release)

fun Ui.summary(documentId: String, window: Window) {
    val item = remember(draft, documentId) { Draft() }
    button("request", "读取摘要", subject = documentId) {
        item.request?.cancel()
        item.request = window.after(100) {
            if (!item.closed) item.text.value = "摘要已就绪"
        }
    }
    text("summary", item.text.value)
}
```

在 Gallery 中运行 `./marki preview Remember`。展开报告后倒转顺序，再移除并插回报告。另见[独立消费端](../../checks/extensions)，它验证了重新排列字段时继续使用同一个原生编辑器，移除后先结束编辑再释放局部对象。
