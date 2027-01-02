package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** Only the public content surface and immutable geometry cross the window boundary.
 * Every operation resolves the live desktop again, including after synchronous close. */
@FrameworkApi val Window.contentSurface: Surface get() = surface
@FrameworkApi val Window.contentOptions: WindowOptions get() = options
@FrameworkApi val Window.creatingContent get() = surface.relayout == null && !surface.closed
@FrameworkApi val Window.acceptsContent get() = !surface.closed && surface.acceptingInput
@FrameworkApi val Window.supportsChildren get() = desktop != null
@FrameworkApi val Window.desktopFrame get() = desktop?.frame
@FrameworkApi fun Window.screenAt(point: Pt) = desktop?.screen(point)
@FrameworkApi fun Window.positionClient(bounds: Rect) = desktop?.place(bounds) == true
@FrameworkApi fun Window.activateClient() { if (visible) desktop?.activate() }
@FrameworkApi fun Window.createChild(
    options: WindowOptions, bounds: Rect, create: (Window) -> WindowContent,
): Window? = desktop?.openChild(options, bounds, create)

@FrameworkApi val Surface.activeEditorBounds: Rect? get() = editingBounds
/** Visible surface bounds registered by the latest input layout, not the previous native placement. */
@FrameworkApi val Surface.focusedFieldBounds: Rect? get() = focused?.let { controlTable.fields[it]?.box }
@FrameworkApi fun Surface.includesField(field: TextField) = declares(field)
@FrameworkApi fun Surface.refreshPendingLayout() {
    if (canAct && needsFrame) refreshActions()
}

/** Observe only registrations made inside this block. A panel cannot enumerate
 * the fields of another panel or replace the window's observer. */
@FrameworkApi
fun Scene.observingFields(report: (TextField) -> Unit, draw: () -> Unit) {
    val outer = controls.onField
    controls.onField = { field -> report(field); outer?.invoke(field) }
    try { draw() } finally { controls.onField = outer }
}
