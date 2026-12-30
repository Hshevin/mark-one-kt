# PDF 批注页查询

[`<marki/pdf-annotations.h>`](../include/marki/pdf-annotations.h) 是独立的 C 头文件。把仓库的 `include` 加到头文件路径即可。适用于已有 PDF 引擎、能按偏移读取不可变快照的宿主。它不打开文件、不加载页面，不依赖 Core、[可选 PDFium 模块](../pdfium/README.md)或解压库。

## 用法

在已有文档串行队列执行一次。传入与引擎所打开文件**完全一致**的快照、文件字节数、读取回调、引擎报告的页数和可写的逐页缓冲区。回调必须在返回前填满指定字节，成功返回 1，失败或短读返回 0。不要让异常穿过 C 回调。函数返回后不持有任何指针。

下面的例子使用宿主已链接的 [PDFium 公开接口](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/public/fpdfview.h)。引擎重建过交叉引用表时直接走原检查。宿主只给没有未保存修改的文档调用这个例子。

```c
#include <fpdfview.h>
#include <marki/pdf-annotations.h>

int read_snapshot(void *snapshot, uint64_t offset, unsigned char *out, size_t count);
void inspect_page(FPDF_DOCUMENT doc, int index);

void inspect_snapshot(FPDF_DOCUMENT doc, void *snapshot, uint64_t length) {
    int count = FPDF_GetPageCount(doc);
    if (count <= 0) return;
    unsigned char *pages = (unsigned char *)malloc((size_t)count);
    int indexed = pages && FPDF_DocumentHasValidCrossReferenceTable(doc) &&
        marki_pdf_annotation_pages(snapshot, length, read_snapshot, count, pages);
    for (int i = 0; i < count; ++i) {
        if (!indexed || pages[i]) inspect_page(doc, i);
    }
    free(pages);
}
```

- 返回 1 时，`pages[i] == 0` 表示页树中第 `i` 页没有 `/Annots`，或直接数组为空。页号从 0 开始。非零表示需要原引擎核查，包括间接数组、链接、表单等。非零值不代表批注数量。
- 返回 0 时忽略整个输出，逐页沿用原来的检查。中途失败也不使用已读部分。不要把失败缓存成空文档。
- 新增或删除批注、调整页序、切换快照或保存后，丢弃旧结果。宿主负责对编辑中的页面继续走原检查。调用方须确保输出区至少有 `count` 字节，与输入互不重叠，并保证快照在调用期间有效。

## 范围和开销

从文件末尾的 `startxref` 定位一份传统交叉引用表，允许按编号递增的稀疏分段。只跟随 `/Root`、`/Pages` 和直接 `/Kids` 数组中的间接引用。按树顺序核对对象号、代次、父节点、各层 `/Count` 和实际页数。解析名称转义、注释、字符串和嵌套值，只在当前页字典本层检查 `/Annots`。不解析正文流或访问字体资源。每次最多预读 1 KiB，可能覆盖相邻流的起始字节。

增量更新、混合或压缩交叉引用、加密、间接 `/Kids`、重复节点、未知语法和超限情况统一回退。该查询只验证用到的结构，不能替代引擎对文件的解析和修复判断。

单次累计读取上限为 64 MiB，文件长度上限为 9,999,999,999 字节。最多 100,000 页，对象编号小于 1,048,576，页树和嵌套值的最大递归深度分别为 32。按最大对象号扩展偏移表，上限 8 MiB。子节点引用最多 `2 × 页数 + 64` 条，每条 8 字节。所有临时分配在调用结束前释放。

## 验证

从仓库根目录运行[独立消费端](../checks/pdf-annotations/test.c)。测试在内存中生成含 226 页、704 个稀疏交叉引用记录的扫描书，以及带批注、变更代次、多层页树和结构异常的小文档。

```sh
mkdir -p build/pdf-annotations
cc -std=c11 -O2 -Wall -Wextra -Werror -Iinclude checks/pdf-annotations/test.c -o build/pdf-annotations/test
build/pdf-annotations/test
```

可选的逐页对照需要宿主自己的 PDFium 公开头文件与库。加 `-DMARKI_CHECK_PDFIUM`，配置头文件和链接路径，保证程序能加载对应动态库。以下为 Linux 示例。

```sh
cc -std=c11 -O2 -Iinclude -DMARKI_CHECK_PDFIUM -I"$PDFIUM_INCLUDE" \
   checks/pdf-annotations/test.c -L"$PDFIUM_LIB" -lpdfium -o build/pdf-annotations/compare
LD_LIBRARY_PATH="$PDFIUM_LIB" build/pdf-annotations/compare
```

对照程序先执行轻量查询，再独立加载每一页，用 [`FPDFPage_GetAnnotCount`](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/public/fpdf_annot.h) 核对。只要引擎查到批注而索引标为可跳过，测试立即失败。
