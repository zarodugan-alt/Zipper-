package com.zipper.phoneagent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentActionTest {
    @Test
    fun pausesForConsequentialActionLabels() {
        assertTrue(AgentAction("tap", target = "Send message").needsApproval())
        assertTrue(AgentAction("tap", reason = "Confirm purchase").needsApproval())
        assertTrue(AgentAction("type", text = "delete all").needsApproval())
    }

    @Test
    fun ordinaryNavigationDoesNotRequireApproval() {
        assertFalse(AgentAction("tap", target = "Settings").needsApproval())
        assertFalse(AgentAction("scroll", direction = "down").needsApproval())
    }
}
