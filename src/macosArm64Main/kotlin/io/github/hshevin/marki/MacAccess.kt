@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class,
    kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.mac.KitAccessElementProtocol
import io.github.hshevin.marki.mac.marki_view_attribute
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.native.ref.WeakReference

/** AppKit queries run on the main thread. Only a query, never a paint, starts collecting a tree. */
class MacAccess(view: NSView, private val source: AccessibilitySource) {
    companion object {
        // NSView's old AXChildren getter traverses subviews even if accessibilityChildren is overridden.
        fun viewAttribute(view: NSView, attribute: String): Any? = when (attribute) {
            NSAccessibilityChildrenAttribute, NSAccessibilityChildrenInNavigationOrderAttribute -> view.accessibilityChildren()
            NSAccessibilityVisibleChildrenAttribute -> view.accessibilityVisibleChildren()
            NSAccessibilityRoleAttribute -> view.accessibilityRole()
            else -> marki_view_attribute(view, attribute)
        }
    }

    private val owner = WeakReference(view)
    private var lifetime = AccessLifetime()
    private var enabled = false
    private var detached = false
    private var snapshot: Semantics? = null
    private var nodes = emptyMap<Long, SemanticNode>()
    private var groups = emptyMap<Long, List<SemanticNode>>()
    private val elements = mutableMapOf<Long, Element>()
    private var nativeSerial: Long? = null
    /** Origin of a translated drawing context inside the host view, in points. */
    var origin: Pt = Pt.ZERO

    /** AppKit already implements text selection, editing and protected content on this element. */
    var editor: NSAccessibilityProtocol? = null
        set(value) {
            if (field == value) return
            field?.setAccessibilityParent(null)
            field = value
            if (enabled) update(source.semantics, editorChanged = true)
        }

    /** The modal view has a separate tree and can outlive the current key window. */
    var overlay: NSView? = null
        set(value) {
            if (field == value) return
            lifetime.retire()
            lifetime = AccessLifetime()
            field = value
            val parent = owner.get() ?: return
            if (enabled) {
                NSAccessibilityPostNotification(parent, NSAccessibilityLayoutChangedNotification)
                NSAccessibilityPostNotification(value ?: focusedElement() ?: parent,
                    NSAccessibilityFocusedUIElementChangedNotification)
            }
        }

    private val view: NSView? get() {
        if (detached) return null
        val parent = owner.get() ?: return null
        val window = parent.window ?: return null
        val selected = window.tabGroup?.selectedWindow
        return parent.takeUnless { it.hiddenOrHasHiddenAncestor || selected != null && selected != window }
    }

    private fun query() {
        if (detached || enabled) return
        enabled = true
        source.enableSemantics()
        sync()
    }

    /** Publish after a frame or when the semantic source signals a change. */
    fun sync() {
        if (enabled && !detached) update(source.semantics)
    }

    private fun update(next: Semantics, editorChanged: Boolean = false) {
        val old = snapshot
        if (detached || !editorChanged && old === next) return
        val previous = nodes
        snapshot = next
        nodes = next.nodes.associateBy { it.serial }
        groups = next.nodes.groupBy { it.parent }
        val input = editor
        val fieldId = (source as? Surface)?.editingId ?: input?.accessibilityIdentifier()
        nativeSerial = if (input == null) null else next.nodes.firstOrNull {
            it.info.role == Role.FIELD && (if (fieldId == null) it.info.nativeEditor else it.info.id == fieldId)
        }?.serial
        val retired = elements.values.filter { nodes[it.serial]?.info?.nativeEditor != false || it.serial == nativeSerial }
        retired.forEach { elements.remove(it.serial) }
        for (node in next.nodes) if (node.serial != nativeSerial && !node.info.nativeEditor) {
            elements.getOrPut(node.serial) { Element(this, node.serial) }
        }
        if (input != null) {
            val node = nodes[nativeSerial]
            input.setAccessibilityParent(node?.let { parent(it.serial) } ?: owner.get())
            if (node != null) {
                input.setAccessibilityLabel(node.info.name)
                input.setAccessibilityIdentifier(node.info.id)
            }
        }
        retired.forEach { NSAccessibilityPostNotification(it, NSAccessibilityUIElementDestroyedNotification) }
        val root = view ?: return
        if (overlay != null) return
        var layout = editorChanged || previous.keys != nodes.keys
        for (node in next.nodes) {
            val before = previous[node.serial]?.info ?: continue
            val info = node.info
            if (before == info) continue
            val element = elements[node.serial] ?: continue
            if (before.name != info.name) NSAccessibilityPostNotification(element, NSAccessibilityTitleChangedNotification)
            if (before.value != info.value || before.range != info.range || before.selected != info.selected) {
                NSAccessibilityPostNotification(element, NSAccessibilityValueChangedNotification)
            }
            if (before.selected != info.selected) NSAccessibilityPostNotification(parent(node.serial) ?: root,
                NSAccessibilitySelectedChildrenChangedNotification)
            if (before.count != info.count) NSAccessibilityPostNotification(element, NSAccessibilityRowCountChangedNotification)
            if (before.at != info.at || before.offscreen != info.offscreen || before.enabled != info.enabled) layout = true
        }
        if (layout) NSAccessibilityPostNotification(root, NSAccessibilityLayoutChangedNotification)
        if (old?.focus != next.focus || editorChanged) NSAccessibilityPostNotification(focusedElement() ?: root,
            NSAccessibilityFocusedUIElementChangedNotification)
    }

