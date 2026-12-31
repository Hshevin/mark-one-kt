# MarkI Scene3D

把已解析的三角网格画到独立的 `RasterImage`，由 `Scene.image` 裁剪、缩放、合成和截图。文件解析、相机手势和静帧缓存由应用负责。普通窗口不引入本模块。

## 接入

应用的 `settings.gradle.kts` 同时 `includeBuild` 同一次提交的 MarkI 根目录和 `scene3d`。在 `commonMain.dependencies` 加入 `implementation("io.github.hshevin:mark-one-kt-scene3d:0.1.0-SNAPSHOT")`。只依赖 MarkI Core。包名为 `io.github.hshevin.marki.scene3d`。

```kotlin
val renderer = Renderer(model)
val frame = renderer.render(Camera(distance = 4f), 960, 640, grid = true)
// 在绘制回调中复用
scene.image(frame, bounds)
// 替换图像或退出时
frame.close()
renderer.close()
```

- 构造时一次性校验和上传。期间不可改动输入数组。模型变化时新建渲染器。相机、物理像素尺寸、背景或显示选项变化时才重新调用 `render`。可在后台串行执行，完成后把图像交给 UI，不跨线程保存 Scene。
- 图像与渲染器各自关闭，旧帧可以在设备关闭后继续绘制。重复关闭安全。参数错误抛 `IllegalArgumentException`。设备不可用、显存分配失败、设备报告丢失、并发绘制或关闭后调用抛 `IllegalStateException`。原生帧失败会关闭实例，保留模型可重建。
- macOS ARM64 使用 Metal。Windows x64 要求 D3D11 硬件功能级别 11.0 和系统 D3DCompiler_47。Linux x64 需 EGL 1.5 和桌面 OpenGL 3.3 开发包与运行库，优先 surfaceless，回退到默认显示的 pbuffer。驱动可能选择软件实现。用 `renderer.samples` 查询 4× MSAA 或 1×。

## 输入

右手系，米，Y 向上，逆时针为正面。矩阵是列主序 Float。Camera 的 yaw、pitch、verticalFov 用弧度，零角从 +Z 看向目标。背景为 MarkI 的 sRGB `Rgba`，默认透明。网格地面位于包围盒底部，`wireframe` 只画模型三角形边。

- `Model(parts, bounds)` 的世界包围盒为 minXYZ、maxXYZ。`Part(mesh, material, world)` 使用仿射世界矩阵。Mesh 的位置 xyz、法线 xyz、切线 xyzw、UV0 xy、线性顶点色 RGBA 分别紧排，Int 索引每三个一组。有光照的模型由解析器补齐法线。缺切线时用屏幕导数，缺顶点色用白色。
- Texture 从左上逐行排列，RGBA8 非预乘。Wrap 可重复、钳位或镜像，过滤可选线性或最近邻。Material 颜色因子为线性值，基础色与自发光贴图按 sRGB 解码。金属粗糙度贴图取线性 G 粗糙度和 B 金属度，遮蔽取 R。法线贴图使用切线空间。固定主光、环境光、GGX 高光和色调映射，unlit 直接编码基础色。
- OPAQUE 忽略透明度，MASK 丢弃低于 cutoff 的片元。BLEND 按部件中心从远到近合成预乘 sRGB，关闭深度写入。相交透明面和同一部件内部的透明三角形可能有排序误差。
- 上传前拒绝非有限数、属性长度不符和越界索引。每模型 1–4096 个部件，合计最多 400 万顶点、1200 万索引、67,108,864 贴图像素，重复引用逐次计入。贴图和输出每边 1–8192，输出最多 16,777,216 像素。解析器需在解码和分配数组前另行限制文件开销。

## 验证

仓库根目录，JDK 21。窗口拖动旋转，滚轮缩放。`--smoke` 自动退出，`--output` 只离屏绘制并验证静帧复用。

```sh
./gradlew --max-workers=3 -p scene3d macosArm64Test linkDebugTestMingwX64
./gradlew --max-workers=3 -p scene3d/checks linkDebugExecutableMacosArm64 linkDebugExecutableMingwX64
scene3d/checks/build/bin/macosArm64/debugExecutable/ModelViewer.kexe --output ring.png
scene3d/checks/build/bin/macosArm64/debugExecutable/ModelViewer.kexe --smoke
scene3d/build/bin/macosArm64/debugTest/test.kexe --ktest_filter='*Benchmark*'
```

Linux 本机改用 `linuxX64Test` 和 `linkDebugExecutableLinuxX64`。从 Mac 交叉编译时两个构建均需 `-PlinuxSysroot=/绝对路径`，在框架的 GTK sysroot 中加入 EGL 和 GL。Windows 在目标机上运行以下产物。

```powershell
& ".\scene3d\build\bin\mingwX64\debugTest\test.exe"
$viewer = ".\scene3d\checks\build\bin\mingwX64\debugExecutable\ModelViewer.exe"
& $viewer --output ring.png
& $viewer --smoke
```

[像素测试](src/commonTest/kotlin/Pixels.kt)使用程序生成的立方体和贴图。[Metal 测量](src/macosArm64Test/kotlin/Benchmark.kt)使用已上传的单部件细分平面，每帧改变角度。预热 5 帧后取 21 帧中位数，分别记录 GPU 命令执行、getBytes 回读和同步整帧耗时，单位毫秒。整帧含图像分配、等待、中心像素检查与关闭，不含窗口合成。
