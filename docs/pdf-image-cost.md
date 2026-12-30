# PDF 图片成本估算

已有 PDFium 宿主可以直接引入 [`<marki/pdf-image-cost.h>`](../include/marki/pdf-image-cost.h)。使用与页面相同的 PDFium 库及其公开头文件，在编译选项中加入 MarkI 的 `include` 目录。无需引入 Core 或可选 PDFium 模块。

```c
#include <marki/pdf-image-cost.h>

uint64_t page_image_cost(FPDF_PAGE page, uint64_t remaining_bytes) {
    return marki_pdf_image_bytes(page, remaining_bytes);
}
```

## 预算和生命周期

在宿主的 PDFium 串行队列调用，传入已加载且仍然有效的页面。函数只在本次调用中借用页面和对象，不创建或关闭页面，不保留指针。宿主继续管理渲染、缓存和释放顺序。若页面内容已编辑，重新估算后再决定是否保留。

- 以原始像素宽 × 高 × 4 字节计入每次出现的图片，包括内联图片和 Form 中的图片。同一个图像资源绘制多次就计入多次。绘制尺寸、裁切和当前缩放不影响计费。未使用的资源不计入。
- `limit` 是本次查询可用的字节数。只有返回值小于 `limit` 时才取得完整估算。若达到预算、传入空页指针、读取失败、尺寸无效、对象类型未知、超过 4096 个对象或超过 16 层 Form，立即返回 `limit`。宿主可让这类页面在本次渲染完成后退出缓存。`limit` 为零时直接返回零。
- 一页的所有对象共享遍历上限。文字、路径和渐变着色占用对象名额，图片成本为零。多张大图累加时先检查剩余容量，结果不会回绕。
- 估算只涵盖页面对象树中的图片。实际缓存可能复用数据，也可能另有压缩流、蒙版、批注外观、字体和渲染缓冲区等开销。即使返回零，也应另设页面数等限制。

## 读取行为

需要 PDFium 导出 [`FPDFImageObj_GetImagePixelSize`](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/public/fpdf_edit.h)。该接口在[上游实现](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/fpdfsdk/fpdf_editimg.cpp)中获取图像对象的[宽高字段](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/core/fpdfapi/page/cpdf_image.h)。估算不请求位图、完整图像元数据或原始压缩流。旧引擎未提供此符号时，请在构建时禁用这个入口。

PDFium 加载页面本身可能读取压缩图像数据。下列验证分别观察页面加载和估算，并用按需 JPEG 读取回调核对估算是否触发额外读取。升级 PDFium 后应重新运行。

## 验证

从仓库根目录运行。`PDFIUM_INCLUDE` 指向含 `fpdf_edit.h` 的公开头文件目录。以下为 Linux 示例。

```sh
mkdir -p build/pdf-image-cost
cc -std=c11 -O2 -Iinclude -I"$PDFIUM_INCLUDE" checks/pdf-image-cost/limits.c \
   -o build/pdf-image-cost/limits
build/pdf-image-cost/limits
cc -std=c11 -O2 -Iinclude -I"$PDFIUM_INCLUDE" checks/pdf-image-cost/test.c \
   -L"$PDFIUM_LIB" -lpdfium -o build/pdf-image-cost/compare
LD_LIBRARY_PATH="$PDFIUM_LIB" build/pdf-image-cost/compare
```

[边界测试](../checks/pdf-image-cost/limits.c)只提供六个对象查询函数，覆盖失败、上限、循环引用、提前停止和整数边界。[真实库测试](../checks/pdf-image-cost/test.c)在内存中生成四页 PDF，并另用 `FPDFImageObj_LoadJpegFile` 接入按需 JPEG。PDFium 161.0.8216.0 在初始化时读取 JPEG 头部，估算新增读取为零，测试末尾查询原始流长度时才读到尾部。这个对照不要求渲染页面。
