package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private class Contact(val id: String, val label: String, original: String) {
    val name = TextField("name", "Display name", original)
    var saved by stateOf(original)
}

private class Contacts {
    val key = StableKey<Contact>("contact") { it.id }
    val first = Contact("a", "Office", "Ada")
    val second = Contact("b", "Home", "Bea")
    var people by stateOf(listOf(first, second))
    var section by stateOf("Contacts")
    var active by stateOf(first)
    var open by stateOf(false)
    val note = TextField("note", "Change note", "Renamed")
    var history by stateOf(emptyList<String>())

    fun reorder() { people = people.reversed() }
    fun show(person: Contact) {
        active = person
        open = true
    }

    fun paint(ui: Ui) = with(ui) {
        column("page", padding = Space.LG) {
            navigation("sections", "Directory", listOf("Contacts", "History"),
                StableKey<String>("section") { it }, section, label = { it }, onSelect = { section = it }) { tab ->
                if (tab == "Contacts") {
                    button("reverse", "Reverse order") { reorder() }
                    for (person in people) keyed(key, person) { item ->
                        animatedLayout("position", tween(240)) {
                            form("profile", item.label, submitLabel = "Review", subject = item.id,
                                onSubmit = { if (item in people) show(item) }) {
                                field(item.name) { if (it.isBlank()) "A name is required" else null }
                                content { text("current", "Saved: " + item.saved, overflow = Overflow.ELLIPSIS) }
                            }
                        }
                    }
                } else text("changes", history.joinToString("\n").ifBlank { "No changes" })
            }
        }
        val current = active
        dialog("review", open, "Review " + current.label, subject = current.id,
            initialFocus = note, restoreFocus = current.name, onDismiss = { open = false }) {
            form("confirm", current.name.text.ifBlank { current.label }, submitLabel = "Save", subject = current.id, onSubmit = {
                if (active === current && current in people && current.name.text.isNotBlank()) {
                    current.saved = current.name.text
                    history = history + (current.label + " · " + current.saved + " · " + note.text)
                    open = false
                }
            }) {
                field(note) { if (it.isBlank()) "Add a change note" else null }
            }
        }
    }
}

internal fun compositionStarter(smoke: Boolean) {
    val design = DesignSystem()
    val contacts = Contacts()
    var stage = 0
    var closed = 0
    runWindow(design.options("org.example.contacts", "MarkI Contacts", 880, 690)) { window ->
        val page = design.content(window) { contacts.paint(this) }
        if (!smoke) return@runWindow page
        window.after(16000) { window.requestClose() }
        object : WindowContent by page {
            override fun paint(scene: Scene, bounds: Rect) {
                if (!scene.supportsDrawing) return page.paint(scene, bounds)
                val controls = scene.describeControls { page.paint(scene, bounds) }
                val fields = controls.filter { it.role == Role.FIELD }
                val native = fields.singleOrNull { it.nativeEditor }
                val second = fields.firstOrNull { it.value == "Bea" }
                when (stage) {
                    0 -> if (fields.size == 2 && second != null) {
                        check(fields.map { it.id }.distinct().size == 2)
                        stage++
                        window.post { window.focus(contacts.second.name) }
                    }
                    1 -> if (native != null && native == second) {
                        stage++
                        window.post { contacts.reorder() }
                    }
                    2 -> if (second != null && second == native && second.at.top < fields.last().at.top) {
                        stage++
                        window.post { contacts.show(contacts.second) }
                    }
                    3, 5 -> if (native?.name == "Change note") {
                        check(fields.size == 1 && controls.none { it.name == "Review" })
                        stage++
                        window.post { contacts.open = false }
                    }
                    4 -> if (fields.isEmpty() && controls.none { it.name == "Review" }) {
                        stage++
                        window.after(40) { contacts.open = true }
                    }
                    6 -> if (fields.size == 2 && second != null && second == native) {
                        check(window.isEditing && contacts.people.first() === contacts.second)
                        stage++
                        window.post { window.requestClose() }
                    }
                }
            }
            override fun closed() {
                page.closed()
                closed++
                println("composition stage=$stage")
            }
        }
    }
    if (smoke) check(stage == 7 && closed == 1) { "Composition stopped at stage $stage" }
}
