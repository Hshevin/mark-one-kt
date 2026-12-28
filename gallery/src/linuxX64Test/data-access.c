// External AT-SPI client for the large Gallery examples. No hooks into the application.
#include <marki/testing/atspi-client.h>
#include <locale.h>

static void press(AtspiAccessible *app, const char *name) {
    AtspiAccessible *item = expect(app, ATSPI_ROLE_PUSH_BUTTON, name);
    click(item);
    g_object_unref(item);
}

static void edit(AtspiAccessible *app, const char *name, const char *text) {
    // GTK versions expose the live GtkEntry as TEXT or ENTRY. The idle MarkI field uses ENTRY.
    AtspiAccessible *field = NULL;
    for (int retry = 0; retry < 100 && !field; ++retry) {
        tick();
        field = find(app, ATSPI_ROLE_TEXT, name, 0);
        if (!field) field = find(app, ATSPI_ROLE_ENTRY, name, 0);
    }
    g_assert_nonnull(field);
    AtspiEditableText *editable = atspi_accessible_get_editable_text_iface(field);
    g_assert_nonnull(editable);
    g_assert_true(atspi_editable_text_set_text_contents(editable, text, NULL));
    g_object_unref(editable);
    g_object_unref(field);
}

static void key(const char *name) {
    char *command = g_strconcat("xdotool key ", name, NULL);
    int status = -1;
    g_assert_true(g_spawn_command_line_sync(command, NULL, NULL, &status, NULL));
    g_assert_cmpint(status, ==, 0);
    g_free(command);
    tick();
}

static void table(AtspiAccessible *app) {
    AtspiAccessible *list = expect(app, ATSPI_ROLE_LIST, "文档记录");
    g_assert_cmpint(atspi_accessible_get_child_count(list, NULL), <, 32);
    AtspiAccessible *first = expect(list, ATSPI_ROLE_LIST_ITEM, "调研记录 000001");
    g_assert_true(state(first, ATSPI_STATE_SELECTED));
    AtspiAccessible *cell = expect(first, ATSPI_ROLE_PUSH_BUTTON, "名称，调研记录 000001，可编辑");
    AtspiRect *bounds = box(cell, ATSPI_COORD_TYPE_WINDOW);
    g_assert_cmpint(bounds->width, >, 50);
    g_free(bounds);
    click(cell);
    g_object_unref(cell);
    g_object_unref(first);
    edit(app, "名称，调研记录 000001", "临时草稿");
    key("Escape");
    g_object_unref(expect(list, ATSPI_ROLE_PUSH_BUTTON, "名称，调研记录 000001，可编辑"));
    key("F2");
    edit(app, "名称，调研记录 000001", "更新后的记录");
    key("Return");
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "更新后的记录"));
    press(list, "修订，按下升序");
    press(list, "修订，已升序");
    press(list, "修订，已降序");
    g_object_unref(expect(list, ATSPI_ROLE_PUSH_BUTTON, "修订，按下升序"));
    press(app, "末行");
    AtspiAccessible *last = expect(list, ATSPI_ROLE_LIST_ITEM, "100000");
    g_assert_true(state(last, ATSPI_STATE_SELECTED));
    g_object_unref(last);
    edit(app, "搜索名称或负责人", "更新后的记录");
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "更新后的记录"));
    g_assert_null(find(list, ATSPI_ROLE_LIST_ITEM, "100000", 0));
    g_object_unref(list);
}

static void tree(AtspiAccessible *app) {
    AtspiAccessible *list = expect(app, ATSPI_ROLE_LIST, "项目档案");
    g_assert_cmpint(atspi_accessible_get_child_count(list, NULL), <, 32);
    press(list, "收起 项目 001");
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "项目 001，第 1 级，已收起"));
    press(list, "展开 项目 001");
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "调研记录 000001，第 3 级"));
    key("Home");
    key("Right");
    key("Right");
    AtspiAccessible *selected = expect(list, ATSPI_ROLE_LIST_ITEM, "调研记录 000001");
    g_assert_true(state(selected, ATSPI_STATE_SELECTED));
    g_object_unref(selected);
    edit(app, "搜索名称或负责人", "100000");
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "项目 100，第 1 级，已展开"));
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "资料夹 10，第 2 级，已展开"));
    g_object_unref(expect(list, ATSPI_ROLE_LIST_ITEM, "100000，第 3 级"));
    g_object_unref(list);
}

int main(int argc, char **argv) {
    g_assert_cmpint(argc, ==, 3);
    setlocale(LC_ALL, "");
    g_assert_cmpint(atspi_init(), ==, 0);
    AtspiAccessible *app = application((guint)strtoul(argv[1], NULL, 10));
    if (g_str_equal(argv[2], "Table")) table(app);
    else tree(app);
    g_object_unref(app);
    atspi_exit();
    g_print("MarkI Gallery %s AT-SPI passed\n", argv[2]);
    return 0;
}
