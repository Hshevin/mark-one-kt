#pragma once

#include <gtk/gtk-a11y.h>

// The widget owns its accessible. Only a request for children activates the Kotlin source.
// All GTK and ATK callbacks run on the GTK main context, including requests from AT-SPI.
typedef struct KitRoot KitRoot;
typedef struct {
    GtkDrawingArea base;
    Kit *host; // NULL for a drawing area mounted directly by another GTK application.
    KitRoot *root;
    void *owner;
    KitAccessAction action;
} KitDrawing;
typedef GtkDrawingAreaClass KitDrawingClass;

struct KitRoot {
    GtkWidgetAccessible base;
    GPtrArray *nodes; // the sole owner of all virtual nodes
    GPtrArray *children;
    AtkObject *focused; // borrowed from nodes
};
typedef GtkWidgetAccessibleClass KitRootClass;

typedef struct {
    AtkObject base;
    KitRoot *root; // borrowed, cleared before the owner drops its reference
    AtkObject *parent;
    GPtrArray *children; // borrowed nodes, in the order returned to ATK
    gint index, previous_index, next_child_index;
    gboolean moved;
    KitAccessNode info;
} KitNode;
typedef AtkObjectClass KitNodeClass;

static void root_component_init(AtkComponentIface *iface);
static void node_component_init(AtkComponentIface *iface);
static void node_action_init(AtkActionIface *iface);
static void range_value_init(AtkValueIface *iface);
static void list_selection_init(AtkSelectionIface *iface);
static void field_text_init(AtkTextIface *iface);
static void field_editable_init(AtkEditableTextIface *iface);
G_DEFINE_TYPE(KitDrawing, marki_drawing, GTK_TYPE_DRAWING_AREA)
G_DEFINE_TYPE_WITH_CODE(KitRoot, marki_root, GTK_TYPE_WIDGET_ACCESSIBLE,
    G_IMPLEMENT_INTERFACE(ATK_TYPE_COMPONENT, root_component_init))
G_DEFINE_TYPE_WITH_CODE(KitNode, marki_node, ATK_TYPE_OBJECT,
    G_IMPLEMENT_INTERFACE(ATK_TYPE_COMPONENT, node_component_init)
    G_IMPLEMENT_INTERFACE(ATK_TYPE_ACTION, node_action_init))

// AT-SPI reports interfaces by GType. A button must not claim to be an editable text or a range.
typedef KitNode KitRange;
typedef KitNodeClass KitRangeClass;
G_DEFINE_TYPE_WITH_CODE(KitRange, marki_range, marki_node_get_type(),
    G_IMPLEMENT_INTERFACE(ATK_TYPE_VALUE, range_value_init))
static void marki_range_class_init(KitRangeClass *klass) { (void)klass; }
static void marki_range_init(KitRange *range) { (void)range; }

typedef KitNode KitList;
typedef KitNodeClass KitListClass;
G_DEFINE_TYPE_WITH_CODE(KitList, marki_list, marki_node_get_type(),
    G_IMPLEMENT_INTERFACE(ATK_TYPE_SELECTION, list_selection_init))
static void marki_list_class_init(KitListClass *klass) { (void)klass; }
static void marki_list_init(KitList *list) { (void)list; }

typedef KitNode KitField;
typedef KitNodeClass KitFieldClass;
G_DEFINE_TYPE_WITH_CODE(KitField, marki_field, marki_node_get_type(),
    G_IMPLEMENT_INTERFACE(ATK_TYPE_TEXT, field_text_init)
    G_IMPLEMENT_INTERFACE(ATK_TYPE_EDITABLE_TEXT, field_editable_init))
static void marki_field_class_init(KitFieldClass *klass) { (void)klass; }
static void marki_field_init(KitField *field) { (void)field; }

static GtkWidget *root_widget(KitRoot *root) {
    return root ? gtk_accessible_get_widget(GTK_ACCESSIBLE(root)) : NULL;
}

static gboolean mapped(KitRoot *root) {
    GtkWidget *widget = root_widget(root);
    return widget && gtk_widget_get_mapped(widget);
}

static KitDrawing *active_area(KitNode *node) {
    GtkWidget *widget = root_widget(node->root);
    if (!widget || !gtk_widget_is_sensitive(widget) || !gtk_widget_get_mapped(widget) ||
        !node->info.enabled) return NULL;
    GtkWidget *window = gtk_widget_get_toplevel(widget);
    GtkWidget *grab = gtk_grab_get_current();
    if (!GTK_IS_WINDOW(window) || !gtk_window_is_active(GTK_WINDOW(window)) ||
        (grab && grab != widget && !gtk_widget_is_ancestor(widget, grab))) return NULL;
    KitDrawing *area = (KitDrawing *)widget;
    if (!area->action || (area->host && (area->host->composing || area->host->ending))) return NULL;
    return area;
}

