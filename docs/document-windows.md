# 原生文档窗口和标签

应用已有原生事件循环时，在其 UI 线程创建一个 [DocumentWindows](../src/commonMain/kotlin/io/github/hshevin/marki/documents/DocumentWindows.kt)。它保存各窗口的顺序、标签归属、当前标签和活动窗口。应用持有文档内容、保存策略与原生视图。窗口键按 `==` 比较，可以使用稳定的整数。标签按 `===` 比较，传文档控制器等长期对象。两个同名或内容相等的标签仍可独立关闭。

```kotlin
val documents = DocumentWindows<Shell, Page>(
    mayClose = { page -> page.confirmSave() },
    changed = { change -> updateNativeViews(change) },
)
documents.register(first)
documents.add(first, report)
documents.add(first, notes, index = 0, select = false)
documents.register(second)
documents.move(notes, second)
```

- `register` 允许先装好空窗口。`add` 默认追加并选中。`select(page, activate = false)` 更新后台窗口的选择。`activate(window)` 只改变活动窗口。
- `tabs(window)`、`selected(window)`、`owner(page)`、`index(page)`、`active` 和 `current` 是读取入口。`tabs` 按窗口注册顺序平铺。原生重排对账后按对账顺序读取。`neighbor(tab, ±1)` 在同组中循环查询前后项，只有一个标签时返回空。`findTab` 可按原生标识查询，不分配平铺列表。标题栏可直接将当前窗口的标签投影为 [documentTabs](../README.md#动态文档标签) 的输入。
- `move` 的下标按取出标签后的最终位置计算。迁移最后一项时源窗口退出模型，标签不会进入 `removed`。先结束原生编辑和手势，再切换父窗口，最后释放空窗口。
- `changed` 一次收到整次变更的前后快照。通知期间模型已更新，可以读取新位置和选择，重复报告相同选择或相同快照不会再次通知。冲突的嵌套写入返回 `false`。用 `notifying` 区分受控写入引起的同步回调。不要把过渡中的原生列表当作最终顺序回写。
- 原生已完成拆窗、并窗或重排后，将所有组组成 `List<DocumentGroup<W, T>>` 交给 `reconcile(groups, active)`。每个现有标签必须恰好出现一次，非空组必须有有效选择。`change.native` 为真时无需反向执行同一组原生动作。全量快照无效时保留原状态。
- `close`、`closeWindow`、`closeAll` 先逐项调用 `mayClose`，任一否决都保留全部标签。已经保存到磁盘的数据由应用处理。需要分阶段关闭时先调用 `approve`、`approveWindow` 或 `approveAll`，返回空表示否决。票据只能 `commit()` 一次，模型变化会使旧票据失效。系统撤回退出时调用 `cancel()`。`remove`、`removeWindow`、`removeAll` 留给已确认关闭或已被原生销毁的对象。

## 单项失败后继续清理

`changed` 看到的是已提交的状态。旧回调里的任意一段 Kotlin 代码抛出异常后，框架无法接着执行那段代码剩余的语句，也不能安全地重放整个通知。需要逐项执行的宿主可在 `changed` 中同步调用一次 [dispatch](../src/commonMain/kotlin/io/github/hshevin/marki/documents/DocumentDispatch.kt)。使用具体导入时加入 `import io.github.hshevin.marki.dispatch`。

```kotlin
fun windowsChanged(change: DocumentChange<Shell, Page>) {
    change.dispatch(
        deselect = { shell, old, next -> shell.leave(old, next) },
        detach = { shell, page -> shell.detach(page) },
        attach = { shell, page, index -> shell.attach(page, index) },
        release = { page -> page.close() },
        tabsChanged = { shell, pages -> shell.updateStrip(pages) },
        select = { shell, page -> shell.showPage(page) },
        retire = { shell -> shell.destroy() },
    )
}
```

可省略无需处理的步骤。回调按示例顺序分阶段执行，每次只传一项。同窗重排只更新顺序和发生变化的选择。跨窗先拆下再挂接，移动的页面不会被释放。旧窗口连同最后一页被移出模型时，最终执行 `retire`。`native` 为真时系统已执行窗口结构变化，跳过 `detach`、`attach` 和 `retire`，只通知选择、顺序及实际关闭页面的资源释放。活动窗口的更换仍可比较 `previousActive` 和 `active`。

任一操作失败后继续其他操作，包括后续页面和窗口。全部处理后抛出首个异常，后续异常进入 `suppressedExceptions`。如果遇到不能恢复的 `Error`，优先传递它。单项内的多步资源回收仍要使用 `try/finally`。在宿主事件边界报告错误，不要让异常越过原生回调，也不要用第二次 `closeAll()` 补做清理。`dispatch` 无法在通知结束后或同一通知中重复执行。

`mayClose` 在提交前运行。如果否决或抛错，尚未执行的模型操作会撤销。已由系统独立关闭的窗口仍需对账，即使原通知和后续对账都抛错，也会保留两项异常。

## AppKit

[MacDocumentWindows](../src/macosArm64Main/kotlin/io/github/hshevin/marki/documents/MacDocumentWindows.kt) 持有原生窗口与标签的对应关系。用 `create(tab, title, frame)` 创建，`frame` 为屏幕左下原点的 AppKit 内容矩形，单位为点。已有窗口调用 `register`。启动页等独立窗口传 `allowsTabs = false`。不要直接改写适配器的 `documents`。

若 `create` 通知新增页时抛错，适配器会注销并关闭尚未返回给调用方的窗口。直接 `register` 的已有窗口仍由调用方控制。

用 `show(tab, beside, after)` 放在相邻窗口前后。保留原有 delegate、拖放和内容视图。原生切换、拆并、拖动和标签组变化时调用 `sync`，按系统的 `tabbedWindows` 和 `selectedWindow` 对账。每组首个窗口是当前组键。通过 `documents.owner(tab)` 重新取键，首项可能移动或关闭。

将 `windowShouldClose` 转交 `shouldClose(tab)`，`windowWillClose` 转交 `willClose(tab)`。后一方法注销窗口并仅在已获许可时返回真。原生直接关闭绕过询问时，应用可依据返回值执行兜底保存。已批准的关闭如被撤销，调用 `cancelClose(tab)`。主动调用 `close(tab)` 会先询问，已经确认时用 `closeApproved(tab)`。若系统在 `mayClose` 或 `changed` 回调内已直接关闭窗口，`willClose` 立即撤销原生映射。回调结束后统一对账，原预检失效，仍存活的标签保留。

## GTK 3

在原有 C 桥中包含 [<marki/gtk-documents.h>](../include/marki/gtk-documents.h)，与 [<marki/gtk-host.h>](../include/marki/gtk-host.h) 共用 `-Iinclude`。见[独立 C 用例](../checks/consumer/gtk/documents.c)。`marki_gtk_document_window` 接受 `GtkApplication *` 或 `NULL`，`x = G_MININT` 表示自动定位。位置和尺寸按 GDK 逻辑单位，合成器可忽略定位。

取 `marki_gtk_document_book(window)` 后按宿主需要连接信号和拖放。应用为页面与标签控件设置可见性。`marki_gtk_document_insert` 返回同步回调完成后的实际序号，`marki_gtk_document_present` 选择页面并展示。`marki_gtk_document_remove` 返回余下页数，目标不属于该窗口时返回 -1。迁移页面时在移除前自行持有页面和标签控件的引用，插入目标后再释放。余数为零时先撤销窗口映射，再调用 `marki_gtk_document_destroy`。

## Win32

[WinDocumentWindow.create](../src/mingwX64Main/kotlin/io/github/hshevin/marki/documents/WinDocumentWindow.kt) 使用应用已注册的窗口类、样式和像素尺寸。`handle` 供原有 WNDPROC、D2D 绘制会话和 `WinView` 使用。`show()` 显示或还原窗口，前台焦点由操作系统决定。后台窗口可以 `show(false)`。应用继续处理消息泵和 `WM_CLOSE`。同窗重排不必更换绘制会话。跨窗时取消手势、结束编辑并调用 `WinView.attach(newHandle)`。销毁前先解绑视图和绘制资源，再在所有者线程调用 `destroy()`。框架不会发出 `WM_QUIT`。

自绘标题栏在 `onDrag` 中将表面坐标转换为屏幕坐标查找目标窗口，再转为目标窗口的局部坐标，用 `insertionAt` 求下标并传给 `insertion`。拖动结束时 `onDrag(null)` 清除提示，释放时在 `onDrop` 中重新核对窗口和下标后调用 `DocumentWindows.move`。

## 验证

```sh
./gradlew linkDebugTestMacosArm64
build/bin/macosArm64/debugTest/test.kexe '--ktest_filter=*DocumentWindowsTest*'
MARKI_TEST_DOCUMENT_TABS=1 build/bin/macosArm64/debugTest/test.kexe '--ktest_filter=*MacDocumentWindowsTest.appKitTabOrder*'
cc -std=c11 -Wall -Werror -Iinclude checks/consumer/gtk/documents.c $(pkg-config --cflags --libs gtk+-3.0) -o /tmp/marki-documents
G_DEBUG=fatal-criticals xvfb-run -a /tmp/marki-documents
```

AppKit 拆并用例单独启动进程，保持窗口透明并禁止测试进程激活。Windows 测试使用自有窗口类，筛选 `*DocumentWindowsTest*:*WinDocumentWindowTest*:*WinEmbeddedPressTest*`。
