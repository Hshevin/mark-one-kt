#pragma once

#include <atspi/atspi.h>
#include <stdlib.h>

// External test clients only. Call atspi_init() first. Release returned
// accessibles with g_object_unref() and rectangles with g_free().
static inline void tick(void) {
    g_usleep(30000);
    for (int i = 0; i < 100 && g_main_context_iteration(NULL, FALSE); ++i) {}
}

static inline gboolean state(AtspiAccessible *node, AtspiStateType flag) {
    AtspiStateSet *states = atspi_accessible_get_state_set(node);
    gboolean present = atspi_state_set_contains(states, flag);
    g_object_unref(states);
    return present;
}

static inline AtspiAccessible *application(guint pid) {
    AtspiAccessible *desktop = atspi_get_desktop(0);
    for (int retry = 0; retry < 200; ++retry) {
        tick();
        int count = atspi_accessible_get_child_count(desktop, NULL);
        for (int i = 0; i < count; ++i) {
            AtspiAccessible *app = atspi_accessible_get_child_at_index(desktop, i, NULL);
            if (!app) continue;
            if (atspi_accessible_get_process_id(app, NULL) == pid) {
                g_object_unref(desktop);
                return app;
            }
            g_object_unref(app);
        }
    }
    g_error("No AT-SPI application for pid %u", pid);
}

static inline AtspiAccessible *find(AtspiAccessible *root, AtspiRole role, const char *name, int depth) {
    if (!root || depth > 15) return NULL;
    if (role == ATSPI_ROLE_INVALID) {
        char *kind = atspi_accessible_get_role_name(root, NULL);
        char *label = atspi_accessible_get_name(root, NULL);
        g_print("%*s%s %s\n", 2 * depth, "", kind, label);
        g_free(label);
        g_free(kind);
    } else if (atspi_accessible_get_role(root, NULL) == role) {
        char *label = atspi_accessible_get_name(root, NULL);
        gboolean match = !name || (label && g_strstr_len(label, -1, name));
        g_free(label);
        if (match) return g_object_ref(root);
    }
    int count = atspi_accessible_get_child_count(root, NULL);
    for (int i = 0; i < count; ++i) {
        AtspiAccessible *child = atspi_accessible_get_child_at_index(root, i, NULL);
        if (!child) continue;
        AtspiAccessible *match = find(child, role, name, depth + 1);
        g_object_unref(child);
        if (match) return match;
    }
    return NULL;
}

static inline AtspiAccessible *expect(AtspiAccessible *root, AtspiRole role, const char *name) {
    for (int i = 0; i < 100; ++i) {
        tick();
        AtspiAccessible *match = find(root, role, name, 0);
        if (match) return match;
    }
    find(root, ATSPI_ROLE_INVALID, NULL, 0);
    g_error("Missing AT-SPI role %d with name containing %s", role, name ? name : "*");
}

static inline void click(AtspiAccessible *node) {
    AtspiAction *action = atspi_accessible_get_action_iface(node);
    g_assert_nonnull(action);
    g_assert_cmpint(atspi_action_get_n_actions(action, NULL), >, 0);
    char *name = atspi_action_get_action_name(action, 0, NULL);
    g_assert_cmpstr(name, ==, "click");
    g_free(name);
    g_assert_true(atspi_action_do_action(action, 0, NULL));
    g_object_unref(action);
}

static inline AtspiRect *box(AtspiAccessible *node, AtspiCoordType coords) {
    AtspiComponent *component = atspi_accessible_get_component_iface(node);
    g_assert_nonnull(component);
    AtspiRect *r = atspi_component_get_extents(component, coords, NULL);
    g_assert_nonnull(r);
    g_assert_cmpint(r->width, >, 0);
    g_assert_cmpint(r->height, >, 0);
    g_assert_true(atspi_component_contains(component, r->x + r->width / 2, r->y + r->height / 2, coords, NULL));
    g_object_unref(component);
    return r;
}
