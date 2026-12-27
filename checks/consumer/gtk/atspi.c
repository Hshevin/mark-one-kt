// A separate test process, after atspi_init(). No GTK headers or app bindings.
#include <marki/testing/atspi-client.h>

void check_button(guint pid, const char *name) {
    AtspiAccessible *app = application(pid);
    AtspiAccessible *button = expect(app, ATSPI_ROLE_PUSH_BUTTON, name);
    g_assert_true(state(button, ATSPI_STATE_ENABLED));
    AtspiRect *bounds = box(button, ATSPI_COORD_TYPE_WINDOW);
    g_free(bounds);
    click(button);
    g_object_unref(button);
    g_object_unref(app);
}