    fun detach() {
        if (detached) return
        lifetime.retire()
        detached = true
        editor = null
        overlay = null
        snapshot = null
        nodes = emptyMap()
        groups = emptyMap()
        val retired = elements.values.toList()
        elements.clear()
        retired.forEach { NSAccessibilityPostNotification(it, NSAccessibilityUIElementDestroyedNotification) }
    }

    fun children(visible: Boolean = false): List<Any> {
        if (view == null) return emptyList()
        overlay?.let { return listOf(it) }
        query()
        val native = (view as? MacView)?.childViews
        val children = if (native.isNullOrEmpty()) childrenOf(0L, visible)
            else childrenOf(0L, visible) + native.flatMap { it.elements }
        val input = editor
        return if (input != null && nativeSerial == null) children + input else children
    }

    fun focused(): Any? {
        if (view == null) return null
        overlay?.let { return it.accessibilityFocusedUIElement() ?: it }
        (view as? MacView)?.childViews?.firstOrNull { it.focused }?.let { child ->
            return child.elements.firstNotNullOfOrNull { it.accessibilityFocusedUIElement() } ?: child.elements.firstOrNull()
        }
        query()
        return focusedElement()
    }

    private fun focusedElement(): Any? = snapshot?.focus?.let(::element) ?: editor

    fun hit(point: CValue<NSPoint>): Any? {
        val parent = view ?: return null
        overlay?.let { return it.accessibilityHitTest(point) ?: it }
        (parent as? MacView)?.childViews?.asReversed()?.firstNotNullOfOrNull { it.hit(point) }?.let { return it }
        query()
        val windowPoint = parent.window?.convertPointFromScreen(point) ?: return null
        val local = parent.convertPoint(windowPoint, fromView = null).useContents { Pt(x, y) } - origin
        // AppKit gives a scrolling NSTextView the frame of the entire document. Prefer the clipped
        // field in the snapshot and only consult the native viewport before its first layout.
        val input = editor
        if (input != null && nativeSerial == null) {
            val rect = if (input is NSTextView) NSAccessibilityFrameInView(input, input.visibleRect)
                else input.accessibilityFrame()
            if (NSPointInRect(point, rect)) return input
        }
        val node = snapshot?.nodes?.lastOrNull { !it.info.offscreen && it.info.at.contains(local) }
        return node?.let { element(it.serial) }
    }

    private fun element(serial: Long): Any? = if (serial == nativeSerial) editor else elements[serial]
    private fun parent(serial: Long): Any? = nodes[serial]?.parent?.let { if (it == 0L) view else element(it) }
    private fun childrenOf(serial: Long, visible: Boolean = false, selected: Boolean = false) =
        groups[serial].orEmpty().mapNotNull {
            if (visible && it.info.offscreen || selected && !it.info.selected) null else element(it.serial)
        }

    /** Old client references have neither a live node nor a path to a replacement with the same id. */
    private class Element(access: MacAccess, val serial: Long) : NSAccessibilityElement(), KitAccessElementProtocol {
        private val owner = WeakReference(access)
        private val tree get() = owner.get()?.takeIf { it.elements[serial] === this && it.overlay == null && it.view != null }
        private val info get() = tree?.nodes?.get(serial)?.info
        private fun allows(act: Act) = info?.let { it.enabled && act in it.acts } == true
        private fun perform(act: Act, text: String? = null): Boolean {
            val access = tree ?: return false
            if ((access.editor as? NSTextView)?.hasMarkedText() == true) return false
            if (!allows(act)) return false
            val lifetime = access.lifetime
            val weakOwner = owner
            return access.source.performWhileActive(serial, act, text) {
                lifetime() && weakOwner.get()?.view != null
            }
        }

