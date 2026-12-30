#ifndef MARKI_PDF_ANNOTATIONS_H
#define MARKI_PDF_ANNOTATIONS_H

#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

/*
 * Optional read-only index for an immutable PDF snapshot. No PDF engine,
 * file handles or platform bindings. Only marki_pdf_annotation_pages() below
 * is public. The rest is a strict subset of ISO 32000-1 sections 7.2–7.7.
 *
 * We follow one classic cross-reference table from the final startxref.
 * Unknown syntax, inconsistent identities and resource limits all decline
 * the optimization. Never search content streams for annotation names.
 */
enum {
    MARKI_PA_MAX_OBJECTS = 1048576,
    MARKI_PA_MAX_PAGES = 100000,
    MARKI_PA_MAX_DEPTH = 32
};

struct marki_pa_doc {
    int (*read_at)(void *, uint64_t, unsigned char *, size_t);
    void *context;
    uint64_t length, pos, base;
    size_t buffered, budget;
    int failed;
    unsigned char buffer[1024];

    /* An in-use entry holds (file offset << 16) | generation. Zero means
       absent, free, or already visited. Only catalog and page nodes use it. */
    uint64_t *xref;
    uint32_t capacity;
    uint64_t *kids;
    size_t used, limit;
    unsigned char *pages;
    int count, written;
};

static int marki_pa_peek(struct marki_pa_doc *d) {
    if (d->failed || d->pos >= d->length) return -1;
    if (d->pos < d->base || d->pos - d->base >= d->buffered) {
        uint64_t left = d->length - d->pos;
        size_t n = left < sizeof(d->buffer) ? (size_t)left : sizeof(d->buffer);
        if (n > d->budget || d->read_at(d->context, d->pos, d->buffer, n) != 1) {
            d->failed = 1;
            return -1;
        }
        d->budget -= n;
        d->base = d->pos;
        d->buffered = n;
    }
    return d->buffer[d->pos - d->base];
}

static int marki_pa_take(struct marki_pa_doc *d, int c) {
    if (marki_pa_peek(d) != c) return 0;
    ++d->pos;
    return 1;
}

static int marki_pa_space(int c) {
    return c == 0 || c == '\t' || c == '\n' || c == '\f' || c == '\r' || c == ' ';
}

static int marki_pa_separator(int c) {
    return c < 0 || marki_pa_space(c) || strchr("()<>[]{}/%", c) != NULL;
}

static int marki_pa_skip(struct marki_pa_doc *d) {
    for (;;) {
        int c = marki_pa_peek(d);
        if (marki_pa_space(c)) ++d->pos;
        else if (c == '%') {
            do { ++d->pos; c = marki_pa_peek(d); } while (c >= 0 && c != '\n' && c != '\r');
        } else return c;
    }
}

static int marki_pa_word(struct marki_pa_doc *d, const char *word) {
    while (*word) if (!marki_pa_take(d, *word++)) return 0;
    return marki_pa_separator(marki_pa_peek(d));
}

static int marki_pa_digit(int c) { return c >= '0' && c <= '9'; }

/* Structural integers are unsigned decimal, at most ten digits. */
static int marki_pa_uint(struct marki_pa_doc *d, uint64_t *out) {
    int c = marki_pa_skip(d);
    uint64_t n = 0, start = d->pos;
    while (marki_pa_digit(c)) {
        if (d->pos - start == 10) return 0;
        n = n * 10 + (unsigned)(c - '0');
        ++d->pos;
        c = marki_pa_peek(d);
    }
    *out = n;
    return d->pos != start && marki_pa_separator(c);
}

static int marki_pa_ref(struct marki_pa_doc *d, uint64_t *ref, const char *end) {
    uint64_t number, generation;
    if (!marki_pa_uint(d, &number) || !number || number >= MARKI_PA_MAX_OBJECTS ||
        !marki_pa_uint(d, &generation) || generation >= 65535 ||
        marki_pa_skip(d) != *end || !marki_pa_word(d, end)) return 0;
    *ref = (number << 16) | generation;
    return 1;
}

