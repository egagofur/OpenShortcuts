package app.openshortcuts.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GroupNameTest {
    private fun n(s: String) = SendService.normalize(s)

    @Test fun ignoresEmojiCaseAndSpacing() {
        assertEquals(n("socialcrab lesgo"), n("🦀 Socialcrab  lesgo"))
        assertEquals("tim a", n("  Tim-A "))
    }

    @Test fun doesNotMatchLongerNames() {
        assertNotEquals(n("Socialcrab"), n("Socialcrab twitter"))
        assertNotEquals(n("Socialcrab"), n("🦀 Socialcrab lesgo"))
    }
}