        override fun accessibilityNotifiesWhenDestroyed() = true
        override fun isAccessibilityElement() = info != null
        override fun accessibilityIdentifier() = info?.id
        override fun accessibilityLabel() = info?.name
        override fun accessibilityHelp() = info?.hint
        override fun accessibilityRole() = when (info?.role) {
            Role.BUTTON -> NSAccessibilityButtonRole
            Role.CHECK_BOX -> NSAccessibilityCheckBoxRole
            Role.DRAG_HANDLE -> if (info?.range != null) NSAccessibilitySliderRole else NSAccessibilitySplitterRole
            Role.SPLITTER -> NSAccessibilitySplitterRole
            Role.STATUS -> if (info?.range != null) NSAccessibilityProgressIndicatorRole else NSAccessibilityStaticTextRole
            Role.TEXT -> NSAccessibilityStaticTextRole
            Role.FIELD -> if (info?.multiline == true) NSAccessibilityTextAreaRole else NSAccessibilityTextFieldRole
            Role.GROUP -> NSAccessibilityGroupRole
            Role.ITEM -> NSAccessibilityRowRole
            Role.MENU -> NSAccessibilityMenuRole
            Role.MENU_ITEM -> NSAccessibilityMenuItemRole
            Role.LIST -> NSAccessibilityListRole
            Role.SCROLL_BAR -> NSAccessibilityScrollBarRole
            null -> NSAccessibilityUnknownRole
        }
        override fun accessibilitySubrole() = if (info?.password == true) NSAccessibilitySecureTextFieldSubrole else null
        override fun accessibilityRoleDescription() = NSAccessibilityRoleDescription(accessibilityRole(), accessibilitySubrole())
        override fun isAccessibilityProtectedContent() = info?.password == true
        override fun isAccessibilityEnabled() = info?.enabled == true
        override fun isAccessibilitySelected() = info?.selected == true
        override fun isAccessibilityFocused() = tree?.snapshot?.focus == serial
        override fun accessibilityParent() = tree?.parent(serial)
        override fun accessibilityWindow() = tree?.view?.window
        override fun accessibilityTopLevelUIElement() = accessibilityWindow()
        override fun accessibilityFrame(): CValue<NSRect> {
            val access = tree ?: return NSZeroRect.readValue()
            val view = access.view ?: return NSZeroRect.readValue()
            val area = info?.at ?: return NSZeroRect.readValue()
            // Both AppKit and the kit use points, including on Retina displays.
            return NSAccessibilityFrameInView(view, area.translate(access.origin.x, access.origin.y).native())
        }
        override fun accessibilityChildren() = tree?.childrenOf(serial)
        override fun accessibilityChildrenInNavigationOrder() = accessibilityChildren()
        override fun accessibilityVisibleChildren() = tree?.childrenOf(serial, visible = true)
        override fun accessibilitySelectedChildren() = tree?.childrenOf(serial, selected = true)
        override fun accessibilityIndex() = info?.index?.toLong() ?: -1L
        override fun accessibilityRowCount() = info?.count?.toLong() ?: 0L
        private val numericRange get() = info?.range?.takeUnless {
            info?.role == Role.STATUS && it.minimum == it.maximum
        }
        override fun accessibilityOrientation() = when (info?.range?.orientation) {
            Axis.HORIZONTAL -> NSAccessibilityOrientationHorizontal
            Axis.VERTICAL -> NSAccessibilityOrientationVertical
            null -> NSAccessibilityOrientationUnknown
        }
        override fun accessibilityMinValue() = numericRange?.let { NSNumber(double = it.minimum) }
        override fun accessibilityMaxValue() = numericRange?.let { NSNumber(double = it.maximum) }
        override fun accessibilityValue(): Any? {
            val node = info ?: return null
            if (node.password) return null
            if (node.range != null) return numericRange?.let { NSNumber(double = it.current) }
            return when (node.role) {
                Role.CHECK_BOX -> NSNumber(bool = node.selected)
                Role.TEXT, Role.STATUS -> node.value ?: node.name
                else -> node.value
            }
        }

