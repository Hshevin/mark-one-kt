// Exercise the public Gallery executable from a separate AT-SPI client process.
#include <marki/testing/atspi-client.h>
#include <locale.h>

int main(int argc, char **argv) {
    g_assert_cmpint(argc, ==, 2);
    setlocale(LC_ALL, "");
    g_assert_cmpint(atspi_init(), ==, 0);
    AtspiAccessible *app = application((guint)strtoul(argv[1], NULL, 10));

    AtspiAccessible *back = expect(app, ATSPI_ROLE_PUSH_BUTTON, "返回");
    AtspiRect *back_box = box(back, ATSPI_COORD_TYPE_WINDOW);
    AtspiAccessible *query = expect(app, ATSPI_ROLE_ENTRY, "搜索文件");
    AtspiRect *field = box(query, ATSPI_COORD_TYPE_WINDOW);
    g_assert_cmpint(back_box->x + back_box->width, <=, field->x);
    g_free(back_box);
    g_free(field);
    g_object_unref(back);
    AtspiEditableText *edit = atspi_accessible_get_editable_text_iface(query);
    g_assert_nonnull(edit);
    g_assert_true(atspi_editable_text_set_text_contents(edit, "资料库", NULL));
    g_object_unref(edit);
    g_object_unref(query);
    g_object_unref(expect(app, ATSPI_ROLE_STATIC, "资料库"));

    AtspiAccessible *toggle = expect(app, ATSPI_ROLE_CHECK_BOX, "自动保存");
    g_assert_true(state(toggle, ATSPI_STATE_CHECKED));
    click(toggle);
    for (int i = 0; i < 100 && state(toggle, ATSPI_STATE_CHECKED); ++i) tick();
    g_assert_false(state(toggle, ATSPI_STATE_CHECKED));
    g_object_unref(toggle);
    AtspiAccessible *disabled = expect(app, ATSPI_ROLE_PUSH_BUTTON, "同步中");
    g_assert_false(state(disabled, ATSPI_STATE_ENABLED));
    g_object_unref(disabled);

    AtspiAccessible *more = expect(app, ATSPI_ROLE_PUSH_BUTTON, "更多");
    click(more);
    g_object_unref(more);
    AtspiAccessible *duplicate = expect(app, ATSPI_ROLE_MENU_ITEM, "创建副本");
    g_assert_null(find(app, ATSPI_ROLE_CHECK_BOX, "自动保存", 0));
    click(duplicate);
    g_object_unref(duplicate);
    g_object_unref(expect(app, ATSPI_ROLE_CHECK_BOX, "自动保存"));

    AtspiAccessible *editor = expect(app, ATSPI_ROLE_LIST_ITEM, "主题编辑器");
    click(editor);
    g_object_unref(editor);
    g_object_unref(expect(app, ATSPI_ROLE_ENTRY, "品牌色"));
    g_object_unref(expect(app, ATSPI_ROLE_PUSH_BUTTON, "复制 Kotlin"));
    g_object_unref(app);
    atspi_exit();
    g_print("MarkI Gallery AT-SPI actions, geometry, names, toggles, menus and editor OK\n");
    return 0;
}
