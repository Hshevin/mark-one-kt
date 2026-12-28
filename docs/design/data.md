# 表格与树

[Table](components/Table.md) 和 [Tree](components/Tree.md) 使用同一个 [DataModel](../../src/commonMain/kotlin/io/github/hshevin/marki/design/DataModel.kt)。表格有固定表头，树的首列带缩进和展开按钮。两者支持等高行、多列、横纵滚动和单元格原生编辑。默认单选，选择由行键和列 ID 表示。它们只依赖 MarkI 与设计系统，不启用面板重排。

## 运行大数据示例

在仓库根目录运行以下命令。Windows 使用 `.\marki.cmd`。窗口中点列标题可依次切换升序、降序和源顺序。点「末行」或按 End，再按 F2 修改名称。点击「更新修订」可观察带排序和筛选的单行更新。

```sh
./marki preview Table
./marki preview Tree --row 101100
./marki inspect Table --row 100000 --width 340 --height 440 --theme dark --tree
./marki inspect Tree --row 50550 --json
./marki screenshot Tree --state pressed --target archive.row.r1.toggle --output tmp/tree.png
./marki check Table --row 100000 --width 360 --height 640 --scale 1.25 --theme dark
```

`--row` 仅用于这两个内置示例，从 1 开始。Kotlin 模型的下标从 0 开始。表格有 100,000 条文档记录。树有 100 个项目，每个项目下 10 个资料夹，每个资料夹下 100 份文档，一共 101,100 个节点。树示例初始全部展开，在「层级」菜单可以全部收起。搜索名称或负责人时保留匹配项的祖先。输入 `100000` 可直达最后一份文档。

## 从一个可运行的配方开始

将下面的代码保存为 `tmp/Library.kt`，运行 `./marki preview --recipe tmp/Library.kt`。模型和搜索字段在工厂中各创建一次。将最后的 `tree` 换为 `table` 可以使用相同的行投影和列定义。平铺数据在创建模型时省略 `parent`。

```kotlin
package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private data class File(val id: String, val name: String, val parent: String? = null, val revision: Int = 1)

fun preview(): Ui.() -> Unit {
    val rows = listOf(File("notes", "笔记"), File("a", "访谈", "notes"), File("b", "调研", "notes"))
    val columns = listOf(
        DataColumn<File>("name", "名称", width = 200.0, weight = 2.0, comparator = compareBy { it.name },
            edit = { file, draft ->
                draft.trim().takeIf { it.isNotEmpty() }?.let { file.copy(name = it, revision = file.revision + 1) }
            }) { it.name },
        DataColumn<File>("version", "修订", comparator = compareBy { it.revision }) { "v${it.revision}" },
    )
    var notice = "选择一个名称，按 F2 编辑"
    val files = DataModel(rows, columns, File::id, parent = File::parent, rowName = File::name,
        onEdit = { notice = "已更新 ${it.name}" })
    files.setExpanded("notes", true)
    val search = TextField("search", "按名称搜索") { term ->
        if (term.isBlank()) files.filter(null)
        else files.filter { it.name.contains(term.trim(), ignoreCase = true) }
    }
    return {
        column("library", padding = Space.MD, size = Size.Grow) {
            searchField(search)
            tree("files", "资料目录", files, size = Size(minHeight = theme.sizes.row * 3, weight = 1.0))
            text("notice", notice, tone = Tone.MUTED, overflow = Overflow.ELLIPSIS)
        }
    }
}
```

## 行身份与更新

- 普通 `List<T>` 入口复制列表并建立键索引。使用不可变记录。行键非空且在整份数据中唯一，允许同名、乱序和子项早于父项出现。缺失父项、循环关系和重复键会被拒绝。一个键始终代表同一个业务对象。切换整个数据集时换用新的模型。
- `model.count` 是当前可导航行数，`totalCount` 是源条数。`model[i]`、`keyAt(i)`、`depthAt(i)` 使用当前投影。`row(key)` 可查隐藏行，`indexOf(key)` 对隐藏或不存在的行返回 -1。根行深度为 0。
- `select(key, column)` 选择可见且启用的行。`select(null)` 清空选择。用 `selectedKey` 和 `selectedColumn` 保存身份。构造模型时可传 `onSelect`，仅在选中键变化时收到新键或 null。筛选隐藏已选行时保留键，`selectedIndex` 变为 -1。显式收起当前选中项的祖先时，选择移到该祖先。删除或禁用已选行时清空选择。
- `expanded(key)` 对叶子或不存在的行返回 null。用 `setExpanded(key, true)` 展开，`expandAll(false)` 一次收起所有分支。筛选期间自动展开匹配路径，临时收起不会影响清除筛选后的状态。
- `sortBy(DataSort("version", ascending = false))` 使用列的比较器。相同值按源顺序排列，树只在同组兄弟项内排序。`sortBy(null)` 恢复源顺序。`filter { … }` 根据记录筛选，`filter(null)` 取消筛选。
- `update(newRow)` 按键更新已有行，找不到目标返回 false。`replace(newRows)` 可以插入、删除、重排或变更父项。已有排序、筛选和仍有效的选中键会延续。编辑、比较、格式化和筛选函数应保持纯粹。外部数据更新在 UI 线程完成，随后调用 `window.invalidate()` 或 `surface.invalidate()`。
- 在表格外操作所选对象时，将键传给按钮的 `subject`。执行时再次核对当前键、可见性和权限，然后从 `row(key)` 取得新值。[Gallery 的更新按钮](../../gallery/src/commonMain/kotlin/gallery/DataRecipes.kt)演示了这一流程。