static gboolean invoke(KitNode *node, int action, const char *value) {
    KitDrawing *area = active_area(node);
    if (!area || !action || !MARKI_CAN(&node->info, action)) return FALSE;
    GtkWidget *widget = GTK_WIDGET(area);
    // A notebook tab may own keyboard focus when the reader first enters this panel.
    // Field focus belongs to the native editor. Any action may close the window synchronously.
    gboolean focus_canvas = action == MARKI_ACT_FOCUS && node->info.role != MARKI_ROLE_FIELD && !gtk_widget_has_focus(widget);
    if (focus_canvas) g_object_ref(widget);
    gboolean accepted = area->action(area->owner, node->info.serial, action, value);
    if (focus_canvas) {
        if (accepted && gtk_widget_get_mapped(widget)) gtk_widget_grab_focus(widget);
        g_object_unref(widget);
    }
    return accepted;
}

static GPtrArray *root_children(KitRoot *root) {
    KitDrawing *area = (KitDrawing *)root_widget(root);
    if (!area || !area->action) return NULL;
    if (!area->root) {
        area->root = g_object_ref(root);
        area->action(area->owner, 0, MARKI_ACT_ENABLE, NULL);
    }
    return root->children;
}

static gint root_count(AtkObject *object) {
    GPtrArray *children = root_children((KitRoot *)object);
    return children ? (gint)children->len : 0;
}

static KitNode *node_at(GPtrArray *children, gint index) {
    return children && index >= 0 && (guint)index < children->len ? children->pdata[index] : NULL;
}

static AtkObject *child_ref(GPtrArray *children, gint index) {
    KitNode *node = node_at(children, index);
    return node ? g_object_ref(ATK_OBJECT(node)) : NULL;
}

static AtkObject *root_child(AtkObject *object, gint index) {
    return child_ref(root_children((KitRoot *)object), index);
}

static AtkObject *node_child(AtkObject *object, gint index) {
    return child_ref(((KitNode *)object)->children, index);
}

static gint node_count(AtkObject *object) {
    GPtrArray *children = ((KitNode *)object)->children;
    return children ? (gint)children->len : 0;
}

static AtkObject *node_parent(AtkObject *object) { return ((KitNode *)object)->parent; }
static gint node_index(AtkObject *object) { return ((KitNode *)object)->index; }

static AtkRole node_role(AtkObject *object) {
    KitAccessNode *info = &((KitNode *)object)->info;
    switch (info->role) {
        case MARKI_ROLE_BUTTON: return ATK_ROLE_PUSH_BUTTON;
        case MARKI_ROLE_ITEM: return ATK_ROLE_LIST_ITEM;
        case MARKI_ROLE_SPLITTER:
        case MARKI_ROLE_DRAG_HANDLE: return ATK_ROLE_SPLIT_PANE;
        case MARKI_ROLE_TEXT: return ATK_ROLE_STATIC;
        case MARKI_ROLE_FIELD: return info->password ? ATK_ROLE_PASSWORD_TEXT :
                                     info->multiline ? ATK_ROLE_TEXT : ATK_ROLE_ENTRY;
        case MARKI_ROLE_MENU: return ATK_ROLE_MENU;
        case MARKI_ROLE_MENU_ITEM: return ATK_ROLE_MENU_ITEM;
        case MARKI_ROLE_LIST: return ATK_ROLE_LIST;
        case MARKI_ROLE_SCROLL_BAR: return ATK_ROLE_SCROLL_BAR;
        case MARKI_ROLE_SLIDER: return ATK_ROLE_SLIDER;
        case MARKI_ROLE_PROGRESS: return ATK_ROLE_PROGRESS_BAR;
        case MARKI_ROLE_GROUP: return ATK_ROLE_GROUPING;
        case MARKI_ROLE_STATUS: return ATK_ROLE_STATUSBAR;
        case MARKI_ROLE_CHECK_BOX: return ATK_ROLE_CHECK_BOX;
        default: return ATK_ROLE_UNKNOWN;
    }
}

static gboolean has_focus(KitNode *node) {
    GtkWidget *widget = root_widget(node->root);
    return node->info.focused && widget && gtk_widget_has_focus(widget);
}

