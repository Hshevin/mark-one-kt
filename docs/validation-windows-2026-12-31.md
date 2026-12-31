# 2026-12-31 Windows 11 实机验证

基线 `7ecc1b1bac74867218e8ce7a922a32235a21e8d9`。系统报告 Windows 11 家庭中文版 `10.0.26300.10251`，WMI 构建号 26300。i7-12700H，16 GB，单屏 1920 × 1080，96 DPI，360 Hz。RTX 3070 Laptop 驱动 32.0.15.7688，Iris Xe 驱动 32.0.101.6790。

Mac 上用 JDK 21、Gradle Wrapper 和 `--max-workers=3` 交叉链接。根任务 `:linkDebugTestMingwX64` 同时生成核心和组装测试。独立工程用 `linkDebugExecutableMingwX64`，有测试的另加 `linkDebugTestMingwX64`。渲染探针用 `checks/win-renderer/build.sh`。

SSH 会话 0 只做管理、版本和哈希核对。先检查最后输入时间，首次空闲 405 秒。[启动脚本](../tools/validation/windows-session.py)用当前用户的交互令牌运行临时计划任务。每组记录 `(Get-Process -Id $PID).SessionId`，会话不符即停止。复用时先在远端建立独立目录并上传产物，再运行以下命令。探针脚本负责检查空闲状态、限制子进程时长并在失败时抛错。

```sh
python3 tools/validation/windows-session.py "$target" "$directory" probe.ps1 -i "$identity" --session 1 --timeout 360
```

## 结果

按独立用例或命令计数。环境开关未开启而直接返回的用例计入跳过，复跑不重复计数。

| 组 | 会话 | 通过 | 失败 | 跳过 | 说明 |
| --- | ---: | ---: | ---: | ---: | --- |
| mingwX64Test | 1 | 695 | 0 | 2 | 测试器报 697 通过。两项独占指针测试未启用 |
| mingwX64AssemblyTest | 1 | 5 | 0 | 0 | 分层组装 |
| extensions | 1 | 17 | 0 | 0 | 另测独立窗口焦点和缩放 |
| consumer 测试 | 1 | 3 | 0 | 1 | 未操作交互式另存为过滤器 |
| Consumer 普通启动 | 1 | 0 | 1 | 0 | 首次异常，随后独立复跑 3/3 通过 |
| Consumer --modal-probe | 1 | 1 | 1 | 0 | 定向按键通过，微软拼音中文模式下系统按键失败 |
| MarkIStarter | 1 | 3 | 0 | 0 | 默认、数据、原生视图三种 smoke |
| win-renderer | 1 | 2 | 0 | 0 | `--require-hardware` 含软件对照，另跑 `--observe-recovery` |
| drawing | 1 | 4 | 0 | 0 | 2 项测试，导出 1728 × 1236 PNG，重载并关窗 |
| tiles | 1 | 2 | 0 | 0 | `--check`、`--smoke` |
| 交互观察 | 1 | — | — | — | 焦点、拖动、微软拼音按下文记录，无统一通过断言 |

首次核心测试被启动器的 60 秒上限中断。放宽进程时限后完整运行 53.452 秒，退出码 0。另开进程启用 FrameLoop 和剪贴板测试，均通过。剪贴板开始为空，结束后移除清空操作留下的两个 OLE 标记，复核格式数为 0。打印只输出临时 EMF。未启用超大剪贴板压力测试。

## UIA、渲染与帧时钟

