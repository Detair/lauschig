package io.wolftown.lauschig.absapi.library

import io.wolftown.lauschig.absapi.withTrailingSlash
import okhttp3.HttpUrl
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface LibraryApi {
    @GET("api/libraries")
    suspend fun libraries(): LibrariesResponse

    @GET("api/libraries/{id}/items")
    suspend fun items(
        @Path("id") libraryId: String,
        @Query("limit") limit: Int,
        @Query("page") page: Int,
        @Query("minified") minified: Int = 1,
    ): LibraryItemsPage

    /** All authors of a library (`{ "authors": [...] }`); used for the optional author image and bio. */
    @GET("api/libraries/{id}/authors")
    suspend fun authors(@Path("id") id: String): AuthorsResponse

    /** Newest unheard episodes of a podcast library (404 for book libraries); always pass a [limit]. */
    @GET("api/libraries/{id}/recent-episodes")
    suspend fun recentEpisodes(
        @Path("id") id: String,
        @Query("limit") limit: Int,
        @Query("page") page: Int = 0,
    ): RecentEpisodesResponse

    /** Collections of a (book) library, already filtered by the user's permissions; `limit` 0 = all. */
    @GET("api/libraries/{id}/collections")
    suspend fun collections(@Path("id") libraryId: String): CollectionsPage

    /** The user's own playlists in all libraries they can access. */
    @GET("api/playlists")
    suspend fun playlists(): PlaylistsResponse

    @GET("api/items/{id}")
    suspend fun item(
        @Path("id") id: String,
        @Query("expanded") expanded: Int = 1,
    ): LibraryItemDto
}

/** Original-file download URL for one audio file (`ino` from [AudioFileDto]); honours a sub-path in [base]. */
fun audioFileUrl(base: HttpUrl, itemId: String, ino: String): HttpUrl =
    base.withTrailingSlash().newBuilder()
        .addPathSegments("api/items").addPathSegment(itemId)
        .addPathSegment("file").addPathSegment(ino).addPathSegment("download")
        .build()

/** The base (with a trailing slash) an [audioFileUrl] was built from; null for any other URL. */
fun audioFileBase(url: HttpUrl): HttpUrl? {
    val s = url.pathSegments
    val n = s.size - AUDIO_FILE_SEGMENTS
    if (n < 0 || s[n] != "api" || s[n + 1] != "items" || s[n + 3] != "file" || s[n + 5] != "download") return null
    val base = url.newBuilder().query(null).fragment(null)
    repeat(AUDIO_FILE_SEGMENTS) { base.removePathSegment(base.build().pathSize - 1) }
    return base.build().withTrailingSlash()
}

/** `api/items/<item>/file/<ino>/download` */
private const val AUDIO_FILE_SEGMENTS = 6

fun coverUrl(base: HttpUrl, itemId: String): HttpUrl =
    base.withTrailingSlash().newBuilder()
        .addPathSegments("api/items").addPathSegment(itemId).addPathSegment("cover")
        .build()