static AtkStateSet *node_states(AtkObject *object) {
    KitNode *node = (KitNode *)object;
    KitAccessNode *info = &node->info;
    AtkStateSet *states = atk_state_set_new();
    if (!node->root) {
        atk_state_set_add_state(states, ATK_STATE_DEFUNCT);
        return states;
    }
    atk_state_set_add_state(states, ATK_STATE_VISIBLE);
    if (!info->offscreen && mapped(node->root)) atk_state_set_add_state(states, ATK_STATE_SHOWING);
    if (info->enabled) {
        atk_state_set_add_state(states, ATK_STATE_ENABLED);
        atk_state_set_add_state(states, ATK_STATE_SENSITIVE);
    }
    if (MARKI_CAN(info, MARKI_ACT_FOCUS)) atk_state_set_add_state(states, ATK_STATE_FOCUSABLE);
    if (has_focus(node)) atk_state_set_add_state(states, ATK_STATE_FOCUSED);
    if (info->role == MARKI_ROLE_CHECK_BOX) {
        atk_state_set_add_state(states, ATK_STATE_CHECKABLE);
        if (info->selected) atk_state_set_add_state(states, ATK_STATE_CHECKED);
    } else {
        if (info->role == MARKI_ROLE_ITEM || info->role == MARKI_ROLE_MENU_ITEM || info->selected)
            atk_state_set_add_state(states, ATK_STATE_SELECTABLE);
        if (info->selected) atk_state_set_add_state(states, ATK_STATE_SELECTED);
    }
    if (info->role == MARKI_ROLE_FIELD) {
        atk_state_set_add_state(states, info->multiline ? ATK_STATE_MULTI_LINE : ATK_STATE_SINGLE_LINE);
        if (info->read_only) atk_state_set_add_state(states, ATK_STATE_READ_ONLY);
        else if (info->enabled) atk_state_set_add_state(states, ATK_STATE_EDITABLE);
    }
    if (info->role == MARKI_ROLE_PROGRESS) {
        atk_state_set_add_state(states, ATK_STATE_READ_ONLY);
        if (info->maximum == info->minimum) atk_state_set_add_state(states, ATK_STATE_INDETERMINATE);
    }
    if (info->role == MARKI_ROLE_SCROLL_BAR || info->role == MARKI_ROLE_SPLITTER || info->role == MARKI_ROLE_SLIDER)
        atk_state_set_add_state(states, info->orientation == MARKI_HORIZONTAL ? ATK_STATE_HORIZONTAL : ATK_STATE_VERTICAL);
    return states;
}

static AtkAttributeSet *integer_attribute(AtkAttributeSet *attributes, const char *key, int value) {
    AtkAttribute *attribute = g_new(AtkAttribute, 1);
    attribute->name = g_strdup(key);
    attribute->value = g_strdup_printf("%d", value);
    return g_slist_prepend(attributes, attribute);
}

static AtkAttributeSet *node_attributes(AtkObject *object) {
    KitAccessNode *info = &((KitNode *)object)->info;
    AtkAttributeSet *attributes = NULL;
    if (info->index >= 0) attributes = integer_attribute(attributes, "posinset", info->index + 1);
    if (info->count > 0) attributes = integer_attribute(attributes, "setsize", info->count);
    return attributes;
}

// GDK 3 and its native entry accessibles use logical coordinates, including at GDK_SCALE=2.
// Query the canvas origin every time so moving the window or changing notebook tabs needs no layout.
static void node_extents(AtkComponent *component, gint *x, gint *y, gint *width, gint *height, AtkCoordType coords) {
    KitNode *node = (KitNode *)component;
    KitAccessNode *info = &node->info;
    int ox = 0, oy = 0, w = 0, h = 0;
    if (info->offscreen || !mapped(node->root)) {
        ox = oy = G_MININT;
    } else {
        GtkWidget *widget = root_widget(node->root);
        int left = MAX(0, (int)floor(info->x)), top = MAX(0, (int)floor(info->y));
        int right = MIN(gtk_widget_get_allocated_width(widget), (int)ceil(info->x + info->w));
        int bottom = MIN(gtk_widget_get_allocated_height(widget), (int)ceil(info->y + info->h));
        if (coords == ATK_XY_PARENT) {
            if (node->parent != ATK_OBJECT(node->root)) {
                KitAccessNode *parent = &((KitNode *)node->parent)->info;
                ox = -MAX(0, (int)floor(parent->x));
                oy = -MAX(0, (int)floor(parent->y));
            }
        } else {
            atk_component_get_extents(ATK_COMPONENT(node->root), &ox, &oy, &w, &h, coords);
        }
        ox += left;
        oy += top;
        w = MAX(0, right - left);
        h = MAX(0, bottom - top);
    }
    if (x) *x = ox;
    if (y) *y = oy;
    if (width) *width = w;
    if (height) *height = h;
}

