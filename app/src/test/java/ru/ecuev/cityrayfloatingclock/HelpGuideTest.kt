package ru.ecuev.cityrayfloatingclock

import org.junit.Assert.*
import org.junit.Test

class HelpGuideTest {
    @Test fun chaptersAndEntriesAreComplete() {
        val chapters = HelpGuide.chapters
        assertEquals(9, chapters.size)
        assertEquals(chapters.size, chapters.map { it.title }.toSet().size)
        assertTrue(chapters.sumOf { it.entries.size } >= 95)
        assertTrue(chapters.all { chapter -> chapter.entries.all { it.title.isNotBlank() && it.description.length > 10 } })
        assertTrue(chapters.any { chapter -> chapter.entries.any { it.title == "Показывать часы" } })
        assertTrue(chapters.any { chapter -> chapter.entries.any { it.title == "Почему нет предпросмотра" } })
    }
}
