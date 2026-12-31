package aeeL.kibox.mods

/** Parsed and validated contents of a mod package's `mod.json`. */
data class ModManifest(
    val schema: Int,
    val id: String,
    val name: String,
    val game: String,
    val versionCode: Long,
    val versionName: String,
    val minKiboxVersion: Int,
    val abi: String,
    val native: String,
    val dex: String?,
    val entry: String?,
    val settings: List<ModSettingSpec>,
    val files: Map<String, String>,
)

/** Setting rendered generically by the host mod panel. */
sealed interface ModSettingSpec {
    val key: String
    val label: String

    data class Toggle(
        override val key: String,
        override val label: String,
        val default: Boolean,
    ) : ModSettingSpec

    data class Number(
        override val key: String,
        override val label: String,
        val minimum: Int,
        val maximum: Int,
        val step: Int,
        val default: Int,
        val unit: String?,
        val options: List<String>,
    ) : ModSettingSpec
}

/** Raised when a manifest or package violates the `.kmod` contract. */
class ModPackageException(message: String) : Exception(message)
