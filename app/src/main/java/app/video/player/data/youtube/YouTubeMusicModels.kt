/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.video.player.data.youtube

enum class YouTubeMusicSearchFilter(
  val label: String,
  val params: String?,
) {
  ALL("All", null),
  SONGS("Songs", "EgWKAQIIAWoSEAUQCRAOEAMQBBAKEBUQERAQ"),
  VIDEOS("Videos", "EgWKAQIQAWoSEAUQCRAOEAMQBBAKEBUQERAQ"),
  ALBUMS("Albums", "EgWKAQIYAWoSEAUQCRAOEAMQBBAKEBUQERAQ"),
  PLAYLISTS("Playlists", "EgeKAQQoADgBahIQBRAJEA4QAxAEEAoQFRAREBA%3D"),
  ARTISTS("Artists", "EgWKAQIgAWoSEAUQCRAOEAMQBBAKEBUQERAQ"),
}

data class YouTubeMusicChip(
  val title: String,
  val browseId: String = "FEmusic_home",
  val params: String,
  val isSelected: Boolean = false,
)

data class YouTubeMusicCollection(
  val browseId: String,
  val playlistId: String = "",
  val title: String,
  val subtitle: String = "",
  val thumbnailUrl: String = "",
  val isAlbum: Boolean = false,
  val isArtist: Boolean = false,
  val isFromAccount: Boolean = false,
)

sealed interface YouTubeMusicShelfItem {
  data class Track(
    val video: YouTubeVideoItem,
    val radioPlaylistId: String? = null,
  ) : YouTubeMusicShelfItem

  data class Collection(
    val collection: YouTubeMusicCollection,
  ) : YouTubeMusicShelfItem
}

enum class YouTubeMusicShelfStyle {
  QUICK_PICKS,
  CAROUSEL_CARDS,
  SEARCH_LIST,
}

data class YouTubeMusicShelf(
  val id: String,
  val title: String,
  val strapline: String = "",
  val style: YouTubeMusicShelfStyle,
  val items: List<YouTubeMusicShelfItem>,
)

data class YouTubeMusicHomeData(
  val chips: List<YouTubeMusicChip> = emptyList(),
  val shelves: List<YouTubeMusicShelf> = emptyList(),
  val likedSongs: List<YouTubeVideoItem> = emptyList(),
  val accountCollections: List<YouTubeMusicCollection> = emptyList(),
  val isAuthenticated: Boolean = false,
  val continuationToken: String? = null,
)

data class YouTubeMusicSearchData(
  val topResult: YouTubeMusicShelfItem? = null,
  val shelves: List<YouTubeMusicShelf> = emptyList(),
  val continuationToken: String? = null,
)

data class YouTubeMusicCollectionDetail(
  val collection: YouTubeMusicCollection,
  val tracks: List<YouTubeVideoItem> = emptyList(),
  val relatedCollections: List<YouTubeMusicCollection> = emptyList(),
  val continuationToken: String? = null,
)