static gboolean node_contains(AtkComponent *component, gint x, gint y, AtkCoordType coords) {
    gint left, top, w, h;
    node_extents(component, &left, &top, &w, &h, coords);
    return x >= left && y >= top && x < left + w && y < top + h;
}

static AtkObject *hit_child(GPtrArray *children, gint x, gint y, AtkCoordType coords) {
    if (!children) return NULL;
    for (guint i = children->len; i > 0; --i) {
        AtkObject *child = children->pdata[i - 1];
        if (node_contains(ATK_COMPONENT(child), x, y, coords)) return g_object_ref(child);
    }
    return NULL;
}

static AtkObject *root_at(AtkComponent *component, gint x, gint y, AtkCoordType coords) {
    return hit_child(root_children((KitRoot *)component), x, y, coords);
}

static AtkObject *node_at_point(AtkComponent *component, gint x, gint y, AtkCoordType coords) {
    return hit_child(((KitNode *)component)->children, x, y, coords);
}

static gboolean node_focus(AtkComponent *component) {
    return invoke((KitNode *)component, MARKI_ACT_FOCUS, NULL);
}

static gboolean node_scroll_to(AtkComponent *component, AtkScrollType type) {
    (void)type;
    return invoke((KitNode *)component, MARKI_ACT_REVEAL, NULL);
}

static void root_component_init(AtkComponentIface *iface) { iface->ref_accessible_at_point = root_at; }
static void node_component_init(AtkComponentIface *iface) {
    iface->get_extents = node_extents;
    iface->contains = node_contains;
    iface->ref_accessible_at_point = node_at_point;
    iface->grab_focus = node_focus;
    iface->scroll_to = node_scroll_to;
}

// ATK actions have no arguments. SetText and SetValue are separate interfaces.
static const char *action_names[] = {
    [MARKI_ACT_PRESS] = "click", [MARKI_ACT_FOCUS] = "focus", [MARKI_ACT_INCREMENT] = "increment",
    [MARKI_ACT_DECREMENT] = "decrement", [MARKI_ACT_REVEAL] = "show", [MARKI_ACT_DISMISS] = "dismiss"
};

static int action_at(AtkAction *action, int index, const char **name) {
    KitNode *node = (KitNode *)action;
    int count = 0;
    if (!node->root) return 0;
    for (guint i = 1; i < G_N_ELEMENTS(action_names); ++i) {
        if (!action_names[i] || !MARKI_CAN(&node->info, i)) continue;
        if (count++ == index) {
            if (name) *name = action_names[i];
            return i;
        }
    }
    return index < 0 ? count : 0;
}

static gint action_count(AtkAction *action) { return action_at(action, -1, NULL); }
static const char *action_name(AtkAction *action, gint index) {
    const char *name = NULL;
    action_at(action, index, &name);
    return name;
}
static gboolean do_action(AtkAction *action, gint index) {
    return index >= 0 && invoke((KitNode *)action, action_at(action, index, NULL), NULL);
}
static void node_action_init(AtkActionIface *iface) {
    iface->get_n_actions = action_count;
    iface->get_name = action_name;
    iface->get_localized_name = action_name;
    iface->do_action = do_action;
}

static gboolean selected(AtkSelection *selection, gint i) {
    KitNode *child = node_at(((KitNode *)selection)->children, i);
    return child && child->info.selected;
}
static gboolean select_child(AtkSelection *selection, gint i) {
    KitNode *child = node_at(((KitNode *)selection)->children, i);
    if (!child || child->info.role != MARKI_ROLE_ITEM) return FALSE;
    // Selection is idempotent. Activating the same row can finish its open editor.
    if (child->info.selected) return active_area(child) != NULL;
    return invoke(child, MARKI_ACT_PRESS, NULL);
}
static gint selection_count(AtkSelection *selection) {
    int count = 0;
    for (int i = 0; i < node_count(ATK_OBJECT(selection)); ++i)
        if (selected(selection, i)) ++count;
    return count;
}
static AtkObject *selected_child(AtkSelection *selection, gint index) {
    for (int i = 0; i < node_count(ATK_OBJECT(selection)); ++i)
        if (selected(selection, i) && index-- == 0) return node_child(ATK_OBJECT(selection), i);
    return NULL;
}
static void list_selection_init(AtkSelectionIface *iface) {
    iface->add_selection = select_child;
    iface->ref_selection = selected_child;
    iface->get_selection_count = selection_count;
    iface->is_child_selected = selected;
}

