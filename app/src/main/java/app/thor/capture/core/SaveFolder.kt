package app.thor.capture.core

/**
 * Where captures are saved, named the way the system's folder picker names a folder: `volume:path`, "primary" being
 * the internal storage. MediaStore takes pictures and videos only under [roots].
 */
enum class SaveFolder(private val key: String, val default: String, val roots: List<String>) {
    SHOT("shot_folder", "primary:Pictures/Screenshots", listOf("DCIM", "Pictures")),
    RECORD("record_folder", "primary:Movies", listOf("DCIM", "Movies", "Pictures"));

    var picked: String
        get() = Prefs.text(key, default)
        set(value) = Prefs.set(key, value)

    fun accepts(id: String) = ':' in id && path(id).substringBefore('/') in roots

    companion object {
        fun path(id: String) = id.substringAfter(':')

        /** The MediaStore volume. */
        fun volume(id: String) = id.substringBefore(':').let { if (it == "primary") "external_primary" else it.lowercase() }

        fun label(id: String) = if (id.startsWith("primary:")) path(id) else "SD · ${path(id)}"
    }
}
