package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal class Profile(val id: String, val title: String, initial: String) {
    val editor = TextField("name", "显示名称", initial)
    var saved by stateOf(initial)
}

internal class Profiles {
    val key = StableKey<Profile>("profile") { it.id }
    var all by stateOf(listOf(Profile("p1", "工作", "林"), Profile("p2", "个人", "周")))
    var selected by stateOf(all.first())
    var open by stateOf(true)
    val draft = TextField("alias", "别名", "Mira")
    var alias by stateOf(draft.text)
}

private fun Ui.profile(profile: Profile) {
    form("card", profile.title, subject = profile.id, onSubmit = { profile.saved = profile.editor.text }) {
        field(profile.editor) { if (it.isBlank()) "请输入显示名称" else null }
        content { text("saved", "已保存 · " + profile.saved, overflow = Overflow.ELLIPSIS) }
    }
}

internal fun Ui.exampleForm(model: GalleryModel) {
    val data = model.profiles
    menuButton("language", "界面语言 · ${MarkILocale.language.tag}") {
        MarkILanguage.entries.map { language ->
            MenuEntry("language.${language.tag}", language.tag, checked = language == MarkILocale.language) {
                MarkILocale.use(language)
            }
        }
    }
    button("reverse", "交换顺序") { data.all = data.all.reversed() }
    for (entry in data.all) keyed(data.key, entry) { profile(it) }
}

internal fun Ui.exampleDialog(model: GalleryModel) {
    val data = model.profiles
    text("current", "别名 · " + data.alias, overflow = Overflow.ELLIPSIS)
    button("open", "编辑别名") { data.open = true }
    dialog("alias", data.open, "编辑别名", initialFocus = data.draft, onDismiss = { data.open = false }) {
        form("editor", "公开资料", onSubmit = {
            data.alias = data.draft.text
            data.open = false
        }) {
            field(data.draft) { if (it.isBlank()) "请输入别名" else null }
        }
    }
}

internal fun Ui.exampleNavigation(model: GalleryModel) {
    val data = model.profiles
    navigation("people", "资料", data.all, data.key, data.selected,
        label = { it.title }, onSelect = { data.selected = it }) {
        profile(it)
    }
}
