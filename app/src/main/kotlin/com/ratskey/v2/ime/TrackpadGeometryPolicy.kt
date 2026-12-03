package com.ratskey.v2.ime

/** Keep the bounded relative cursor path available on newer editor implementations.
 * Android 16 phone reports show the optional remote bounds request is initiated
 * but never completes before the editor disappears. Keep it off on unvalidated
 * newer Android releases until the compatibility regression is resolved.
 */
internal object TrackpadGeometryPolicy {
    fun useRemoteBounds(sdk: Int): Boolean = sdk in 34..35
}
