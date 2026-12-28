<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# MotionLayer · 组合动效

以自定义进度控制整组的透明度、位移、缩放与旋转。透明度为零时组内不接收输入。

```kotlin
fun Ui.motionLayer(
    id: String, pose: MotionPose, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `pose` | `MotionPose` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleMotionLayer(progress: MotionValue) {
    button("play", "播放") { progress.snapTo(0.0); progress.animateTo(1.0, tween(600)) }
    val t = motion.sample(progress)
    motionLayer("sample", MotionPose(scale = .8 + t * .2, rotationDegrees = 10.0 * (1.0 - t))) {
        button("reset", "复位") { progress.snapTo(0.0) }
    }
}
```

在声明块外创建 MotionValue(0.0)。事件控制播放，sample 负责在播放时刷新。

```sh
./marki preview MotionLayer
./marki inspect MotionLayer --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Animated.kt#L30) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L190) · [组件索引](README.md) · [接入指南](../README.md)