static void range_number(GValue *value, double number) {
    g_value_init(value, G_TYPE_DOUBLE);
    g_value_set_double(value, number);
}
static void range_current(AtkValue *obj, GValue *value) { range_number(value, ((KitNode *)obj)->info.current); }
static void range_min(AtkValue *obj, GValue *value) { range_number(value, ((KitNode *)obj)->info.minimum); }
static void range_max(AtkValue *obj, GValue *value) { range_number(value, ((KitNode *)obj)->info.maximum); }
static double range_step(AtkValue *obj) { return ((KitNode *)obj)->info.step; }
static void range_increment(AtkValue *obj, GValue *value) { range_number(value, range_step(obj)); }
static gboolean range_change(AtkValue *obj, double number) {
    if (((KitNode *)obj)->info.role == MARKI_ROLE_PROGRESS) return FALSE;
    char buffer[G_ASCII_DTOSTR_BUF_SIZE];
    return isfinite(number) && invoke((KitNode *)obj, MARKI_ACT_SET_VALUE,
                                      g_ascii_dtostr(buffer, sizeof(buffer), number));
}
static gboolean range_set_current(AtkValue *obj, const GValue *value) {
    return G_VALUE_HOLDS_DOUBLE(value) && range_change(obj, g_value_get_double(value));
}
static void range_set(AtkValue *obj, double number) { range_change(obj, number); }
static void range_get(AtkValue *obj, double *value, char **text) {
    KitAccessNode *info = &((KitNode *)obj)->info;
    if (value) *value = info->current;
    if (text) *text = g_strdup(info->value);
}
static AtkRange *range_bounds(AtkValue *obj) {
    KitAccessNode *info = &((KitNode *)obj)->info;
    return atk_range_new(info->minimum, info->maximum, NULL);
}
static void range_value_init(AtkValueIface *iface) {
    // AT-SPI bridges in use with GTK 3 still call the original GValue methods.
    iface->get_current_value = range_current;
    iface->get_maximum_value = range_max;
    iface->get_minimum_value = range_min;
    iface->get_minimum_increment = range_increment;
    iface->set_current_value = range_set_current;
    iface->get_value_and_text = range_get;
    iface->get_range = range_bounds;
    iface->get_increment = range_step;
    iface->set_value = range_set;
}

// Only inactive fields reach this interface. GTK provides caret, selection and IME access
// as soon as focus creates the native GtkEntry/GtkTextView sibling in the overlay.
static const char *field_value(AtkText *text) {
    KitNode *node = (KitNode *)text;
    return node->root && node->info.value ? node->info.value : "";
}
static gint field_count(AtkText *text) { return g_utf8_strlen(field_value(text), -1); }
static gchar *field_read(AtkText *text, gint start, gint end) {
    int length = field_count(text);
    start = CLAMP(start, 0, length);
    end = end < 0 ? length : CLAMP(end, start, length);
    return g_utf8_substring(field_value(text), start, end);
}
static gunichar field_char(AtkText *text, gint offset) {
    if (offset < 0 || offset >= field_count(text)) return 0;
    return g_utf8_get_char(g_utf8_offset_to_pointer(field_value(text), offset));
}
static gboolean starts_unit(PangoLogAttr attr, AtkTextGranularity unit) {
    if (unit == ATK_TEXT_GRANULARITY_WORD) return attr.is_word_start;
    if (unit == ATK_TEXT_GRANULARITY_SENTENCE) return attr.is_sentence_start;
    return attr.is_mandatory_break;
}
static gchar *field_unit(AtkText *text, gint offset, AtkTextGranularity unit, gint *start, gint *end) {
    int length = field_count(text);
    if (offset < 0 || offset >= length) {
        *start = *end = -1;
        return NULL;
    }
    const char *value = field_value(text);
    *start = offset;
    *end = offset + 1;
    if (unit != ATK_TEXT_GRANULARITY_CHAR) {
        // Pango boundaries and ATK offsets count Unicode characters, not UTF-8 bytes.
        PangoLogAttr *attrs = g_new0(PangoLogAttr, length + 1);
        pango_get_log_attrs(value, -1, -1, pango_language_get_default(), attrs, length + 1);
        while (*start > 0 && !starts_unit(attrs[*start], unit)) --*start;
        while (*end < length && !starts_unit(attrs[*end], unit)) ++*end;
        g_free(attrs);
    }
    return g_utf8_substring(value, *start, *end);
}
static void field_set(AtkEditableText *text, const char *value) {
    KitNode *node = (KitNode *)text;
    if (!node->info.read_only && value) invoke(node, MARKI_ACT_SET_TEXT, value);
}
static void field_text_init(AtkTextIface *iface) {
    iface->get_text = field_read;
    iface->get_character_at_offset = field_char;
    iface->get_character_count = field_count;
    iface->get_string_at_offset = field_unit;
}
static void field_editable_init(AtkEditableTextIface *iface) { iface->set_text_contents = field_set; }

