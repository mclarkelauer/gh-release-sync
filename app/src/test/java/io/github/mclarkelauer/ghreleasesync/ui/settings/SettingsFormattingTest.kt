package io.github.mclarkelauer.ghreleasesync.ui.settings

import io.github.mclarkelauer.ghreleasesync.auth.DeviceFlowResult
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class SettingsFormattingTest {

    @Test
    fun `interval options and labels`() {
        assertEquals(listOf(1L, 3L, 6L, 12L, 24L), CHECK_INTERVAL_OPTIONS)
        assertEquals("Every hour", intervalLabel(1))
        assertEquals("Every 6 hours", intervalLabel(6))
        assertEquals("Once a day", intervalLabel(24))
    }

    @Test
    fun `schedule hint`() {
        assertEquals("Next automatic check: every 6 hours, when online.", scheduleHint(6))
        assertEquals("Next automatic check: once a day, when online.", scheduleHint(24))
    }

    @Test
    fun `every result has a distinct message`() {
        val messages = DeviceFlowResult.entries.map { signInResultMessage(it) }
        assertEquals(messages.size, messages.toSet().size)
        assertTrue(signInResultMessage(DeviceFlowResult.DENIED).contains("denied"))
        assertTrue(signInResultMessage(DeviceFlowResult.EXPIRED).contains("expired"))
    }

    @Test
    fun `exceptions map to user messages`() {
        assertTrue(signInErrorMessage(IOException("boom")).startsWith("Network error"))
        assertTrue(signInErrorMessage(httpError(404)).contains("client ID"))
        assertTrue(signInErrorMessage(httpError(503)).contains("HTTP 503"))
        assertEquals("Sign-in failed.", signInErrorMessage(IllegalStateException()))
    }

    @Test
    fun `folder access needs read and write on the same uri`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
        assertTrue(isFolderAccessHeld(uri, listOf(FolderGrant(uri, read = true, write = true))))
        assertFalse(isFolderAccessHeld(uri, listOf(FolderGrant(uri, read = true, write = false))))
        assertFalse(isFolderAccessHeld(uri, listOf(FolderGrant("$uri%2Fother", read = true, write = true))))
        assertFalse(isFolderAccessHeld(uri, emptyList()))
    }

    @Test
    fun `folder name falls back to the tree path`() {
        assertEquals(
            "Download/gh",
            folderNameFromTreeUri("content://com.android.externalstorage.documents/tree/primary%3ADownload%2Fgh"),
        )
        assertEquals("primary", folderNameFromTreeUri("content://com.android.externalstorage.documents/tree/primary%3A"))
        assertEquals("content://x/y", folderNameFromTreeUri("content://x/y"))
    }

    private fun httpError(code: Int) =
        HttpException(Response.error<Any>(code, "".toResponseBody(null)))
}
