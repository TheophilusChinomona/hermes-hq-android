package net.sitekings.hermeshq.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Vectors from hermes-agent `tests/hermes_cli/test_profiles.py` (TestNormalizeProfileName, TestValidateProfileName),
 * `hermes_cli/profiles.py` (reserved names, _suggest_profile_name) and the Desktop's
 * `profiles/create-profile-dialog.test.tsx` (isValidProfileName after trimming) and `lib/sanitize.ts` slug.
 */
class ProfileNamesTest {
    private fun rejects(block: () -> Unit) = try { block(); fail("expected a refusal") } catch (_: IllegalArgumentException) {}

    @Test fun normalizeTitleCase() {
        assertEquals("jules", ProfileNames.normalize("Jules"))
        assertEquals("librarian", ProfileNames.normalize("  Librarian "))
    }

    @Test fun normalizeDefaultCaseInsensitively() {
        assertEquals("default", ProfileNames.normalize("Default"))
        assertEquals("default", ProfileNames.normalize(" DEFAULT "))
    }

    @Test fun literalZeroIsAValidExplicitName() {
        assertEquals("0", ProfileNames.normalize("0"))
        ProfileNames.validate("0")
    }

    @Test fun emptyNameRefused() {
        rejects { ProfileNames.normalize("") }
        rejects { ProfileNames.normalize("   ") }
    }

    @Test fun validNamesAccepted() {
        listOf("coder", "work-bot", "a1", "my_agent", "default", "a" + "b".repeat(63)).forEach(ProfileNames::validate)
    }

    @Test fun invalidNamesRejected() {
        listOf("UPPER", "has space", ".hidden", "-leading", "_under", "a" + "b".repeat(64), "café", "a/b", "../x").forEach { n ->
            rejects { ProfileNames.validate(n) }
        }
    }

    @Test fun reservedNamesRejected() {
        listOf("hermes", "test", "tmp", "root", "sudo").forEach { n -> rejects { ProfileNames.validate(n) } }
    }

    @Test fun invalidNameMessageCarriesTheSuggestion() {
        val message = try { ProfileNames.validate("My Work"); "" } catch (e: IllegalArgumentException) { e.message!! }
        assertTrue(message, message.startsWith("'My Work' is not a valid profile name."))
        assertTrue(message, message.contains("(for example: my-work)"))
        assertTrue(message, message.endsWith("Then run `hermes profile create my-work`."))
    }

    @Test fun suggestion() {
        assertEquals("my-work", ProfileNames.suggest("My Work"))
        assertEquals("my-work", ProfileNames.suggest("!!!"))
        assertEquals("a_b", ProfileNames.suggest("__a_b__"))
    }

    @Test fun canonicalNormalizesThenValidates() {
        assertEquals("jules", ProfileNames.canonical(" Jules "))
        rejects { ProfileNames.canonical("Hermes") } // reserved after lowercasing
    }

    @Test fun desktopValidityTrims() {
        assertTrue(ProfileNames.isValid(" work "))
        assertFalse(ProfileNames.isValid("zz.custom"))
    }

    @Test fun desktopSlugSanitizer() {
        assertEquals("my-agent", ProfileNames.sanitize("My Agent"))
        assertEquals("a-b-c", ProfileNames.sanitize("a__b..c"))
        assertEquals("work-", ProfileNames.sanitize("-work "))
        assertEquals("caf-", ProfileNames.sanitize("Café"))
    }

    @Test fun newNameChecks() {
        val taken = setOf("inbox-triage", "half-deleted")
        assertEquals(ProfileNames.Check.Empty, ProfileNames.check("  ", taken))
        assertEquals(ProfileNames.Check.Ok("research"), ProfileNames.check("Research", taken))
        assertEquals(ProfileNames.Check.Taken, ProfileNames.check("inbox-triage", taken))
        assertEquals(ProfileNames.Check.Taken, ProfileNames.check("half-deleted", taken))
        assertEquals(ProfileNames.Check.Taken, ProfileNames.check("Default", taken))
        assertTrue(ProfileNames.check("root", taken) is ProfileNames.Check.Invalid)
        assertTrue(ProfileNames.check("has space", taken) is ProfileNames.Check.Invalid)
        assertEquals(ProfileNames.Check.Unchanged, ProfileNames.check("inbox-triage", taken, current = "inbox-triage"))
    }
}