        override fun setAccessibilityFocused(accessibilityFocused: Boolean) {
            if (accessibilityFocused) perform(if (allows(Act.FOCUS)) Act.FOCUS else Act.REVEAL)
        }
        override fun setAccessibilitySelected(accessibilitySelected: Boolean) {
            if (accessibilitySelected && info?.role == Role.ITEM && !isAccessibilitySelected()) perform(Act.PRESS)
        }
        override fun setAccessibilitySelectedChildren(accessibilitySelectedChildren: List<*>?) {
            val child = accessibilitySelectedChildren?.singleOrNull() as? Element ?: return
            if (child.accessibilityParent() === this) child.setAccessibilitySelected(true)
        }
        override fun setAccessibilityValue(accessibilityValue: Any?) {
            when (accessibilityValue) {
                is String -> if (info?.readOnly == false) perform(Act.SET_TEXT, accessibilityValue)
                is NSNumber -> perform(Act.SET_VALUE, accessibilityValue.doubleValue.toString())
                is Number -> perform(Act.SET_VALUE, accessibilityValue.toDouble().toString())
            }
        }
        override fun accessibilityPerformPress() = when {
            allows(Act.PRESS) -> perform(Act.PRESS)
            allows(Act.REVEAL) -> perform(Act.REVEAL)
            info?.role == Role.FIELD -> perform(Act.FOCUS)
            else -> false
        }
        override fun accessibilityPerformPick() = info?.role == Role.ITEM && perform(Act.PRESS)
        override fun accessibilityPerformIncrement() = perform(Act.INCREMENT)
        override fun accessibilityPerformDecrement() = perform(Act.DECREMENT)
        override fun accessibilityPerformCancel() = perform(Act.DISMISS)

        // Older AX clients ask by attribute/action name. Reuse the same getters and capability checks.
        override fun accessibilityAttributeNames(): List<*> {
            val item = info ?: return emptyList<String>()
            return buildList<String?> {
                addAll(listOf(NSAccessibilityRoleAttribute, NSAccessibilityRoleDescriptionAttribute,
                    NSAccessibilityIdentifierAttribute, NSAccessibilityDescriptionAttribute, NSAccessibilityParentAttribute,
                    NSAccessibilityWindowAttribute, NSAccessibilityTopLevelUIElementAttribute, NSAccessibilityPositionAttribute,
                    NSAccessibilitySizeAttribute, NSAccessibilityFocusedAttribute, NSAccessibilityEnabledAttribute,
                    NSAccessibilitySelectedAttribute))
                if (item.hint != null) add(NSAccessibilityHelpAttribute)
                if (item.password) add(NSAccessibilitySubroleAttribute)
                if (item.role == Role.FIELD || accessibilityValue() != null) add(NSAccessibilityValueAttribute)
                if (numericRange != null) addAll(listOf(NSAccessibilityMinValueAttribute, NSAccessibilityMaxValueAttribute,
                    NSAccessibilityOrientationAttribute))
                if (item.index >= 0) add(NSAccessibilityIndexAttribute)
                if (item.role == Role.LIST) add(NSAccessibilityRowCountAttribute)
                if (tree?.groups?.containsKey(serial) == true || item.role == Role.LIST) {
                    addAll(listOf(NSAccessibilityChildrenAttribute, NSAccessibilityChildrenInNavigationOrderAttribute,
                        NSAccessibilityVisibleChildrenAttribute, NSAccessibilitySelectedChildrenAttribute))
                }
            }.filterNotNull()
        }
        override fun accessibilityAttributeValue(attribute: String): Any? = when (attribute) {
            NSAccessibilityRoleAttribute -> accessibilityRole()
            NSAccessibilitySubroleAttribute -> accessibilitySubrole()
            NSAccessibilityRoleDescriptionAttribute -> accessibilityRoleDescription()
            NSAccessibilityIdentifierAttribute -> accessibilityIdentifier()
            NSAccessibilityDescriptionAttribute -> accessibilityLabel()
            NSAccessibilityHelpAttribute -> accessibilityHelp()
            NSAccessibilityParentAttribute -> accessibilityParent()
            NSAccessibilityWindowAttribute, NSAccessibilityTopLevelUIElementAttribute -> accessibilityWindow()
            NSAccessibilityPositionAttribute -> NSValue.valueWithPoint(accessibilityFrame().useContents { origin.readValue() })
            NSAccessibilitySizeAttribute -> NSValue.valueWithSize(accessibilityFrame().useContents { size.readValue() })
            NSAccessibilityFocusedAttribute -> NSNumber(bool = isAccessibilityFocused())
            NSAccessibilityEnabledAttribute -> NSNumber(bool = isAccessibilityEnabled())
            NSAccessibilitySelectedAttribute -> NSNumber(bool = isAccessibilitySelected())
            NSAccessibilityValueAttribute -> accessibilityValue()
            NSAccessibilityMinValueAttribute -> accessibilityMinValue()
            NSAccessibilityMaxValueAttribute -> accessibilityMaxValue()
            NSAccessibilityOrientationAttribute -> when (info?.range?.orientation) {
                Axis.HORIZONTAL -> NSAccessibilityHorizontalOrientationValue
                Axis.VERTICAL -> NSAccessibilityVerticalOrientationValue
                null -> null
            }
            NSAccessibilityIndexAttribute -> NSNumber(long = accessibilityIndex())
            NSAccessibilityRowCountAttribute -> NSNumber(long = accessibilityRowCount())
            NSAccessibilityChildrenAttribute, NSAccessibilityChildrenInNavigationOrderAttribute -> accessibilityChildren()
            NSAccessibilityVisibleChildrenAttribute -> accessibilityVisibleChildren()
            NSAccessibilitySelectedChildrenAttribute -> accessibilitySelectedChildren()
            else -> null
        }
        override fun accessibilityIsAttributeSettable(attribute: String) = when (attribute) {
            NSAccessibilityFocusedAttribute -> isAccessibilitySelectorAllowed(NSSelectorFromString("setAccessibilityFocused:"))
            NSAccessibilitySelectedAttribute -> isAccessibilitySelectorAllowed(NSSelectorFromString("setAccessibilitySelected:"))
            NSAccessibilitySelectedChildrenAttribute -> isAccessibilitySelectorAllowed(NSSelectorFromString("setAccessibilitySelectedChildren:"))
            NSAccessibilityValueAttribute -> isAccessibilitySelectorAllowed(NSSelectorFromString("setAccessibilityValue:"))
            else -> false
        }
        override fun accessibilitySetValue(value: Any?, forAttribute: String) {
            if (!accessibilityIsAttributeSettable(forAttribute)) return
            when (forAttribute) {
                NSAccessibilityFocusedAttribute -> setAccessibilityFocused(value == true || (value as? NSNumber)?.boolValue == true)
                NSAccessibilitySelectedAttribute -> setAccessibilitySelected(value == true || (value as? NSNumber)?.boolValue == true)
                NSAccessibilitySelectedChildrenAttribute -> setAccessibilitySelectedChildren(value as? List<*>)
                NSAccessibilityValueAttribute -> setAccessibilityValue(value)
            }
        }
        override fun accessibilityActionNames() = buildList<String?> {
            if (isAccessibilitySelectorAllowed(NSSelectorFromString("accessibilityPerformPress"))) add(NSAccessibilityPressAction)
            if (isAccessibilitySelectorAllowed(NSSelectorFromString("accessibilityPerformPick"))) add(NSAccessibilityPickAction)
            if (allows(Act.INCREMENT)) add(NSAccessibilityIncrementAction)
            if (allows(Act.DECREMENT)) add(NSAccessibilityDecrementAction)
            if (allows(Act.DISMISS)) add(NSAccessibilityCancelAction)
            if (allows(Act.REVEAL)) add("AXScrollToVisible")
        }.filterNotNull()
        override fun accessibilityActionDescription(action: String) = NSAccessibilityActionDescription(action)
        override fun accessibilityPerformAction(action: String) {
            when (action) {
                NSAccessibilityPressAction -> accessibilityPerformPress()
                NSAccessibilityPickAction -> accessibilityPerformPick()
                NSAccessibilityIncrementAction -> accessibilityPerformIncrement()
                NSAccessibilityDecrementAction -> accessibilityPerformDecrement()
                NSAccessibilityCancelAction -> accessibilityPerformCancel()
                "AXScrollToVisible" -> perform(Act.REVEAL)
            }
        }

