package io.github.mclarkelauer.ghreleasesync.ui.tracked

import io.github.mclarkelauer.ghreleasesync.domain.model.VersionRetention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetFilterValidationTest {

    @Test
    fun `valid patterns pass`() {
        listOf(".*", "firmware", """\.bin$""", """^data-\d+\.(csv|json)$""", "(?i)linux").forEach {
            assertNull("expected '$it' to be valid", validateAssetFilter(it))
        }
    }

    @Test
    fun `blank pattern is rejected`() {
        assertNotNull(validateAssetFilter(""))
        assertNotNull(validateAssetFilter("   "))
    }

    @Test
    fun `patterns that do not compile are rejected with a message`() {
        listOf("[abc", "(unclosed", "*.bin", "a{2,1}").forEach {
            val error = validateAssetFilter(it)
            assertNotNull("expected '$it' to be invalid", error)
            assertTrue(error!!.startsWith("Not a valid regex"))
        }
    }

    @Test
    fun `retention labels`() {
        assertEquals("Keep old versions", VersionRetention.KEEP_ALL.label())
        assertEquals("Replace with latest", VersionRetention.REPLACE_WITH_LATEST.label())
    }
}
