package com.ratskey.v2.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadGeometryPolicyTest {
    @Test fun onlyValidatedRemoteGeometryApisUseOptionalBounds() {
        assertFalse(TrackpadGeometryPolicy.useRemoteBounds(33))
        assertTrue(TrackpadGeometryPolicy.useRemoteBounds(34))
        assertTrue(TrackpadGeometryPolicy.useRemoteBounds(35))
        assertFalse(TrackpadGeometryPolicy.useRemoteBounds(36))
        assertFalse(TrackpadGeometryPolicy.useRemoteBounds(37))
    }
}
