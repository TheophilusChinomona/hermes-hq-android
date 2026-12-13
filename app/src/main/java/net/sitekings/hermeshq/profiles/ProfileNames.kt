package net.sitekings.hermeshq.profiles

/**
 * Hermes profile ids, as hermes-agent decides them (`hermes_cli/profiles.py` normalize_profile_name,
 * validate_profile_name, _suggest_profile_name; `hermes_constants.PROFILE_ID_RE`) and as the Desktop's dialogs type
 * them (`apps/desktop/src/lib/sanitize.ts` slug, `profiles/create-profile-dialog.tsx` isValidProfileName).
 */
object ProfileNames {
    /** `hermes_constants.PROFILE_ID_RE` / `@hermes/shared/profile-id` PROFILE_ID_ARG_RE. */
    val ID_RE = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

    /** `_RESERVED_NAMES`: never a profile id (`default` is the built-in one). */
    val RESERVED = setOf("hermes", "default", "test", "tmp", "root", "sudo")

    const val MAX_LENGTH = 64

    /** Desktop `profiles.nameHint`. */
    const val HINT = "Lowercase letters, digits, hyphens, and underscores. Must start with a letter or digit."

    const val TAKEN = "A profile with that name already exists."

    /** `normalize_profile_name`: trimmed, lowercase, `default` matched case-insensitively. Empty → error. */
    fun normalize(name: String): String {
        val stripped = name.trim()
        if (stripped.isEmpty()) throw IllegalArgumentException("profile name cannot be empty")
        // Python's casefold() and lower() agree for every id the regex can accept.
        if (stripped.lowercase() == "default") return "default"
        return stripped.lowercase()
    }

    /** `validate_profile_name` (strict, as given): `default` passes, otherwise the regex and not reserved. */
    fun validate(name: String) {
        if (name == "default") return
        if (!ID_RE.matches(name)) {
            val s = suggest(name)
            throw IllegalArgumentException(
                "'$name' is not a valid profile name. Use lowercase letters, numbers, '-' or '_', starting with a letter " +
                    "or number, up to 64 characters (for example: $s). Then run `hermes profile create $s`.",
            )
        }
        if (name in RESERVED) {
            throw IllegalArgumentException(
                "Profile name '$name' is reserved — it collides with either the Hermes installation itself or a common " +
                    "system binary.  Pick a different name.",
            )
        }
    }

    /** `_canon_valid`: normalize then validate; returns the canonical id. */
    fun canonical(name: String): String = normalize(name).also(::validate)

    /** `_suggest_profile_name`: `"My Work"` → `my-work`; `my-work` when nothing usable is left. */
    fun suggest(name: String): String {
        val candidate = name.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-', '_').take(MAX_LENGTH)
        return if (ID_RE.matches(candidate)) candidate else "my-work"
    }

    /** The Desktop's per-keystroke `slug`: lowercase, runs of non-alphanumerics → one "-", no leading "-". */
    fun sanitize(raw: String): String = raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trimStart('-').take(MAX_LENGTH)

    /** The Desktop's `isValidProfileName`: the id grammar after trimming. */
    fun isValid(name: String): Boolean = ID_RE.matches(name.trim())

    /** What a typed new name means before anything is sent. */
    sealed class Check {
        data object Empty : Check()
        data object Unchanged : Check()
        data class Invalid(val reason: String) : Check()
        data object Taken : Check()
        data class Ok(val id: String) : Check()
    }

    /**
     * A name for a new profile (create, import, rename target): [existing] are the live ids and the ids whose delete
     * did not finish (the gateway refuses both). `default` always exists.
     */
    fun check(typed: String, existing: Collection<String>, current: String? = null): Check {
        if (typed.isBlank()) return Check.Empty
        val id = try { canonical(typed) } catch (e: IllegalArgumentException) { return Check.Invalid(e.message ?: HINT) }
        if (current != null && id == current) return Check.Unchanged
        if (id == "default" || id in existing) return Check.Taken
        return Check.Ok(id)
    }
}