static void node_destroy(GObject *object) {
    KitNode *node = (KitNode *)object;
    g_clear_pointer(&node->children, g_ptr_array_unref);
    g_free((char *)node->info.value);
    G_OBJECT_CLASS(marki_node_parent_class)->finalize(object);
}

static void marki_node_class_init(KitNodeClass *klass) {
    G_OBJECT_CLASS(klass)->finalize = node_destroy;
    klass->get_role = node_role;
    klass->ref_state_set = node_states;
    klass->get_index_in_parent = node_index;
    klass->get_parent = node_parent;
    klass->get_n_children = node_count;
    klass->ref_child = node_child;
    klass->get_attributes = node_attributes;
}

static void marki_node_init(KitNode *node) { node->index = node->previous_index = -1; }

static void root_destroy(GObject *object) {
    KitRoot *root = (KitRoot *)object;
    g_clear_pointer(&root->nodes, g_ptr_array_unref);
    g_clear_pointer(&root->children, g_ptr_array_unref);
    G_OBJECT_CLASS(marki_root_parent_class)->finalize(object);
}

static void marki_root_class_init(KitRootClass *klass) {
    G_OBJECT_CLASS(klass)->finalize = root_destroy;
    ATK_OBJECT_CLASS(klass)->get_n_children = root_count;
    ATK_OBJECT_CLASS(klass)->ref_child = root_child;
}
static void marki_root_init(KitRoot *root) {
    root->children = g_ptr_array_new();
    root->nodes = g_ptr_array_new_with_free_func(g_object_unref);
}

static void notify_focus(KitRoot *root, AtkObject *next) {
    if (root->focused == next) return;
    if (root->focused) atk_object_notify_state_change(root->focused, ATK_STATE_FOCUSED, FALSE);
    root->focused = next;
    if (next) {
        atk_object_notify_state_change(next, ATK_STATE_FOCUSED, TRUE);
        g_signal_emit_by_name(root, "active-descendant-changed", next);
    }
}

static void sync_focus(KitRoot *root) {
    for (guint i = 0; i < root->nodes->len; ++i) {
        KitNode *node = root->nodes->pdata[i];
        if (has_focus(node)) {
            notify_focus(root, ATK_OBJECT(node));
            return;
        }
    }
    notify_focus(root, NULL);
}

static void node_update(KitNode *node, const KitAccessNode *next, long long focus) {
    AtkObject *object = ATK_OBJECT(node);
    KitAccessNode old = node->info;
    KitAccessNode *info = &node->info;
    *info = *next;
    info->name = info->hint = NULL; // AtkObject owns its name and description.
    info->value = next->password ? NULL : g_strdup(next->value);
    info->focused = next->serial == focus;
    const char *description = next->hint;
    if ((!description || !*description) && next->role != MARKI_ROLE_FIELD) description = info->value;
    if (!description) description = "";
    if (g_strcmp0(atk_object_get_name(object), next->name))
        atk_object_set_name(object, next->name ? next->name : "");
    if (g_strcmp0(atk_object_get_description(object), description))
        atk_object_set_description(object, description);
    if (old.serial) {
        if (old.enabled != info->enabled) {
            atk_object_notify_state_change(object, ATK_STATE_ENABLED, info->enabled);
            atk_object_notify_state_change(object, ATK_STATE_SENSITIVE, info->enabled);
        }
        if (old.selected != info->selected) {
            AtkStateType state = info->role == MARKI_ROLE_CHECK_BOX ? ATK_STATE_CHECKED : ATK_STATE_SELECTED;
            atk_object_notify_state_change(object, state, info->selected);
            if (ATK_IS_SELECTION(node->parent)) g_signal_emit_by_name(node->parent, "selection-changed");
        }
        if (old.offscreen != info->offscreen && mapped(node->root))
            atk_object_notify_state_change(object, ATK_STATE_SHOWING, !info->offscreen);
        if (MARKI_CAN(&old, MARKI_ACT_FOCUS) != MARKI_CAN(info, MARKI_ACT_FOCUS))
            atk_object_notify_state_change(object, ATK_STATE_FOCUSABLE, MARKI_CAN(info, MARKI_ACT_FOCUS));
        if (old.x != info->x || old.y != info->y || old.w != info->w || old.h != info->h) {
            AtkRectangle box;
            node_extents(ATK_COMPONENT(node), &box.x, &box.y, &box.width, &box.height, ATK_XY_SCREEN);
            g_signal_emit_by_name(node, "bounds-changed", &box);
        }
        if (info->role == MARKI_ROLE_FIELD) {
            if (old.read_only != info->read_only) {
                atk_object_notify_state_change(object, ATK_STATE_READ_ONLY, info->read_only);
                atk_object_notify_state_change(object, ATK_STATE_EDITABLE, !info->read_only);
            }
            if (g_strcmp0(old.value, info->value)) {
                if (old.value && *old.value)
                    g_signal_emit_by_name(node, "text-changed::delete", 0, (gint)g_utf8_strlen(old.value, -1));
                if (info->value && *info->value)
                    g_signal_emit_by_name(node, "text-changed::insert", 0, (gint)g_utf8_strlen(info->value, -1));
            }
        }
        if (ATK_IS_VALUE(node) && (old.current != info->current || old.maximum != info->maximum ||
                                    old.minimum != info->minimum || old.step != info->step)) {
            g_signal_emit_by_name(node, "value-changed", info->current, info->value);
            g_object_notify(G_OBJECT(node), "accessible-value");
        }
    }
    g_free((char *)old.value);
}

