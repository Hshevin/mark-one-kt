@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.ref.WeakReference

enum class MarkILanguage(val tag: String) {
    SIMPLIFIED_CHINESE("zh-Hans"), ENGLISH("en"), FRENCH("fr"),
}

/** One resource per key. Put resources in the module that owns the feature. */
class LocalizedString(val zh: String, val en: String, val fr: String) {
    val text: String get() = MarkILocale.resolve(this)
    /** Substitution is single-pass, so user-provided values can themselves contain braces. */
    operator fun invoke(vararg values: Any): String = slot.replace(text) {
        values.getOrNull(it.groupValues[1].toInt())?.toString() ?: it.value
    }

    internal fun validate(template: String) {
        require(template.isNotBlank() && '\u0000' !in template && slots(zh) == slots(template)) {
            "Expected a nonempty translation with placeholders ${slots(zh)}"
        }
    }

    init {
        validate(zh)
        validate(en)
        validate(fr)
    }

    private companion object {
        val slot = Regex("\\{([0-9])}")
        fun slots(template: String) = slot.findAll(template).map { it.value }.toSet()
    }
}

internal expect fun preferredLanguages(): List<String>

/** UI-thread setting shared by standalone and embedded surfaces. Switch between frames. */
@ThreadLocal
object MarkILocale {
    var language = MarkILanguage.SIMPLIFIED_CHINESE
        private set
    private var replacements = emptyMap<LocalizedString, String>()
    private val surfaces = mutableSetOf<WeakReference<Surface>>()
    internal var menuChanged: (() -> Unit)? = null
    @FrameworkApi var revision: Long = 0
        private set

    internal fun attach(surface: Surface) {
        val reference = WeakReference(surface)
        surfaces += reference
        surface.whenClosed { surfaces.remove(reference) }
    }

    fun match(preferences: List<String>, fallback: MarkILanguage = MarkILanguage.ENGLISH): MarkILanguage {
        for (tag in preferences) {
            val parts = tag.trim().substringBefore('.').substringBefore('@').lowercase().split('-', '_')
            when (parts.first()) {
                "en" -> return MarkILanguage.ENGLISH
                "fr" -> return MarkILanguage.FRENCH
                "zh" -> if ("hant" !in parts && ("hans" in parts || parts.none { it in traditionalRegions }))
                    return MarkILanguage.SIMPLIFIED_CHINESE
            }
        }
        return fallback
    }

    val systemLanguages: List<String> get() = preferredLanguages()

    fun useSystem(fallback: MarkILanguage = MarkILanguage.ENGLISH, overrides: Map<LocalizedString, String> = emptyMap()) =
        use(match(systemLanguages, fallback), overrides)

    fun use(language: MarkILanguage, overrides: Map<LocalizedString, String> = emptyMap()) {
        if (this.language == language && replacements == overrides) return
        overrides.forEach { (key, value) -> key.validate(value) }
        replacements = overrides.toMap()
        this.language = language
        revision++
        surfaces.removeAll { it.get() == null }
        var failure: Throwable? = null
        for (surface in surfaces.mapNotNull { it.get() }) {
            if (surface.closed) continue
            failure = failure.releasing { surface.languageChanged?.invoke() }
            if (!surface.closed) failure = failure.releasing { surface.invalidate() }
        }
        menuChanged?.invoke()
        failure?.let { throw it }
    }

    internal fun resolve(key: LocalizedString) = replacements[key] ?: when (language) {
        MarkILanguage.SIMPLIFIED_CHINESE -> key.zh
        MarkILanguage.ENGLISH -> key.en
        MarkILanguage.FRENCH -> key.fr
    }

    private val traditionalRegions = setOf("tw", "hk", "mo")
}
