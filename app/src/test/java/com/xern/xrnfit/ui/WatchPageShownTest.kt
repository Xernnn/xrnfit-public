package com.xern.xrnfit.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Watch page counted as open from being composed, so with the app sent to the background on it,
 * every reconnection for hours read SpO2, stress, the alarms and the faces.
 */
class WatchPageShownTest {
    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test fun the_page_counts_as_showing_only_while_the_app_is_on_screen() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        var open = 0
        val shown = ShownWhileStarted({ open++ }, { open-- })
        owner.lifecycle.addObserver(shown)
        assertEquals(1, open)
        owner.registry.currentState = Lifecycle.State.CREATED
        assertEquals(0, open)
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(1, open)
        owner.lifecycle.removeObserver(shown)
        shown.leave()
        assertEquals(0, open)
        shown.leave()
        assertEquals(0, open)
    }

    @Test fun a_page_composed_in_the_background_counts_from_coming_to_the_front() {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.CREATED }
        var open = 0
        val shown = ShownWhileStarted({ open++ }, { open-- })
        owner.lifecycle.addObserver(shown)
        assertEquals(0, open)
        owner.registry.currentState = Lifecycle.State.STARTED
        assertEquals(1, open)
        // Left while in the background: nothing to take back.
        owner.registry.currentState = Lifecycle.State.CREATED
        owner.lifecycle.removeObserver(shown)
        shown.leave()
        assertEquals(0, open)
    }
}
