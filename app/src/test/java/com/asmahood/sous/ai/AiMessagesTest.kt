package com.asmahood.sous.ai

import com.asmahood.sous.R
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class AiMessagesTest {

    @Test
    fun `a cloud AI waiting for its notice or its setup points to Settings`() {
        assertEquals(R.string.ai_unavailable_needs_consent, AiAvailability.NeedsConsent.unavailableMessage())
        assertEquals(
            R.string.ai_unavailable_not_set_up,
            AiAvailability.Unavailable(AiAvailability.Reason.NotSetUp).unavailableMessage(),
        )
    }

    @Test
    fun `a ready AI has no message`() {
        assertNull(AiAvailability.Available.unavailableMessage())
    }
}