## 列、编辑和键盘

`DataColumn.width` 为最小逻辑宽度，`weight` 分配剩余空间。权重为 0 时保持列宽。列放不下时横向滚动，标题和正文共用列边界。控件默认沿父列主轴分配剩余高度，最小高度为主题行高的三倍。也可传入固定高度。树默认只在多列时显示表头，可显式传 `showHeader = true`。全文可从单元格读屏名称读取。长文本按单行省略。

| 操作 | 行为 |
| --- | --- |
| 上下键、Home、End、Page Up、Page Down | 按当前顺序移动，跳过禁用行并滚入视区 |
| 表格左右键，树的 Shift 加左右键 | 移到相邻列 |
| 树的右键和左键 | 展开或进入子项，收起或回到父项 |
| 空格 | 选择当前行，树还会切换展开状态 |
| 再次点击所选格、F2 或回车 | 可编辑列打开单行原生字段。只读格可用再次点击或回车执行 `onActivate` |
| 编辑时回车、Esc | 回车提交最终文本，Esc 放弃草稿。组字期间由输入法处理 |
| F6、Tab、Shift+Tab | 独立窗口进入控件导航，前后访问表头、行、展开按钮和可见单元格。空格或回车执行，Esc 退出 |

列的 `edit` 将草稿转换为新记录。返回 null 拒绝本次修改，原值不变。可以用 `editable` 按行关闭编辑。只在提交成功后调用 `onEdit`。移出视口导致编辑器撤下、切换控件、替换快照或关闭窗口时不提交草稿。提交会核对模型、行键、列、行版本、可见性和编辑权限。即使外部写入的内容与原值相同，旧草稿也会失效。窗口工厂保留模型，编辑器由控件与宿主共同维护，避免为每一行常驻一个字段。无宿主的 `UiState()` 只绘制预览。

读屏复用现有的 `LIST`、`ITEM`、`BUTTON`、`FIELD` 和 `SCROLL_BAR` 角色。树在行名中提供层级与展开状态，展开按钮有独立名称，排序按钮说明当前顺序和下一动作。`rowName` 提供横向滚动时仍稳定的行名。可见范围前后至多各一条邻行只提供 `REVEAL`。所有派生控件共用组件 ID 前缀，应用应为它们保留该命名空间。

## 大数据与计数

已具备随机访问和反向索引的数据源可传入 `IndexedRows(count, indexOf, row)`。`indexOf` 必须对存在的键返回对应源下标，对不存在的键返回 -1。`row` 按源下标返回稳定内容。平铺、未排序且未筛选时无需在构造或首帧遍历数据。完整示例见[独立消费端](../../checks/design/src/commonMain/kotlin/starter/DataStarter.kt)。

构建树索引、替换数据和本地筛选会扫描源。排序会读取记录并比较，树按同级分组。展开和收起复用已排序的分组，通过迭代遍历重建可见顺序。这些操作在模型更新时执行。单行更新若不改变父键、筛选结果和排序位置，则直接更新该行版本。对于远程数据，应用可在后台准备新快照和反向索引，切回 UI 线程后调用 `replace`。不要在取行回调内同步访问网络或磁盘。

绘制时直接定位首行，按列宽前缀二分定位首列。每帧只读取可见行和读屏邻行，单元格格式化、布局和文字绘制仅覆盖与视口相交的区域。部分可见的行列计入可见数量。每个控件单独维护滚动位置。普通滚轮到达边缘后由外层页面继续滚动。

`inspect --json` 中的 `data` 提供内置大数据示例当帧的观测值。初始化和模型更新耗时不计入单帧。

| 字段 | 含义 |
| --- | --- |
| `totalRows`、`projectedRows` | 源行数、当前投影行数 |
| `firstRow`、`lastRow` | 当帧首末可见行号，从 1 开始，无可见行时为 0 |
| `rowReads`、`neighbors` | 索引源实际取行次数、只参与读屏的邻行数 |
| `cellReads`、`layoutCells`、`labels` | 单元格格式化次数、布局格数和文字标签数 |
| `layoutRows` | 实际参与布局的行数 |

[视口回归](../../src/commonTest/kotlin/io/github/hshevin/marki/design/DataViewportTest.kt)使用 100 万行 × 1 万列的索引源，分别统计取值、布局、测量和画布文字调用。260 × 172 的测试视口顶部为 3 行 × 3 列，滚动至半行半列位置为 4 行 × 4 列。另有 10 万节点树、外层滚动裁剪和极限下标测试。

```sh
./gradlew :macosArm64Test --tests '*design.*Data*'
./gradlew -p gallery macosArm64Test
./gradlew -p checks/design linkDebugExecutableMacosArm64
checks/design/build/bin/macosArm64/debugExecutable/MarkIStarter.kexe --data --smoke
```

独立程序去掉 `--smoke` 可交互操作。Linux 和 Windows 使用[接入指南](README.md)中的目标任务与可执行文件名，加同样的参数。Linux 安装接入指南列出的 AT-SPI 测试依赖后，运行 `gallery/check-data-linux.sh` 和 `GDK_SCALE=2 gallery/check-data-linux.sh`。每次使用私有显示器和 D-Bus 会话。
