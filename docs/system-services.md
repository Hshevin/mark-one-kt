# 系统通知、传输活动和本地文件

这些入口属于 Core，导入 `io.github.hshevin.marki.*` 即可。在 UI 线程创建、使用和关闭对象。自管事件循环的应用要继续处理主队列事件，即使所有窗口都已隐藏。无需创建 MarkI 窗口，框架也不会安装或替换 `NSApplication.delegate`。

目前仅 macOS 实现。Windows 和 Linux 上通知与文件操作返回 `UNAVAILABLE`，活动的 `active` 为 `false`，可直接关闭。不会启动桌面服务。

## 接收通知点击

将应用打包为带有稳定 `CFBundleIdentifier` 的签名 `.app`。没有标识符的裸程序在访问通知中心之前就会返回不可用。应用要放在“应用程序”等普通目录，并像双击那样由系统打开。macOS 不认临时目录里的应用，不弹授权窗就直接拒绝，此时 `requestAuthorization` 返回 `FAILED`，权限仍是 `NOT_DETERMINED`。用户从“下载”直接运行刚下载的应用时，系统也可能把它放到临时位置运行，应提示先移到“应用程序”。

在 `main` 中、进入 `runWindow` 或调用 AppKit 的 `finishLaunching` / `run` **之前**创建并持有一个通知对象。这样用户点击旧通知启动应用时，系统已有委托可投递点击。窗口尚未就绪时，先保存 ID，待窗口和传输记录恢复后核对 ID 再显示窗口。应用退出时调用 `close()`。

```kotlin
val notices = systemNotifications { id -> showTransferWhenReady(id) }

// 用户点了“启用通知”才调用
notices.requestAuthorization { status -> updateSettings(status) }

// 有新文件时；同一传输使用相同 ID
val notice = SystemNotification(transferId, "收到文件", fileName, sound = true)
notices.send(notice) { result -> recordNotificationResult(result) }

// 用户已处理该传输
notices.withdraw(transferId)
```

- `availability` 为 `AVAILABLE` 才能使用。通知中心只有一个弱委托，MarkI 在对象存活期间持有它。已有委托时返回 `DELEGATE_BUSY`，原委托保持不变。宿主释放委托后重新创建通知对象。关闭时仅移除自己安装且仍在使用的委托。
- `authorization { ... }` 只查询。结果可能是 `NOT_DETERMINED`、`DENIED`、`AUTHORIZED`、`PROVISIONAL`、`FAILED` 或 `UNAVAILABLE`。仅显式调用 `requestAuthorization` 才向系统申请横幅和声音权限。用户拒绝后可在系统设置里修改。
- `send` 每次检查权限，未决定返回 `NOT_AUTHORIZED`，拒绝返回 `DENIED`。同一非空白 ID 的新通知替换旧通知。`withdraw` 移除待投递和已送达的通知。仍在查权限的发送被替换或撤回时返回 `SUPERSEDED`。`SUBMITTED` 表示请求已提交，实际展示受系统设置和专注模式影响。专注模式下没有横幅和声音，通知只进入通知中心，应用无法得知。需要用户及时处理的事，要同时在状态栏图标和窗口里显示。系统错误返回 `FAILED`。
- 前台默认显示横幅，传 `showInForeground = false` 可关闭前台展示。默认无声。点击回调只处理默认操作，首版没有自定义按钮。
- 系统结果与点击异步回到 UI 线程。服务不可用或委托被占用时直接在调用处返回 `UNAVAILABLE`。重复关闭安全，关闭后状态为 `CLOSED`，不再回调，也不会撤回已提交的通知。

## 传输期间保持活动

```kotlin
val activity = beginActivity("正在接收文件")
try {
    receiveUntilComplete()
} finally {
    activity.close()
}
```

上例中的接收操作应挂起等待后台工作完成，避免阻塞 UI。使用回调时在成功、失败和取消出口都关闭活动。每次传输可以独立持有一个句柄，重复关闭安全。不要在等待连接时一直持有。

默认的 `ActivityLevel.PREVENT_IDLE_SLEEP` 使用 `NSActivityUserInitiated`，避免 App Nap 和空闲系统休眠，允许屏幕关闭。只需防止后台降速时传 `ActivityLevel.ALLOW_IDLE_SLEEP`。这些活动无法阻止合盖、用户主动休眠或关机，也不保证网络吞吐量。

## 在访达中显示或打开

`revealFiles(listOf(path))` 在访达中选中一个或多个文件。`openFile(path)` 用默认应用打开本地文件。**对刚收到或来源不明的文件，优先在访达中显示，不要自动打开。** 确认用户意图并核实文件后再打开。

只接受本地绝对路径。空列表、相对路径、网址、文件 URI、双斜杠开头或含空字符的路径返回 `INVALID_PATH`。不会解释命令字符串。任一文件不存在或系统无法确认其存在时，整批返回 `NOT_FOUND`。默认应用打开失败返回 `FAILED`。`SUBMITTED` 表示已交给系统，无法保证文件随后仍存在。

## 验证

```sh
./gradlew -p checks/consumer linkDebugExecutableMacosArm64
checks/consumer/check-system-macos.sh
```

脚本创建临时签名应用，检查委托占用、授权查询和退出码，并用 `pmset -g assertions` 核对活动建立和释放。默认不会申请权限、发送通知或打开文件。

手动运行 `checks/consumer/check-system-macos.sh --notify`。脚本把测试应用放在 `checks/consumer/build` 下，由系统打开。在弹出的授权窗选“允许”，90 秒内点击随后出现的通知，看到 `Clicked transfer` 即通过。选过“不允许”后系统不再询问，需在“系统设置 › 通知 › MarkI Notification Probe”中打开，再重新运行。验证冷启动时使用安装在固定位置的正式应用，保留一条已送达通知，退出应用，再点击它，核对恢复的传输 ID。
