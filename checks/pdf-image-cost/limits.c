/* Link this file without PDFium. Only the six borrowed-object queries
   below are available. The fake tree can represent otherwise invalid data. */
#include <marki/pdf-image-cost.h>
#include <stdio.h>
#include <stdlib.h>

#define CHECK(test) do { if (!(test)) { \
    fprintf(stderr, "check failed on line %d: %s\n", __LINE__, #test); exit(1); \
} } while (0)

typedef struct item {
    int type;
    unsigned width, height;
    int count;
    struct item *children;
} Item;
static int visits, sizes;
static Item objects[4097];

int FPDF_CALLCONV FPDFPage_CountObjects(FPDF_PAGE page) {
    return ((Item *)page)->count;
}

static FPDF_PAGEOBJECT child(Item *parent, unsigned long i) {
    CHECK(parent->count > 0 && i < (unsigned long)parent->count);
    ++visits;
    return parent->children ? (FPDF_PAGEOBJECT)&parent->children[i] : NULL;
}

FPDF_PAGEOBJECT FPDF_CALLCONV FPDFPage_GetObject(FPDF_PAGE page, int i) {
    return child((Item *)page, (unsigned long)i);
}

int FPDF_CALLCONV FPDFFormObj_CountObjects(FPDF_PAGEOBJECT form) {
    return ((Item *)form)->count;
}

FPDF_PAGEOBJECT FPDF_CALLCONV FPDFFormObj_GetObject(FPDF_PAGEOBJECT form, unsigned long i) {
    return child((Item *)form, i);
}

int FPDF_CALLCONV FPDFPageObj_GetType(FPDF_PAGEOBJECT obj) {
    return ((Item *)obj)->type;
}

FPDF_BOOL FPDF_CALLCONV FPDFImageObj_GetImagePixelSize(FPDF_PAGEOBJECT obj,
                                                       unsigned *width, unsigned *height) {
    Item *image = (Item *)obj;
    CHECK(image->type == FPDF_PAGEOBJ_IMAGE);
    ++sizes;
    if (image->count < 0) return 0;
    *width = image->width;
    *height = image->height;
    return 1;
}

static uint64_t cost(Item *items, int n, uint64_t limit) {
    Item root = { .count = n, .children = items };
    visits = sizes = 0;
    return marki_pdf_image_bytes((FPDF_PAGE)&root, limit);
}

int main(void) {
    CHECK(marki_pdf_image_bytes(NULL, 71) == 71);
    CHECK(cost(NULL, 0, 71) == 0);
    CHECK(cost(NULL, -1, 71) == 71);
    CHECK(cost(NULL, 1, 71) == 71);
    Item missing[] = {
        { .type = FPDF_PAGEOBJ_UNKNOWN }, { .type = 100 },
        { FPDF_PAGEOBJ_IMAGE, 1, 1, -1, NULL },
        { .type = FPDF_PAGEOBJ_IMAGE, .width = 1 },
        { .type = FPDF_PAGEOBJ_IMAGE, .height = 1 },
        { .type = FPDF_PAGEOBJ_IMAGE, .width = UINT32_MAX, .height = 1 },
        { .type = FPDF_PAGEOBJ_FORM, .count = -1 },
        { .type = FPDF_PAGEOBJ_FORM, .count = 1 }
    };
    for (size_t i = 0; i < sizeof(missing) / sizeof(missing[0]); ++i)
        CHECK(cost(&missing[i], 1, UINT64_MAX) == UINT64_MAX);

    Item images[] = {
        { .type = FPDF_PAGEOBJ_IMAGE, .width = 20, .height = 15 },
        { .type = FPDF_PAGEOBJ_IMAGE, .width = 20, .height = 15 }
    };
    CHECK(cost(images, 2, 0) == 0 && visits == 0);
    CHECK(cost(images, 2, 1199) == 1199 && sizes == 1);
    CHECK(cost(images, 2, 1200) == 1200 && sizes == 1);
    CHECK(cost(images, 2, 1201) == 1201 && sizes == 2);
    CHECK(cost(images, 2, 2401) == 2400 && sizes == 2);
    images[1].count = -1;
    CHECK(cost(images, 2, 5000) == 5000);
    images[0].width = images[0].height = INT32_MAX;
    images[1] = images[0];
    CHECK(cost(images, 1, UINT64_MAX) == (uint64_t)INT32_MAX * INT32_MAX * 4);
    CHECK(cost(images, 2, UINT64_MAX) == UINT64_MAX);

    for (int i = 0; i < 4097; ++i) objects[i].type = FPDF_PAGEOBJ_TEXT;
    objects[0].type = FPDF_PAGEOBJ_SHADING;
    objects[1].type = FPDF_PAGEOBJ_PATH;
    CHECK(cost(objects, 4096, 9) == 0 && visits == 4096 && !sizes);
    CHECK(cost(objects, 4097, 9) == 9 && !visits);
    Item forms[] = {
        { .type = FPDF_PAGEOBJ_FORM, .count = 2047, .children = objects },
        { .type = FPDF_PAGEOBJ_FORM, .count = 2047, .children = objects }
    };
    CHECK(cost(forms, 2, 9) == 0 && visits == 4096);
    forms[1].count++;
    CHECK(cost(forms, 2, 9) == 9 && visits == 2049);

    for (int i = 0; i < 17; ++i) {
        objects[i] = (Item){ .type = FPDF_PAGEOBJ_FORM, .count = 1, .children = objects + i + 1 };
    }
    CHECK(cost(objects + 1, 1, 9) == 0 && visits == 17);
    CHECK(cost(objects, 1, 9) == 9 && visits == 17);
    objects[0].children = objects;
    CHECK(cost(objects, 1, 9) == 9 && visits == 17);
    puts("ok: failures, saturation, object and depth limits");
    return 0;
}