static GType node_type(const KitAccessNode *info) {
    switch (info->role) {
        case MARKI_ROLE_PROGRESS:
            return info->maximum > info->minimum ? marki_range_get_type() : marki_node_get_type();
        case MARKI_ROLE_SPLITTER:
        case MARKI_ROLE_SLIDER:
        case MARKI_ROLE_SCROLL_BAR: return marki_range_get_type();
        case MARKI_ROLE_LIST: return marki_list_get_type();
        case MARKI_ROLE_FIELD: return marki_field_get_type();
        default: return marki_node_get_type();
    }
}

static void retire(KitNode *node) {
    if (node->root->focused == ATK_OBJECT(node)) notify_focus(node->root, NULL);
    node->root = NULL;
    node->parent = NULL;
    node->index = -1;
    g_clear_pointer(&node->children, g_ptr_array_unref);
    g_free((char *)node->info.value);
    node->info.value = NULL;
    atk_object_notify_state_change(ATK_OBJECT(node), ATK_STATE_DEFUNCT, TRUE);
}

// Parents precede children in both snapshots. Hold old references until all removal signals
// have been sent. AT-SPI may retain its own references well beyond that point.
static void publish(KitRoot *root, const KitAccessNode *nodes, int count, long long focus) {
    GPtrArray *old = root->nodes;
    GHashTable *existing = g_hash_table_new(g_int64_hash, g_int64_equal);
    for (guint i = 0; i < old->len; ++i) {
        KitNode *node = old->pdata[i];
        node->previous_index = node->index;
        node->index = -1;
        node->next_child_index = 0;
        if (node->children) g_ptr_array_set_size(node->children, 0);
        g_hash_table_insert(existing, &node->info.serial, node);
    }
    g_ptr_array_set_size(root->children, 0);
    root->nodes = g_ptr_array_new_with_free_func(g_object_unref);
    int next_root_index = 0;
    for (int i = 0; i < count; ++i) {
        const KitAccessNode *info = nodes + i;
        if (info->native_editor) continue;
        KitNode *node = g_hash_table_lookup(existing, &info->serial);
        // AtkValue cannot be added to or removed from a live GObject.
        if (node && G_OBJECT_TYPE(node) != node_type(info)) node = NULL;
        if (node) g_object_ref(node);
        else {
            node = g_object_new(node_type(info), NULL);
            node->root = root;
            g_hash_table_insert(existing, (gpointer)&info->serial, node);
        }
        g_ptr_array_add(root->nodes, node);
        KitNode *parent = info->parent ? g_hash_table_lookup(existing, &info->parent) : NULL;
        if (parent && parent->index < 0) parent = NULL;
        if (parent && !parent->children) parent->children = g_ptr_array_new();
        GPtrArray *children = parent ? parent->children : root->children;
        node->parent = parent ? ATK_OBJECT(parent) : ATK_OBJECT(root);
        node->index = children->len;
        // Inserting or retiring a previous sibling shifts the index without moving this
        // node. Only signal a move when the order of surviving siblings actually changes.
        int *expected = parent ? &parent->next_child_index : &next_root_index;
        node->moved = node->previous_index >= 0 && node->previous_index < *expected;
        if (node->previous_index >= *expected) *expected = node->previous_index + 1;
        g_ptr_array_add(children, node);
    }
    g_hash_table_unref(existing);
    for (guint i = old->len; i > 0; --i) {
        KitNode *node = old->pdata[i - 1];
        if (node->index < 0 || node->moved)
            g_signal_emit_by_name(node->parent, "children-changed::remove", node->previous_index, node);
        if (node->index < 0) retire(node);
    }
    for (int i = 0, j = 0; i < count; ++i)
        if (!nodes[i].native_editor) node_update(root->nodes->pdata[j++], nodes + i, focus);
    for (guint i = 0; i < root->nodes->len; ++i) {
        KitNode *node = root->nodes->pdata[i];
        if (node->previous_index < 0 || node->moved)
            g_signal_emit_by_name(node->parent, "children-changed::add", node->index, node);
    }
    sync_focus(root);
    g_ptr_array_unref(old);
}