static int marki_pa_hex(int c) {
    if (marki_pa_digit(c)) return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

/* Decode name escapes before comparing keys, including /Ann#6Fts. */
static int marki_pa_name(struct marki_pa_doc *d, char name[128]) {
    if (!marki_pa_take(d, '/')) return 0;
    size_t n = 0;
    int c;
    while (!marki_pa_separator(c = marki_pa_peek(d))) {
        if (n == 127 || c < 33 || c > 126) return 0;
        ++d->pos;
        if (c == '#') {
            int hi = marki_pa_hex(marki_pa_peek(d));
            if (hi < 0) return 0;
            ++d->pos;
            int lo = marki_pa_hex(marki_pa_peek(d));
            if (lo < 0) return 0;
            ++d->pos;
            c = hi * 16 + lo;
            if (!c) return 0;
        }
        name[n++] = (char)c;
    }
    name[n] = 0;
    return n != 0;
}

static int marki_pa_string(struct marki_pa_doc *d) {
    int level = 1;
    while (level) {
        int c = marki_pa_peek(d);
        if (c < 0) return 0;
        ++d->pos;
        if (c == '\\') {
            if (marki_pa_peek(d) < 0) return 0;
            ++d->pos;
        } else if (c == '(') ++level;
        else if (c == ')') --level;
    }
    return 1;
}

/* Skip exactly one direct value or reference, without following it. */
static int marki_pa_value(struct marki_pa_doc *d, int depth) {
    if (depth > MARKI_PA_MAX_DEPTH) return 0;
    int c = marki_pa_skip(d);
    char name[128];
    if (c == '/') return marki_pa_name(d, name);
    if (c == 't') return marki_pa_word(d, "true");
    if (c == 'f') return marki_pa_word(d, "false");
    if (c == 'n') return marki_pa_word(d, "null");
    if (marki_pa_take(d, '(')) return marki_pa_string(d);
    if (marki_pa_take(d, '[')) {
        while (marki_pa_skip(d) != ']') if (!marki_pa_value(d, depth + 1)) return 0;
        return marki_pa_take(d, ']');
    }
    if (marki_pa_take(d, '<')) {
        if (marki_pa_take(d, '<')) {
            while (marki_pa_skip(d) == '/') {
                if (!marki_pa_name(d, name) || !marki_pa_value(d, depth + 1)) return 0;
            }
            return marki_pa_take(d, '>') && marki_pa_take(d, '>');
        }
        while ((c = marki_pa_peek(d)) != '>') {
            if (!marki_pa_space(c) && marki_pa_hex(c) < 0) return 0;
            ++d->pos;
        }
        return marki_pa_take(d, '>');
    }
    if (marki_pa_digit(c)) {
        uint64_t start = d->pos, ref;
        if (marki_pa_ref(d, &ref, "R")) return 1;
        d->pos = start;
    }
    if (c == '+' || c == '-') ++d->pos;
    int digits = 0, point = 0;
    while (!marki_pa_separator(c = marki_pa_peek(d))) {
        if (marki_pa_digit(c)) ++digits;
        else if (c != '.' || point++) return 0;
        if (digits > 32) return 0;
        ++d->pos;
    }
    return digits != 0;
}

/* Match the final footer backwards rather than guessing an xref from a
   substring. The trailer parser must subsequently end at this very footer. */
static int marki_pa_footer(struct marki_pa_doc *d, uint64_t *table, uint64_t *footer) {
    if (d->length < 32 || d->length > UINT64_C(9999999999)) return 0;
    if (!marki_pa_take(d, '%') || !marki_pa_take(d, 'P') ||
        !marki_pa_take(d, 'D') || !marki_pa_take(d, 'F') || !marki_pa_take(d, '-')) return 0;
    int major = marki_pa_peek(d);
    ++d->pos;
    if (!marki_pa_take(d, '.')) return 0;
    int minor = marki_pa_peek(d);
    if (!((major == '1' && minor >= '0' && minor <= '7') || (major == '2' && minor == '0'))) return 0;
    ++d->pos;
    if (!marki_pa_take(d, '\r') && !marki_pa_take(d, '\n')) return 0;

    /* For files between one and two blocks the two reads overlap. The
       header block contains the start of the tail, but not the footer. */
    if (d->length > sizeof(d->buffer)) d->buffered = 0;
    d->pos = d->length > sizeof(d->buffer) ? d->length - sizeof(d->buffer) : 0;
    if (marki_pa_peek(d) < 0) return 0;
    const unsigned char *b = d->buffer;
    size_t i = d->buffered;
    while (i && marki_pa_space(b[i - 1])) --i;
    if (i < 6 || memcmp(b + i - 5, "%%EOF", 5) || !marki_pa_space(b[i - 6])) return 0;
    i -= 5;
    while (i && marki_pa_space(b[i - 1])) --i;
    size_t end = i;
    while (i && marki_pa_digit(b[i - 1])) --i;
    if (i == end || end - i > 10 || !i || !marki_pa_space(b[i - 1])) return 0;
    *table = 0;
    for (size_t j = i; j < end; ++j) *table = *table * 10 + (b[j] - '0');
    while (i && marki_pa_space(b[i - 1])) --i;
    if (i < 10 || memcmp(b + i - 9, "startxref", 9) || !marki_pa_space(b[i - 10])) return 0;
    *footer = d->base + i - 9;
    return *table >= 9 && *table < *footer;
}

static int marki_pa_line(struct marki_pa_doc *d) {
    while (marki_pa_take(d, ' ') || marki_pa_take(d, '\t')) {}
    if (marki_pa_take(d, '\r')) {
        marki_pa_take(d, '\n');
        return 1;
    }
    return marki_pa_take(d, '\n');
}

static int marki_pa_reserve(struct marki_pa_doc *d, uint32_t end) {
    if (end <= d->capacity) return 1;
    uint32_t n = d->capacity ? d->capacity : 64;
    while (n < end) n *= 2;
    uint64_t *p = (uint64_t *)realloc(d->xref, n * sizeof(*p));
    if (!p) return 0;
    memset(p + d->capacity, 0, (n - d->capacity) * sizeof(*p));
    d->xref = p;
    d->capacity = n;
    return 1;
}

static int marki_pa_table(struct marki_pa_doc *d, uint64_t table, uint64_t footer, uint64_t *catalog) {
    d->pos = table;
    if (!marki_pa_word(d, "xref") || !marki_pa_line(d)) return 0;
    uint64_t end = 0;
    while (marki_pa_digit(marki_pa_skip(d))) {
        uint64_t first, count;
        if (!marki_pa_uint(d, &first) || !marki_pa_uint(d, &count) ||
            first < end || (!end && first) || !count || first + count > MARKI_PA_MAX_OBJECTS ||
            !marki_pa_line(d) || d->pos + count * 20 > footer) return 0;
        end = first + count;
        if (!marki_pa_reserve(d, (uint32_t)end)) return 0;
        for (uint64_t i = first; i < end; ++i) {
            /* A classic record occupies exactly 20 bytes, even with CRLF. */
            uint64_t offset = 0, gen = 0;
            for (int j = 0; j < 16; ++j) {
                int c = marki_pa_peek(d);
                if (j == 10) { if (c != ' ') return 0; }
                else if (!marki_pa_digit(c)) return 0;
                else if (j < 10) offset = offset * 10 + (c - '0');
                else gen = gen * 10 + (c - '0');
                ++d->pos;
            }
            if (gen > 65535 || !marki_pa_take(d, ' ')) return 0;
            if (marki_pa_take(d, 'n')) {
                if (!i || offset < 9 || offset >= table || gen == 65535) return 0;
                d->xref[i] = (offset << 16) | gen;
            } else if (!marki_pa_take(d, 'f')) return 0;
            if (marki_pa_take(d, ' ')) {
                if (!marki_pa_take(d, '\n') && !marki_pa_take(d, '\r')) return 0;
            } else if (!marki_pa_take(d, '\r') || !marki_pa_take(d, '\n')) return 0;
        }
    }
    if (!end || !marki_pa_word(d, "trailer") || marki_pa_skip(d) != '<' ||
        !marki_pa_take(d, '<') || !marki_pa_take(d, '<')) return 0;
    uint64_t size = 0;
    while (marki_pa_skip(d) == '/') {
        char key[128];
        if (!marki_pa_name(d, key)) return 0;
        if (!strcmp(key, "Root")) {
            if (*catalog || !marki_pa_ref(d, catalog, "R")) return 0;
        } else if (!strcmp(key, "Size")) {
            if (size || !marki_pa_uint(d, &size) || size < end || size > MARKI_PA_MAX_OBJECTS) return 0;
        } else if (!strcmp(key, "Prev") || !strcmp(key, "XRefStm") || !strcmp(key, "Encrypt")) {
            return 0;
        } else if (!marki_pa_value(d, 0)) return 0;
    }
    return size && *catalog && marki_pa_take(d, '>') && marki_pa_take(d, '>') &&
           marki_pa_skip(d) == 's' && d->pos == footer;
}

static int marki_pa_open(struct marki_pa_doc *d, uint64_t ref) {
    uint64_t number = ref >> 16;
    if (!number || number >= d->capacity) return 0;
    uint64_t entry = d->xref[number], found;
    if (!entry || (entry & 65535) != (ref & 65535)) return 0;
    d->xref[number] = 0; /* No cycle or duplicate child. */
    d->pos = entry >> 16;
    return marki_pa_digit(marki_pa_peek(d)) && marki_pa_ref(d, &found, "obj") && found == ref &&
           marki_pa_skip(d) == '<' && marki_pa_take(d, '<') && marki_pa_take(d, '<');
}

static int marki_pa_end(struct marki_pa_doc *d) {
    return marki_pa_take(d, '>') && marki_pa_take(d, '>') &&
           marki_pa_skip(d) == 'e' && marki_pa_word(d, "endobj");
}

static int marki_pa_catalog(struct marki_pa_doc *d, uint64_t catalog, uint64_t *root) {
    if (!marki_pa_open(d, catalog)) return 0;
    int typed = 0;
    while (marki_pa_skip(d) == '/') {
        char key[128];
        if (!marki_pa_name(d, key)) return 0;
        if (!strcmp(key, "Type")) {
            if (typed || marki_pa_skip(d) != '/' || !marki_pa_name(d, key) || strcmp(key, "Catalog")) return 0;
            typed = 1;
        } else if (!strcmp(key, "Pages")) {
            if (*root || !marki_pa_ref(d, root, "R")) return 0;
        } else if (!marki_pa_value(d, 0)) return 0;
    }
    return typed && *root && marki_pa_end(d);
}

/* Read each node once. Store child references in document order before
   seeking to their bodies. No content, resources or annotation objects
   are dereferenced, even when their bytes look like a page dictionary. */
static int marki_pa_visit(struct marki_pa_doc *d, uint64_t ref, uint64_t parent, int depth) {
    if (depth > MARKI_PA_MAX_DEPTH || !marki_pa_open(d, ref)) return 0;
    uint64_t owner = 0, count = 0;
    size_t first = d->used;
    enum { UNKNOWN_NODE, LEAF_PAGE, PAGE_TREE } type = UNKNOWN_NODE;
    int annotations = -1;
    while (marki_pa_skip(d) == '/') {
        char key[128];
        if (!marki_pa_name(d, key)) return 0;
        if (!strcmp(key, "Type")) {
            if (type || marki_pa_skip(d) != '/' || !marki_pa_name(d, key)) return 0;
            if (!strcmp(key, "Page")) type = LEAF_PAGE;
            else if (!strcmp(key, "Pages")) type = PAGE_TREE;
            else return 0;
        } else if (!strcmp(key, "Parent")) {
            if (owner || !marki_pa_ref(d, &owner, "R")) return 0;
        } else if (!strcmp(key, "Count")) {
            if (count || !marki_pa_uint(d, &count) || !count || count > (uint64_t)d->count) return 0;
        } else if (!strcmp(key, "Kids")) {
            if (first != d->used || marki_pa_skip(d) != '[' || !marki_pa_take(d, '[')) return 0;
            while (marki_pa_skip(d) != ']') {
                if (d->used == d->limit || !marki_pa_ref(d, &d->kids[d->used], "R")) return 0;
                ++d->used;
            }
            if (first == d->used || !marki_pa_take(d, ']')) return 0;
        } else if (!strcmp(key, "Annots")) {
            if (annotations >= 0) return 0;
            annotations = 1;
            if (marki_pa_skip(d) == '[') {
                ++d->pos;
                if (marki_pa_skip(d) == ']') annotations = 0;
                while (marki_pa_skip(d) != ']') if (!marki_pa_value(d, 0)) return 0;
                ++d->pos;
            } else {
                uint64_t indirect;
                if (!marki_pa_ref(d, &indirect, "R")) return 0;
            }
        } else if (!marki_pa_value(d, 0)) return 0;
    }
    if (!marki_pa_end(d) || owner != parent) return 0;
    size_t end = d->used;
    if (type == LEAF_PAGE) {
        if (!parent || first != end || count || d->written >= d->count) return 0;
        d->pages[d->written++] = (unsigned char)(annotations == 1);
        return 1;
    }
    if (type != PAGE_TREE || !count || first == end || annotations >= 0) return 0;
    int before = d->written;
    for (size_t i = first; i < end; ++i) {
        if (!marki_pa_visit(d, d->kids[i], ref, depth + 1)) return 0;
    }
    return (uint64_t)(d->written - before) == count;
}

/*
 * Use only with the exact, unmodified snapshot and page count opened by
 * the host. Require a valid original xref (for PDFium, check
 * FPDF_DocumentHasValidCrossReferenceTable). Do not use for live edits.
 *
 * read_at must synchronously fill all count bytes and return 1, otherwise
 * return 0. No pointer is retained. pages must have page_count writable
 * bytes separate from the input. On success (1), only zero bytes are
 * known empty. Nonzero pages need the ordinary engine check. On failure
 * (0), ignore the output and check every page.
 */
static inline int marki_pdf_annotation_pages(
    void *context, uint64_t length,
    int (*read_at)(void *, uint64_t offset, unsigned char *out, size_t count),
    int page_count, unsigned char *pages) {
    if (!read_at || !pages || page_count < 1 || page_count > MARKI_PA_MAX_PAGES) return 0;
    struct marki_pa_doc doc;
    memset(&doc, 0, sizeof(doc));
    doc.context = context;
    doc.read_at = read_at;
    doc.length = length;
    doc.budget = 64u * 1024u * 1024u;
    doc.pages = pages;
    doc.count = page_count;
    doc.limit = (size_t)page_count * 2 + 64;
    uint64_t table, footer, catalog = 0, root = 0;
    int ok = marki_pa_footer(&doc, &table, &footer) && marki_pa_table(&doc, table, footer, &catalog) &&
             marki_pa_catalog(&doc, catalog, &root);
    if (ok) {
        doc.kids = (uint64_t *)malloc(doc.limit * sizeof(*doc.kids));
        ok = doc.kids && marki_pa_visit(&doc, root, 0, 0) &&
             doc.written == page_count && !doc.failed;
    }
    free(doc.kids);
    free(doc.xref);
    if (!ok) memset(pages, 1, (size_t)page_count);
    return ok;
}

#endif
