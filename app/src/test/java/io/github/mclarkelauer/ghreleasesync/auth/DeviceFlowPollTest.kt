package io.github.mclarkelauer.ghreleasesync.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceFlowPollTest {

    @Test
    fun `pending keeps waiting`() {
        assertEquals(PollStep.KeepWaiting, pollStep("authorization_pending", null, 5))
    }

    @Test
    fun `slow_down uses the server interval when given`() {
        assertEquals(PollStep.SlowDown(15), pollStep("slow_down", 15, 5))
    }

    @Test
    fun `slow_down without an interval adds five seconds`() {
        assertEquals(PollStep.SlowDown(10), pollStep("slow_down", null, 5))
    }

    @Test
    fun `terminal errors map to results`() {
        assertEquals(PollStep.Finish(DeviceFlowResult.DENIED), pollStep("access_denied", null, 5))
        assertEquals(PollStep.Finish(DeviceFlowResult.EXPIRED), pollStep("expired_token", null, 5))
        assertEquals(PollStep.Finish(DeviceFlowResult.FAILED), pollStep("incorrect_device_code", null, 5))
        assertEquals(PollStep.Finish(DeviceFlowResult.FAILED), pollStep(null, null, 5))
    }

    @Test
    fun `client id check rejects blank and placeholder`() {
        assertFalse(isClientIdConfigured(""))
        assertFalse(isClientIdConfigured("   "))
        assertFalse(isClientIdConfigured("REPLACE_WITH_YOUR_CLIENT_ID"))
        assertTrue(isClientIdConfigured("Ov23liAbCdEf12345678"))
    }
}