void marki_gtk_area_bind(void *drawing, void *owner, KitAccessAction callback) {
    KitDrawing *area = drawing;
    if (!area) return;
    area->action = NULL;
    if (area->root) {
        publish(area->root, NULL, 0, 0);
        g_clear_object(&area->root);
    }
    area->owner = owner;
    area->action = callback;
}

void marki_gtk_area_update(void *drawing, const KitAccessNode *nodes, int count, long long focus) {
    KitDrawing *area = drawing;
    if (!area || !area->action) return;
    // F6 can enable the same semantic tree before a screen reader makes its first query.
    if (!area->root) area->root = (KitRoot *)g_object_ref(gtk_widget_get_accessible(GTK_WIDGET(area)));
    publish(area->root, nodes, count, focus);
}

void marki_access_bind(void *window, void *owner, KitAccessAction callback) {
    marki_gtk_area_bind(((Kit *)window)->canvas, owner, callback);
}
void marki_access_update(void *window, const KitAccessNode *nodes, int count, long long focus) {
    marki_gtk_area_update(((Kit *)window)->canvas, nodes, count, focus);
}

static void drawing_destroy(GtkWidget *widget, gpointer data) {
    (void)data;
    KitDrawing *area = (KitDrawing *)widget;
    marki_gtk_area_bind(area, NULL, NULL);
    if (area->host) area->host->canvas = NULL;
    area->host = NULL;
}

static void drawing_state(GtkWidget *widget, gpointer data) {
    (void)data;
    KitRoot *root = ((KitDrawing *)widget)->root;
    if (!root) return;
    for (guint i = 0; i < root->nodes->len; ++i) {
        KitNode *node = root->nodes->pdata[i];
        if (!node->info.offscreen) {
            atk_object_notify_state_change(ATK_OBJECT(node), ATK_STATE_SHOWING, gtk_widget_get_mapped(widget));
        }
    }
}

static void drawing_focus(GtkWidget *widget, GParamSpec *property, gpointer data) {
    (void)property; (void)data;
    KitRoot *root = ((KitDrawing *)widget)->root;
    if (root) sync_focus(root);
}

static void marki_drawing_class_init(KitDrawingClass *klass) {
    gtk_widget_class_set_accessible_type(GTK_WIDGET_CLASS(klass), marki_root_get_type());
    gtk_widget_class_set_accessible_role(GTK_WIDGET_CLASS(klass), ATK_ROLE_PANEL);
}
static void marki_drawing_init(KitDrawing *area) {
    g_signal_connect(area, "destroy", G_CALLBACK(drawing_destroy), NULL);
    g_signal_connect(area, "notify::has-focus", G_CALLBACK(drawing_focus), NULL);
    g_signal_connect(area, "map", G_CALLBACK(drawing_state), NULL);
    g_signal_connect(area, "unmap", G_CALLBACK(drawing_state), NULL);
}
static GtkWidget *marki_drawing_area(Kit *host) {
    KitDrawing *area = g_object_new(marki_drawing_get_type(), NULL);
    area->host = host;
    return GTK_WIDGET(area);
}

void *marki_gtk_area_create(void) { return g_object_ref_sink(marki_drawing_area(NULL)); }
void marki_gtk_area_release(void *drawing) {
    marki_gtk_area_bind(drawing, NULL, NULL);
    g_object_unref(drawing);
}
