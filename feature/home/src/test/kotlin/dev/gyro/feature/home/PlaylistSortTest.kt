package dev.gyro.feature.home

import dev.gyro.core.model.FavoriteNode
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistSortTest {

    private val nodes = listOf(
        FavoriteNode(id = "item1", parentId = null, isFolder = false, title = "beta.mp4", targetUri = "http://x/b.mp4", createdAtEpochMs = 500L),
        FavoriteNode(id = "folderB", parentId = null, isFolder = true, title = "Bravo", createdAtEpochMs = 200L),
        FavoriteNode(id = "item2", parentId = null, isFolder = false, title = "alpha.mp4", targetUri = "http://x/a.mp4", createdAtEpochMs = 100L),
        FavoriteNode(id = "folderA", parentId = null, isFolder = true, title = "Alpha", createdAtEpochMs = 300L),
    )

    private val childCounts = mapOf(
        "folderA" to 2,
        "folderB" to 10,
    )

    @Test
    fun `keeps folders ahead of items and sorts by name ascending`() {
        val sorted = sortFavoriteNodes(
            nodes = nodes,
            childCounts = childCounts,
            order = PlaylistSortOrder(field = PlaylistSortField.NAME, isAscending = true),
        )
        assertEquals(listOf("folderA", "folderB", "item2", "item1"), sorted.map { it.id })
    }

    @Test
    fun `sorts by created timestamp descending while preserving folders first`() {
        val sorted = sortFavoriteNodes(
            nodes = nodes,
            childCounts = childCounts,
            order = PlaylistSortOrder(field = PlaylistSortField.CREATED_AT, isAscending = false),
        )
        assertEquals(listOf("folderA", "folderB", "item1", "item2"), sorted.map { it.id })
    }

    @Test
    fun `sorts folders by item count descending`() {
        val sorted = sortFavoriteNodes(
            nodes = nodes,
            childCounts = childCounts,
            order = PlaylistSortOrder(field = PlaylistSortField.ITEM_COUNT, isAscending = false),
        )
        assertEquals(listOf("folderB", "folderA", "item2", "item1"), sorted.map { it.id })
    }

    @Test
    fun `playlist and network sort order round-trip cleanly with safe fallback`() {
        val playlistOrder = PlaylistSortOrder(field = PlaylistSortField.ITEM_COUNT, isAscending = false)
        assertEquals(playlistOrder, PlaylistSortOrder.fromSettingsValue(playlistOrder.toSettingsValue()))
        assertEquals(PlaylistSortOrder(), PlaylistSortOrder.fromSettingsValue("UNKNOWN_FIELD_ASC"))

        val networkOrder = NetworkSourceSortOrder(field = NetworkSourceSortField.STATUS, isAscending = false)
        assertEquals(networkOrder, NetworkSourceSortOrder.fromSettingsValue(networkOrder.toSettingsValue()))
        assertEquals(NetworkSourceSortOrder(), NetworkSourceSortOrder.fromSettingsValue("INVALID"))
    }
}
