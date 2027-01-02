// cc -O2 -Iinclude src/linuxX64Test/chooser.c $(pkg-config --cflags --libs gtk+-3.0) -lm -o chooser
#include "../nativeInterop/cinterop/gtk.c"

int main(void) {
    GSList *files = NULL;
    g_assert_null(chosen_paths(files));
    for (int i = 4095; i >= 0; --i) {
        char *path = g_strdup_printf("/%0150d/%0150d/中文\n📄.txt", i, i);
        files = g_slist_prepend(files, g_file_new_for_path(path));
        g_free(path);
    }
    char **paths = chosen_paths(files);
    g_assert_nonnull(paths);
    g_assert_cmpuint(g_strv_length(paths), ==, 4096);
    for (int i = 0; i < 4096; ++i) {
        char *expected = g_strdup_printf("/%0150d/%0150d/中文\n📄.txt", i, i);
        g_assert_cmpstr(paths[i], ==, expected);
        g_free(expected);
    }
    marki_dispose_paths(paths);
    files = g_slist_insert(files, g_file_new_for_uri("resource:///missing"), 2048);
    g_assert_null(chosen_paths(files));
    g_slist_free_full(files, g_object_unref);
}
