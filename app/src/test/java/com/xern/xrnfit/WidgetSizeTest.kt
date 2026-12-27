package com.xern.xrnfit

import com.xern.xrnfit.widget.pictureSize
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetSizeTest {
    private val fallback = 160f to 160f

    @Test
    fun the_upright_size_the_home_screen_gives_is_the_one_drawn() {
        // Upright a 2x2 is square; on its side the same cell is wider and shorter.
        assertEquals(203f to 203f, pictureSize(listOf(300f to 150f, 203f to 203f), 180, 260, fallback))
        assertEquals(406f to 203f, pictureSize(listOf(406f to 203f, 600f to 150f), 406, 260, fallback))
    }

    @Test
    fun without_sizes_it_takes_the_narrowest_width_by_the_tallest_height() {
        assertEquals(180f to 260f, pictureSize(emptyList(), 180, 260, fallback))
        assertEquals(180f to 260f, pictureSize(listOf(0f to 0f), 180, 260, fallback))
    }

    @Test
    fun with_nothing_known_it_falls_back() {
        assertEquals(fallback, pictureSize(emptyList(), 0, 0, fallback))
    }
}
