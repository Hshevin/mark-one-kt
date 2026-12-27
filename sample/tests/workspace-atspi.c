// Independent client. All actions go through the running GTK application's exported AT-SPI tree.
#include <marki/testing/atspi-client.h>
#include <locale.h>

static void press(AtspiAccessible *root, AtspiRole role, const char *label) {
    AtspiAccessible *node = expect(root, role, label);
    click(node);
    g_object_unref(node);
}

static void select_tab(AtspiAccessible *root, const char *name) {
    AtspiAccessible *tab = expect(root, ATSPI_ROLE_LIST_ITEM, name);
    click(tab);
    for (int i = 0; i < 100 && !state(tab, ATSPI_STATE_SELECTED); ++i) tick();
    g_assert_true(state(tab, ATSPI_STATE_SELECTED));
    g_object_unref(tab);
}

static void metric(AtspiAccessible *root, const char *axis, const char *expected) {
    AtspiAccessible *node = expect(root, ATSPI_ROLE_STATIC, axis);
    char *value = NULL;
    for (int i = 0; i < 100; ++i) {
        tick();
        g_free(value);
        value = atspi_accessible_get_description(node, NULL);
        if (g_strcmp0(value, expected) == 0) break;
    }
    g_assert_cmpstr(value, ==, expected);
    g_free(value);
    g_object_unref(node);
}

static void exercise_docks(AtspiAccessible *app, AtspiAccessible *root) {
    AtspiAccessible *grip = expect(root, ATSPI_ROLE_SPLIT_PANE, "调整工具分栏");
    AtspiValue *range = atspi_accessible_get_value_iface(grip);
    g_assert_nonnull(range);
    double x = atspi_value_get_current_value(range, NULL) + 20;
    g_assert_true(atspi_value_set_current_value(range, x, NULL));
    for (int i = 0; i < 100 && atspi_value_get_current_value(range, NULL) != x; ++i) tick();
    g_assert_cmpfloat(atspi_value_get_current_value(range, NULL), ==, x);
    g_object_unref(range);
    g_object_unref(grip);

    press(root, ATSPI_ROLE_PUSH_BUTTON, "属性面板选项");
    press(root, ATSPI_ROLE_MENU_ITEM, "移至独立窗口");
    AtspiAccessible *palette = expect(app, ATSPI_ROLE_FRAME, "面板 1");
    // Xvfb has no window manager. Wait for the driver to activate the new top level.
    for (int i = 0; i < 100 && !state(palette, ATSPI_STATE_ACTIVE); ++i) tick();
    g_assert_true(state(palette, ATSPI_STATE_ACTIVE));
    AtspiAccessible *field = expect(palette, ATSPI_ROLE_ENTRY, "图层名称");
    AtspiEditableText *edit = atspi_accessible_get_editable_text_iface(field);
    g_assert_nonnull(edit);
    g_assert_true(atspi_editable_text_set_text_contents(edit, "从独立窗改名", NULL));
    g_object_unref(edit);
    AtspiText *text = atspi_accessible_get_text_iface(field);
    g_assert_nonnull(text);
    char *value = NULL;
    for (int i = 0; i < 100; ++i) {
        tick();
        g_free(value);
        value = atspi_text_get_text(text, 0, -1, NULL);
        if (g_strcmp0(value, "从独立窗改名") == 0) break;
    }
    g_assert_cmpstr(value, ==, "从独立窗改名");
    g_free(value);
    g_object_unref(text);
    g_object_unref(field);
    g_object_unref(expect(root, ATSPI_ROLE_LIST_ITEM, "从独立窗改名"));
    press(palette, ATSPI_ROLE_PUSH_BUTTON, "属性面板选项");
    press(palette, ATSPI_ROLE_MENU_ITEM, "停靠到右侧");
    g_object_unref(expect(root, ATSPI_ROLE_ENTRY, "图层名称"));
    g_object_unref(palette);
    for (int i = 0; i < 100; ++i) {
        tick();
        AtspiAccessible *old = find(app, ATSPI_ROLE_FRAME, "面板 1", 0);
        if (!old) {
            // Unlike bare Xvfb, Weston owns the keyboard focus. The child can leave the
            // accessibility tree before the compositor activates the receiving surface.
            if (g_strcmp0(g_getenv("GDK_BACKEND"), "wayland") == 0) {
                for (int n = 0; n < 100 && !state(root, ATSPI_STATE_ACTIVE); ++n) tick();
                g_assert_true(state(root, ATSPI_STATE_ACTIVE));
            }
            return;
        }
        g_object_unref(old);
    }
    g_error("Retired palette remained accessible");
}

int main(int argc, char **argv) {
    setlocale(LC_ALL, "");
    g_assert_true(argc == 3 || (argc == 5 && g_str_equal(argv[2], "position")));
    g_assert_cmpint(atspi_init(), ==, 0);
    AtspiAccessible *app = application(atoi(argv[1]));
    AtspiAccessible *root = expect(app, ATSPI_ROLE_FRAME, "MarkI Studio");
    if (argc == 5) {
        metric(root, "X", argv[3]);
        metric(root, "Y", argv[4]);
        g_print("Canvas position %s, %s\n", argv[3], argv[4]);
    } else {
        select_tab(root, "色板");
        select_tab(root, "图层");
    }
    if (g_str_equal(argv[2], "fixed")) {
        g_assert_null(find(root, ATSPI_ROLE_SPLIT_PANE, "分栏", 0));
        g_assert_null(find(root, ATSPI_ROLE_PUSH_BUTTON, "面板选项", 0));
        g_assert_null(find(root, ATSPI_ROLE_PUSH_BUTTON, "关闭工具", 0));
        g_object_unref(expect(root, ATSPI_ROLE_CHECK_BOX, "智能吸附"));
    } else if (g_str_equal(argv[2], "dock")) exercise_docks(app, root);
    g_print("AT-SPI workspace %s passed\n", argv[2]);
    g_object_unref(root);
    g_object_unref(app);
    atspi_exit();
    return 0;
}