        // AppKit infers actions from implemented selectors. Each node exposes only its own capabilities.
        override fun isAccessibilitySelectorAllowed(selector: COpaquePointer?): Boolean = when (selector) {
            NSSelectorFromString("accessibilityPerformPress") -> allows(Act.PRESS) || allows(Act.REVEAL) ||
                info?.role == Role.FIELD && allows(Act.FOCUS)
            NSSelectorFromString("accessibilityPerformPick"), NSSelectorFromString("setAccessibilitySelected:") ->
                info?.role == Role.ITEM && allows(Act.PRESS)
            NSSelectorFromString("setAccessibilitySelectedChildren:") -> info?.role == Role.LIST && isAccessibilityEnabled()
            NSSelectorFromString("setAccessibilityValue:") -> allows(Act.SET_VALUE) ||
                info?.readOnly == false && allows(Act.SET_TEXT)
            NSSelectorFromString("setAccessibilityFocused:") -> allows(Act.FOCUS) || allows(Act.REVEAL)
            NSSelectorFromString("accessibilityPerformIncrement") -> allows(Act.INCREMENT)
            NSSelectorFromString("accessibilityPerformDecrement") -> allows(Act.DECREMENT)
            NSSelectorFromString("accessibilityPerformCancel") -> allows(Act.DISMISS)
            else -> super.isAccessibilitySelectorAllowed(selector)
        }
    }
}
