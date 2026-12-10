@file:Suppress("MagicNumber")

package io.github.catlinux.keynexa.ui.reorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The pure parts of the reordering: list swaps and the hit test of the dragged row's centre. */
class ReorderTest {
    @Test
    fun movedDownKeepsTheOrderOfTheRest() {
        val list = listOf("a", "b", "c", "d")

        assertEquals(listOf("a", "c", "d", "b"), list.moved(1, 3))
    }

    @Test
    fun movedUpKeepsTheOrderOfTheRest() {
        val list = listOf("a", "b", "c", "d")

        assertEquals(listOf("a", "d", "b", "c"), list.moved(3, 1))
    }

    @Test
    fun movedToTheSameIndexLeavesTheListUntouched() {
        val list = listOf("a", "b")

        assertSame(list, list.moved(1, 1))
    }

    @Test
    fun movedOutOfRangeLeavesTheListUntouched() {
        val list = listOf("a", "b")

        assertSame(list, list.moved(-1, 0))
        assertSame(list, list.moved(0, 2))
        val empty = emptyList<String>()
        assertSame(empty, empty.moved(0, 0))
    }

    @Test
    fun reorderTargetWithoutARowUnderTheCentreIsNull() {
        val dragged = ItemBounds(index = 0, offset = 0, size = 50)

        assertNull(reorderTarget(dragged, 0f, listOf(ItemBounds(index = 1, offset = 200, size = 50))))
    }

    @Test
    fun reorderTargetFindsTheRowOverTheDraggedOne() {
        val dragged = ItemBounds(index = 2, offset = 100, size = 50)

        val target = reorderTarget(dragged, -80f, listOf(ItemBounds(index = 1, offset = 0, size = 50)))

        assertEquals(1, target)
    }

    @Test
    fun reorderTargetFindsTheRowUnderTheDraggedOne() {
        val dragged = ItemBounds(index = 2, offset = 100, size = 50)

        val target = reorderTarget(dragged, 80f, listOf(ItemBounds(index = 3, offset = 200, size = 50)))

        assertEquals(3, target)
    }

    @Test
    fun reorderTargetIgnoresTheRowThatEndsWhereTheCentreLands() {
        val dragged = ItemBounds(index = 0, offset = 0, size = 100)

        assertNull(reorderTarget(dragged, 50f, listOf(ItemBounds(index = 1, offset = 0, size = 100))))
    }

    @Test
    fun reorderTargetPicksTheRowThatStartsWhereTheCentreLands() {
        val dragged = ItemBounds(index = 1, offset = 100, size = 100)
        val rows =
            listOf(
                ItemBounds(index = 0, offset = 0, size = 100),
                ItemBounds(index = 2, offset = 100, size = 100),
            )

        val target = reorderTarget(dragged, -50f, rows)

        assertEquals(2, target)
    }
}
