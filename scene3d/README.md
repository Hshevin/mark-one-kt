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
- Texture 从左上逐行排列，RGBA8 非预乘。Wrap 可重复、钳位或镜像。三端生成到 1×1 的完整 mip 链，sRGB 颜色在线性空间降采样。默认缩小时用三线性过滤，放大时用双线性。`linearFilter = false` 取最近层的最近像素。Material 颜色因子为线性值，基础色与自发光贴图按 sRGB 解码。金属粗糙度贴图取线性 G 粗糙度和 B 金属度，遮蔽取 R。法线贴图使用切线空间。固定主光、环境光、GGX 高光和色调映射，unlit 直接编码基础色。
- OPAQUE 忽略透明度，MASK 丢弃低于 cutoff 的片元。BLEND 按部件中心从远到近合成预乘 sRGB，关闭深度写入。相交透明面和同一部件内部的透明三角形可能有排序误差。

## 资源与上限

- 上传前拒绝非有限数、属性长度不符和越界索引。每模型 1–4096 个部件。相同 Mesh 对象只校验、打包、上传一次，合计最多 400 万顶点、1200 万索引。顶点 64 字节，索引 4 字节。每个部件仍独立绘制。
- 同一 Texture 对象在基础色和自发光槽位共用一份 sRGB 资源，在其余槽位共用一份线性资源。两种用途各计一份。同内容的不同对象各自计入，解析器应复用对象。共享范围限单个 Renderer。
- 贴图每边 1–8192，基础层合计最多 67,108,864 像素。每层宽高分别除二向下取整，最小为 1。含基础层的整条链合计最多 100,663,296 像素，按 RGBA8 估算为 384 MiB。单张 4096² 约 85.33 MiB，跨两种色彩空间约 170.67 MiB。设备对齐、驱动缓存和上传副本另计。
- 输出每边 1–8192，最多 16,777,216 像素。4× 颜色和深度附件按每像素合计 32 字节估算，解析后的颜色、CPU 图像和 Windows 暂存纹理各 4 字节。解析器需在解码和分配数组前另行限制文件开销。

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

[像素测试](src/nativeTest/kotlin/Pixels.kt)覆盖共享图集、棋盘格缩小和故障后重建。Windows 默认让 D3D11 选择系统硬件适配器，遵循机器的显示和功耗配置。仅测试程序读取进程环境变量 `MARKI_TEST_GPU`，设为 `intel` 或 `nvidia` 可指定对应厂商的首块硬件适配器。基准输出设备实际名称。

[三端测量](src/nativeTest/kotlin/Benchmark.kt)将同一细分网格平铺为 200 个部件，16 种材质共用一张 1024² 贴图，分别用于基础色和金属粗糙度。每帧改变相机角度，预热 5 帧后取 21 帧中位数，排除无效时间戳。整帧含图像分配、绘制、等待、回读、中心像素检查与关闭，不含上传和窗口合成。

GPU 时间来自 Metal 命令缓冲区、D3D11 时间戳或 GL 时间查询。回读在 Metal 和 GL 计同步读取耗时，在 D3D11 计 GPU 暂存复制加 CPU 逐行复制，Map 等待计入整帧。三列分别取中位数，单位毫秒。