- 两项 Wine 失败在实机均通过，两轮结果一致。[系统客户端](../src/mingwX64Test/kotlin/io/github/hshevin/marki/WinWindowTest.kt#L331)取得 Invoke，按钮执行一次，关窗后旧调用失败。[多行 EDIT](../src/mingwX64Test/kotlin/io/github/hshevin/marki/WinViewTest.kt#L578) 的正文为 Draft，UIA 名称为“评论”。未发现需修改的框架或断言，未使用 NVDA。
- 实际 D3D11 设备为 NVIDIA GeForce RTX 3070 Laptop GPU（10de:249d，FL 11.0）。硬件路径 16 次像素读回，DXGI 接受 14 次，遮挡返回 0 次。强制软件路径 14 次读回。子窗口覆盖和移开、调整尺寸、最小化恢复均通过。观察 1.25 秒始终已提交，无额外重绘。遮挡状态码和设备丢失由探针注入，未观察到真实 DXGI 遮挡恢复。
- 自有窗口完全覆盖 extensions 窗口后移开，最小化再恢复，连续 62 次 MoveWindow 改变尺寸后仍响应。F6 聚焦“格式 · PDF”，Tab 依次到“确认格式”“导出质量”并回到格式，Esc 返回窗口。焦点由外部 UIA 客户端读取。另用同版 Win32 后端创建窗口，系统鼠标输入命中右下角 HTBOTTOMRIGHT，拖动后宽高分别增加 120、72 像素，硬件路径绘制 25 次。
- 独立窗口 90 次回调、90 次绘制，嵌入窗口 12 次回调，全部来自 DXGI_VBLANK，无超时或不可用回退。独立窗口首末信号间隔 247.2474 ms，89 个间隔折合 359.96 Hz，中位 2.780 ms。未测屏幕实际呈现帧率。仅有 96 DPI 单屏，合成 144 DPI 消息不计高 DPI 或跨屏验证。

## Consumer 异常与输入法

普通启动首次退出 `0xC000041D`。仅查询本次 Consumer 路径匹配的应用错误，记录为 `RPCRT4.dll+0x2bb37` 的 `0xC0000005` 和 `0xC000041D`。随后三次直接运行、六次带调试器运行都正常绘制并只关闭一次。首次没有调用栈，未能定位到源码行或判定责任方。

模态探针在微软拼音中文模式下通过系统键盘输入 J、7、Tab、回车、J、2、Esc，首次及三次复跑均未在末键后 4 秒内自行退出。另用相同原生后端的自有窗口记录消息，三次 J 均收到 `WM_KEYDOWN / VK_PROCESSKEY (0xE5)`，`ImmGetVirtualKey` 为 0x4A，随后开始组字。根窗口没有活动编辑器时也会发生。[消息循环](../src/nativeInterop/cinterop/win32.cpp)传入 wParam，[键名映射](../src/nativeInterop/cinterop/win32.cpp)无法得到 j，[模态入口](../checks/consumer/src/commonMain/kotlin/consumer/Modal.kt#L29)因此不会打开。直接向所属 HWND 投递按键的对照组连续三次通过，得到 `page enter 7` 和 `page escape 2`，下层字段未变。对照组不验证输入法。没有把输入法处理中的键强制转成应用快捷键。

另用包含同版 `win32.cpp` 的临时原生探针，TSF 报告“微软拼音”。前台窗口和编辑器焦点匹配后用 SendInput 输入 pin，逐项确认 `marki_composing` 为真。没有发送合成 WM_IME 消息。Tab 后仍在组字，回车结束并得到 pin，Esc 取消后为空，空格提交“平”。[编辑器](../src/nativeInterop/cinterop/win32.cpp)跟踪组字状态，[按键入口](../src/nativeInterop/cinterop/win32.cpp)在组字中让输入法处理按键。

组字中用系统鼠标输入点击自有窗口另一处自绘按钮。首次及三轮复测的第一次点击都结束组字并得到 pin，未进入[框架按下回调](../src/nativeInterop/cinterop/win32.cpp)。三轮复测的第二次点击均触发按钮。直接投递鼠标消息的对照会立即触发回调，不能代替系统输入。尚未区分第一次点击由输入法还是窗口系统消费。失去前台时自动停止输入，未发送按键的轮次不计入结果。

结束时检查随机前缀计划任务和目录下进程均为 0，已删除远端临时目录。

## 产物 SHA-256

两端逐项一致。各套测试的 test.exe 按组重命名。末组为临时诊断程序，不随仓库发布。

```text
160ec430fd8382556e95c1ff9615211ce95bea2acc1b0d2693269ddbc26313e0  Tiles.exe
4c2242c81a3f92c96b4c20e2b3d33b9244357497e179473dc69792707e6c834c  MarkIExtensions.exe
57e7cb11a78ebb43a31b5287890dde7d972ba281c4395142a36bc7fe12f08853  core.exe
751cebf0f6bc3a0b08bb38e438dee4910296431fe0d626a045ade2ea5548461c  MarkIDrawing.exe
8f16b643608ab6287118d09cf20821820069fc1ef9bdfb7d8a3923e635119cd5  consumerTests.exe
98cb034990c7331437108436dfc01c933cf1878debcd80106e811d2173261608  MarkIStarter.exe
b8034bfab41a5cfeaf60f46485f83c460569baffc53630402e851f8e221f27ba  extensions.exe
e3701e39529584839887f3dd1e9adb259959c083db6d24840ea46b41e11b5416  MarkIWinTarget.exe
ed683b5f325c272ae29812bb012f58b61039a35c5847fd9280507f7bc8e091ac  assembly.exe
f04cb3e996e7d891a9f0f6c2021661653e1fe64df3bb2310dc59661e4a3827df  drawingTests.exe
fb911220174f0e51894e6400db620ffe79223d019d09e0e98556e30734ab24d1  Consumer.exe

062d80c4a808dceedacd6584dd026c6cb600eb5c3c1d6c78735177b495524663  drag.exe
4d39e387475f1dc53038ec1df51b3de0112374bc5dc8c1f41f91b13b2dbf8dc7  pinyin.exe
572fbea865e0913cbdd637f2140e2d62f4febf0b4cc98a04a83648ac43811bcd  ime.exe
5a25d4d47942b1046cfeb58624a130c071861777106965e52bb4cd3bfcf9db8e  button.exe
742335b181c3d33a4663d20ba03aaa76c5dbe64fa5ea0b9ac08146d710727060  click2.exe
e51612e72f4e9a8ed21010e9c61cc414c6976c3401739105a52d18ca4f97c861  click.exe
ef658a7fcd1f29c3b5dca9ebfba49246defa8d44451bbe58045e431ff0c9fee9  debug.exe
fb02308e8367cfe0f3231bc50e385f9d0e6cfe012ae191467e0f2a7e9d921093  keys.exe
```

## Tab 分支独立验收

只读导出 `08edd3f63cfa09b45b56c8296baed6ef40fa9199`，没有叠加本次输入法修改。同一份临时 Kotlin 应用分别链接两个版本，窗口客户区 420 × 220，每项高 48。会话 1 用系统按键输入，按每个键后读取语义焦点并将 EDIT 屏幕矩形换算到客户区。

| 操作 | 7ecc1b1 | 08edd3f |
| --- | --- | --- |
| F6，再 Tab 和 Shift+Tab | 只在 B0 至 B4 循环 | 正向 B0 至 B8 再回 B0，反向次序正确 |
| 普通 Tab 和 Shift+Tab | 只在 F0 至 F4 循环 | 双向走完 F0 至 F8，原生 EDIT 顶边与字段框一致，滚到底部时 y 为 174 |
| 追加一行，invalidate 后立即 focus | 仍在 F0 | 新字段获焦，原生 EDIT 在 y 为 174 处 |
| 弹窗内双向遍历 | 只到 D2，未进入背景 | 关闭按钮和 D0 至 D8 全部可达，未进入背景 |
| pin 组字中按 Tab，再按 Esc | 保持在 F0，Esc 结束组字 | 保持在新字段，Tab 后仍在组字，Esc 结束组字 |

候选临时应用第一次异常退出，系统记录 ntdll.dll+0x112f75、0xC0000374。相同文件带调试器连续三次完整通过，每次记录 67 个状态。基线 Consumer 也有同一堆错误检测位置，不能据此判定写坏堆的原因相同。

会话 1 的 mingwX64Test 报 735 项通过，含 TabRevealTest 的全部 38 项。另行启用 FrameLoop，未启用独占指针两项和剪贴板一项，实跑 732 项。组装 5/5，extensions 17/17。Tab 功能可以合入，偶发的 Windows 进程异常单独跟踪。

## 独立窗口单键快捷键修复

在同一台实机的会话 1 用 SendInput 重放。TSF 返回“微软拼音”。[独立画布创建后](../src/nativeInterop/cinterop/win32.cpp)用 ImmAssociateContext 只解除画布 HWND 的输入法关联，保存原 HIMC，在 [WM_NCDESTROY](../src/nativeInterop/cinterop/win32.cpp) 交还。画布不接收文字，原生 EDIT、其他子窗口和借用的宿主仍保留各自的关联。没有把 VK_PROCESSKEY 还原成应用命令，收到它时输入法已经接管按键，重放可能同时启动组字和快捷键。

| 自有窗口探针 | 7ecc1b1 | 修复后 |
| --- | --- | --- |
| 中文模式在画布按 J | 收到 VK_PROCESSKEY，原键 0x4A，开始组字 | 应用收到 j，画布没有开始组字 |
| 画布空格、回车、Ctrl+K | 应用收到全部三键 | 同左 |
| 聚焦 EDIT，输入 pin 再按空格 | 组字并提交“平” | 同左 |
| 退出 EDIT 再按 J | 再次开始组字 | 应用收到 j |
| 同线程两个独立画布、原生子 EDIT | 均有关联 | 两个画布无关联，子 EDIT 保有原 HIMC |

借用的 WinView 从一个宿主换到另一个再换回、关闭 Surface、借用和关闭 winToolWindow、观察宿主已有的 EDIT 前后，逐次比较原 HIMC 均相同。

中间版本只解除 HIMC，首次按 J 仍会收到 VK_PROCESSKEY。此时 ImmGetContext 为空，ImmGetVirtualKey 也返回 0xE5。换用 ImmAssociateContextEx 或在 WM_SETFOCUS 再次解绑均未解决。另一次试验在每次创建 HWND 时初始化 COM 单线程单元，快捷键恢复，但顺序执行 WinWindowTest.systemAutomationClientInvokesFromAnotherThreadAndLosesTheClosedWindow 和 WinDataAccessTest.automationProvidersReachSortedRowsNativeEditAndDisclosureChildren 时，12 轮有 11 轮找不到 Documents。未改变 COM 初始化时机的对照两组各 12 轮都通过。

该版本只在独立消息循环首次显示窗口前初始化 COM 单线程单元，使 TSF 在首次激活时可用，并随窗口配对释放。已有宿主选择其他模型时不强制切换。后续改为[每个界面线程进入一次并保留](#启动异常的归因与修正)。完整回归通过，上述两个 UIA 用例另按原顺序连续六轮通过。

在编辑器里用 Ctrl+空格切换到英文，pin 直接写入，组字标志为假。回到画布后 J、空格、回车、Ctrl+K 正常。再通过编辑器切回中文，pin 恢复组字并提交。两版各三轮。正式 Consumer 的 `--modal-probe` 用系统输入连续三轮得到 `page enter 7`、`page escape 2`，下层字段未变。

最终版本 mingwX64Test 报 697 通过，另行启用 FrameLoop。与 Tab 验收同样跳过两项独占指针和一项剪贴板，实跑 694。组装 5/5，MarkIStarter --native --smoke 通过，原生子控件创建和释放各两次。普通 Consumer 正常关闭一次。

## Consumer 关闭异常复查

同一桌面会话 1，每次从独立调试启动器新建 Consumer 进程，等它自行绘制和关窗。外部客户端在启动器的 MTA 线程上用 CUIAutomation 按子进程 PID 核实窗口，重复读取根和首个子元素名称，持有引用直到进程退出。未连接组只关闭本探针的客户端。没有修改 WER。遇到访问冲突、回调异常或未处理异常时，在原机用 MiniDumpWriteDump 写入完整进程内存。

基线未连接组第 149 次报 0xC0000374。转储按 x64 展开表还原 UI 线程，关键调用如下。

```text
SystemWindow.kt:182 → marki_run → WinUia::Tree::message (DefSubclassProc)
→ message (WM_CLOSE, Consumer.exe+0x2060be 调用 DestroyWindow)
→ NtUserDestroyWindow → ImmSetActiveContext → msctf!CtfImeAssociateFocus
→ msctf.dll+0x52cdd → LocalFree → RtlFreeHeap → 0xC0000374
```

[关闭入口](../src/nativeInterop/cinterop/win32.cpp)在销毁有焦点的窗口时进入系统输入法。堆管理器在这里检测到损坏，不能由释放位置推断此前哪条指令写坏了堆。本次调用栈中 Tree 只转发消息，未在执行 UIA 断开，也未出现原先 RPCRT4 的故障位置。

核查 [Tree::message 和 bind](../src/nativeInterop/cinterop/winAccess.h)、[disconnect](../src/nativeInterop/cinterop/winAccess.h) 与 [Element::Release](../src/nativeInterop/cinterop/winAccess.h)。WM_DESTROY 在窗口线程断开，先摘除帧和排队请求，撤掉子类处理，再撤销发布和可用的提供程序，最后释放帧。重复断开遇到空帧返回。仅在本线程成功初始化 COM 后配对反初始化。跨线程的 Element 引用用原子计数，最终析构释放 Tree 引用，不在客户端线程执行 CoUninitialize。未更改 UIA 的断开或释放逻辑。

| 版本 | 外部客户端 | 启动 | 正常退出 | 异常退出 | 确认读到根和子元素 |
| --- | --- | ---: | ---: | ---: | ---: |
| 7ecc1b1 | 无 | 200 | 199 | 1 | — |
| 7ecc1b1 | 有 | 200 | 200 | 0 | 200 |
| c3dc059 | 无 | 220 | 220 | 0 | — |
| c3dc059 | 有 | 220 | 220 | 0 | 214 |

基线用临时启动器。修复版使用下方保留的启动器，每组先跑 200 次，再补 20 次。外部组分别有 5 次和 1 次未在退出前完成两次读取，启动器两批均返回 1。这 6 次不计入确认连接。当前记录不能区分窗口关闭太快和提供程序不可用。初次测试的 RPCRT4.dll+0x2bb37 在这 840 次中未复现。这一轮未能区分是哪处修改起作用，归因见[后续对照](#启动异常的归因与修正)。

[便携启动器](../tools/validation/windows-consumer.cpp)固定运行当前目录下的 Consumer.exe。用同一套 x64 MinGW 工具链构建，链接 dbghelp、ole32 和 oleaut32。远端独立目录中只放自行构建的应用和探针。下例在会话 1 的 PowerShell 探针里执行，给启动脚本传 `--timeout 1500`。检测到最近 20 秒内有输入会停止下一次启动。每组最多保留两份完整转储，只在原机分析，处理后删除。

```sh
x86_64-w64-mingw32-g++ -std=c++17 -O2 -static tools/validation/windows-consumer.cpp \
    -ldbghelp -lole32 -loleaut32 -o windows-consumer.exe
```

```powershell
.\windows-consumer.exe 200
if ($LASTEXITCODE -ne 0) { throw "Consumer validation failed ($LASTEXITCODE)" }
```

第二轮产物 SHA-256 经两端核对。run 前缀为最终修复版，tab 前缀为只读验收版，page 为同一长页的对照。清理前计划任务 0、目录下运行进程 0、转储 1。删除本轮独立目录后复核目录不存在。

```text
b644a26ae3fdc70fc48cb887a89a5893eada5acb072be1b5048b59d37a1e13ee  runAssembly.exe
736f7d17705ed7cb4c6c0551e11b62fe308c4a8c09369cfe138e7629f1aa336f  runConsumer.exe
512fd2142002769bf11bfbcfd2642b38de2f5488f70d7e611ec9b929cd10592a  runCore.exe
bd404dfeba1c2ceed37723fb2e4f442266977de22fc1fb1399b82b915f84b907  runStarter.exe
f4f211c005764016859a673a842043cba4cf2c4378c79aa20dc8a3e5df39705e  runinput.exe
cc7ba8e1ac2b0f748e04d6db4fed826e8db08aaab801520fcabd017af69d4288  windows-consumer.exe
8f941d0348beeef6a367a139e57a2b03010bea3ecd26d950cec35766d47d848a  tabAssembly.exe
5096afd31331edc5210ec159650ed89359e7ba48ef8770dfe1e62ebc23d5b191  tabCore.exe
41d3ee2011fb422eceeb054b049ee522dbd0f2d267e420b3864f8bf1ab90a2b9  tabExtensions.exe
053aa82cb05c334f67cbddb33405fc0487927cec794234392c74070106c1c3fb  pagebase.exe
eb4b8df4d5399a4ff681c922b716eb9c7d70a57a5122a8c101fc37f1f6adcd91  pagetab.exe
d5c395304e2b28003eb2f9ebb5fc48d2dea6b0ec6eeec9c5eaf008ff711c6ba9  enOld.exe
```

## 启动异常的归因与修正

用 Consumer 自行绘制并关窗的过程做成对启动，两个版本交替先后，只统计进程退出码。前台有输入时暂停。同一桌面会话 1，每行的两个版本只差所列修改。

| 对照 | 启动 | 异常退出 |
| --- | ---: | ---: |
| 7ecc1b1 | 1200 | 21 |
| 输入法解绑，消息循环进入 STA | 1200 | 0 |
| 只有输入法解绑 | 600 | 13 |
| 只有消息循环进入 STA | 600 | 0 |
| 只有输入法解绑，复测 | 400 | 10 |
| 输入法解绑，仅读屏绑定和编辑框标注处由 MTA 改为 STA | 400 | 0 |

异常码为 0xC000041D、0xC0000374 和 0xC0000005。最后一行没有消息循环里的初始化，说明起因是读屏绑定把界面线程带入 MTA。提供程序声明了 [UseComThreading](https://learn.microsoft.com/en-us/windows/win32/api/uiautomationcore/ne-uiautomationcore-provideroptions)，只有界面线程是 STA 时，系统才会把查询送回这个线程。没有逐条指令定位内存损坏，以上结论来自对照，不是转储分析。输入法解绑只解决单键快捷键，与崩溃无关。

现在 [enterApartment](../src/nativeInterop/cinterop/win32.cpp) 在每个界面线程上只初始化一次并保留到线程结束，消息循环、读屏绑定和编辑框标注共用。前文按窗口反复进出的试验在 12 轮中有 11 轮找不到 Documents。改为保留后，两个用例按原顺序 12 轮全部通过。

合并后的代码再启动 600 次，异常退出 0 次。会话 1 的 mingwX64Test 报 755 项通过，独占指针等环境开关未启用的用例仍直接返回。

嵌入宿主若在绑定前已进入 MTA，框架不会更改，仍有同样风险。宿主应在[创建窗口前进入 STA](../README.md#嵌入已有窗口)。
