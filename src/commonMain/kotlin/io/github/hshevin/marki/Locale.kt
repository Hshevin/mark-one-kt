@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.ref.WeakReference

/** Compatibility shorthand. Use MarkILocale.tag and availableTags for the full language list. */
enum class MarkILanguage(val tag: String) {
    SIMPLIFIED_CHINESE("zh-Hans"), ENGLISH("en"), FRENCH("fr"),
}

/** The three-string constructor remains available for existing, unkeyed application text. */
class LocalizedString(val zh: String, val en: String, val fr: String) {
    /** Stable across runs, languages and rebuilds. Empty only for the legacy constructor. */
    var key: String = ""
        private set
    private val placeholders = slots(en)
    private var translations = mapOf("zh-Hans" to zh, "en" to en, "fr" to fr)
    val text: String get() = MarkILocale.resolve(this)

    /** An application may ship inline translations, register them separately, or combine both. */
    constructor(key: String, fallback: String, translations: Map<String, String> = emptyMap()) : this(
        translations["zh-Hans"] ?: fallback, translations["en"] ?: fallback, translations["fr"] ?: fallback,
    ) {
        require(key.isNotBlank() && '\u0000' !in key)
        validate(fallback)
        this.key = key
        val normalized = mutableMapOf<String, String>()
        for ((tag, value) in translations) {
            validate(value)
            require(normalized.put(requireLanguageTag(tag), value) == null) { "Duplicate language $tag" }
        }
        this.translations = normalized + ("en" to (normalized["en"] ?: fallback))
    }

    /** Substitution is single-pass, so user-provided values can themselves contain braces. */
    operator fun invoke(vararg values: Any): String = slot.replace(text) { match ->
        match.groupValues[1].toIntOrNull()?.let { values.getOrNull(it) }?.toString() ?: match.value
    }

    internal fun translated(tag: String) = translations[tag]
    internal fun accepts(template: String) =
        template.isNotBlank() && '\u0000' !in template && placeholders == slots(template)

    internal fun validate(template: String) {
        require(accepts(template)) { "Expected a nonempty translation with placeholders $placeholders" }
    }

    init {
        validate(zh)
        validate(en)
        validate(fr)
    }

    private companion object {
        val slot = Regex("\\{([0-9]+)}")
        fun slots(template: String) = slot.findAll(template).map { it.value }.toSet()
    }
}

internal expect fun preferredLanguages(): List<String>

/** UI-thread setting shared by standalone and embedded surfaces. Switch between frames. */
@ThreadLocal
object MarkILocale {
    var tag = "zh-Hans"
        private set
    private var lookup = candidates(tag) + "en"
    /** Legacy projection. New code should read [tag] instead. */
    val language: MarkILanguage get() = match(listOf(tag))
    val systemLanguages: List<String> get() = preferredLanguages()
    val builtInTags: List<String> get() = coreTranslations.keys.toList()
    val availableTags: List<String> get() = (coreTranslations.keys + resources.keys).toList()
    private val resources = mutableMapOf<String, Map<String, String>>()
    private var overrides = emptyMap<String, String>()
    private var legacy = emptyMap<LocalizedString, String>()
    private val surfaces = mutableSetOf<WeakReference<Surface>>()
    internal var menuChanged: (() -> Unit)? = null
    @FrameworkApi var revision: Long = 0
        private set

    internal fun attach(surface: Surface) {
        val reference = WeakReference(surface)
        surfaces += reference
        surface.whenClosed { surfaces.remove(reference) }
    }

    /** Select the first supported locale in system order. Unavailable regional variants use their parents. */
    fun matchTag(preferences: List<String>, fallback: String = "en"): String {
        fun supported(value: String) = languageTag(value)?.let { tag ->
            candidates(tag).firstOrNull { it in resources || it in coreTranslations }
        }
        for (value in preferences) supported(value)?.let { return it }
        return supported(fallback) ?: "en"
    }

    /** Match only the original three shortcuts for callers that still use the enum. */
    fun match(preferences: List<String>, fallback: MarkILanguage = MarkILanguage.ENGLISH): MarkILanguage {
        for (value in preferences) {
            val tag = languageTag(value) ?: continue
            for (candidate in candidates(tag)) MarkILanguage.entries.firstOrNull { it.tag == candidate }?.let { return it }
        }
        return fallback
    }

    /** Merge a snapshot into one locale. A later registration wins for the same key. */
    fun register(tag: String, translations: Map<String, String>) {
        val name = requireLanguageTag(tag)
        validate(translations)
        val merged = resources[name].orEmpty() + translations
        if (resources[name] == merged) return
        resources[name] = merged
        refresh()
    }

    /** Remove application entries for a locale. Built-in resources remain available. */
    fun unregister(tag: String) {
        if (resources.remove(requireLanguageTag(tag)) != null) refresh()
    }

    fun useSystem(fallback: String, overrides: Map<String, String> = emptyMap()) =
        use(matchTag(systemLanguages, fallback), overrides)

    fun useSystem(fallback: MarkILanguage = MarkILanguage.ENGLISH, overrides: Map<LocalizedString, String> = emptyMap()) =
        select(matchTag(systemLanguages, fallback.tag), overrides)

    /** Keep the requested variant even when only some of its keys have translations. */
    fun use(tag: String, overrides: Map<String, String> = emptyMap()) {
        validate(overrides)
        apply(requireLanguageTag(tag), overrides, emptyMap())
    }

    fun use(language: MarkILanguage, overrides: Map<LocalizedString, String> = emptyMap()) =
        select(language.tag, overrides)

    private fun select(tag: String, entries: Map<LocalizedString, String>) {
        entries.forEach { (key, value) -> key.validate(value) }
        val named = entries.filterKeys { it.key.isNotEmpty() }.mapKeys { it.key.key }
        apply(tag, named, entries.filterKeys { it.key.isEmpty() })
    }

    private fun validate(entries: Map<String, String>) {
        require(entries.all { (key, value) ->
            key.isNotBlank() && value.isNotBlank() && '\u0000' !in key && '\u0000' !in value
        }) { "A translation needs a key and a nonempty value" }
    }

    private fun apply(name: String, values: Map<String, String>, unkeyed: Map<LocalizedString, String>) {
        if (tag == name && overrides == values && legacy == unkeyed) return
        tag = name
        lookup = (candidates(name) + "en").distinct()
        overrides = values.toMap()
        legacy = unkeyed
        refresh()
    }

    private fun refresh() {
        revision++
        surfaces.removeAll { it.get() == null }
        var failure: Throwable? = null
        for (surface in surfaces.mapNotNull { it.get() }) {
            if (surface.closed) continue
            failure = failure.releasing { surface.languageChanged?.invoke() }
            if (!surface.closed) failure = failure.releasing { surface.invalidate() }
        }
        failure = failure.releasing { menuChanged?.invoke() }
        failure?.let { throw it }
    }

    internal fun resolve(resource: LocalizedString): String {
        // Resource owners may load after registration. Validate slots against the actual key
        // when it is used, ignoring a malformed replacement without breaking the frame.
        legacy[resource]?.let { return it }
        overrides[resource.key]?.takeIf(resource::accepts)?.let { return it }
        for (name in lookup) {
            resources[name]?.get(resource.key)?.takeIf(resource::accepts)?.let { return it }
            resource.translated(name)?.let { return it }
        }
        return resource.en
    }
}
