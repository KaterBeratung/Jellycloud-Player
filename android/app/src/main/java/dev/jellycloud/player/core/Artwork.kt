package dev.jellycloud.player.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Bildadressen eines Jellyfin-Servers (Vorlage: imageURL, posterURL, thumbURL, backdropURL, logoURL in JellyfinClient.swift der Apple-App).
// Bilder brauchen keine Anmeldung; die Adresse traegt das Bild-Tag, damit der Zwischenspeicher bei einem neuen Bild neu laedt.

class Artwork(private val baseUrl: String) {
    data class Image(val url: String, val blurHash: String?)

    fun url(itemId: String, type: String = "Primary", tag: String?, maxWidth: Int): String? {
        val b = "${baseUrl.trimEnd('/')}/Items/$itemId/Images/$type".toHttpUrlOrNull()?.newBuilder() ?: return null
        b.addQueryParameter("maxWidth", maxWidth.toString()).addQueryParameter("quality", "90")
        if (tag != null) b.addQueryParameter("tag", tag)
        return b.build().toString()
    }

    /** Hochformat-Poster; Folgen und Staffeln ohne eigenes Poster zeigen das ihrer Serie. */
    fun poster(item: BaseItem, maxWidth: Int = 400): Image? {
        val tag = item.imageTags?.primary
        if ((item.isEpisode || tag == null) && item.seriesId != null && item.seriesPrimaryImageTag != null)
            return url(item.seriesId, tag = item.seriesPrimaryImageTag, maxWidth = maxWidth)?.let { Image(it, item.blurHash("Primary", item.seriesPrimaryImageTag)) }
        if (tag == null) return null
        return url(item.id, tag = tag, maxWidth = maxWidth)?.let { Image(it, item.blurHash("Primary", tag)) }
    }

    /** Logo (Schriftzug) eines Films oder einer Serie; Folgen zeigen das Logo ihrer Serie. */
    fun logo(item: BaseItem, maxWidth: Int = 700): Image? {
        item.imageTags?.logo?.let { tag -> return url(item.id, "Logo", tag, maxWidth)?.let { Image(it, null) } }
        if (item.parentLogoItemId != null && item.parentLogoImageTag != null)
            return url(item.parentLogoItemId, "Logo", item.parentLogoImageTag, maxWidth)?.let { Image(it, null) }
        return null
    }

    /** Querformat fuer Weiterschauen und Als Naechstes: bei Folgen das Standbild, sonst Hintergrund vor Thumb vor Poster. */
    fun thumb(item: BaseItem, maxWidth: Int = 640): Image? {
        if (item.isEpisode) item.imageTags?.primary?.let { tag -> return url(item.id, tag = tag, maxWidth = maxWidth)?.let { Image(it, item.blurHash("Primary", tag)) } }
        item.backdropImageTags?.firstOrNull()?.let { tag -> return url(item.id, "Backdrop", tag, maxWidth)?.let { Image(it, item.blurHash("Backdrop", tag)) } }
        val parent = item.parentBackdropItemId
        val parentTag = item.parentBackdropImageTags?.firstOrNull()
        if (parent != null && parentTag != null) return url(parent, "Backdrop", parentTag, maxWidth)?.let { Image(it, item.blurHash("Backdrop", parentTag)) }
        item.imageTags?.thumb?.let { tag -> return url(item.id, "Thumb", tag, maxWidth)?.let { Image(it, item.blurHash("Thumb", tag)) } }
        return poster(item, maxWidth)
    }

    /**
     * Bild fuer "Läuft gerade" und "Auf diesem Gerät fortsetzen" (Apple 116.4, `titleThumbURL`): die Miniaturansicht des Films, bei Folgen die der Serie
     * (`Handoff.titleThumb`); ohne sie wie bis 1.2.70 (`thumb`: bei Folgen das Standbild, sonst Hintergrund).
     */
    fun titleThumb(item: BaseItem, maxWidth: Int = 320): Image? =
        Handoff.titleThumb(item)?.let { ref -> url(ref.itemId, "Thumb", ref.tag, maxWidth)?.let { Image(it, null) } } ?: thumb(item, maxWidth)

    fun backdrop(item: BaseItem, maxWidth: Int = 1280): Image? {
        item.backdropImageTags?.firstOrNull()?.let { tag -> return url(item.id, "Backdrop", tag, maxWidth)?.let { Image(it, item.blurHash("Backdrop", tag)) } }
        val parent = item.parentBackdropItemId
        val parentTag = item.parentBackdropImageTags?.firstOrNull()
        if (parent != null && parentTag != null) return url(parent, "Backdrop", parentTag, maxWidth)?.let { Image(it, item.blurHash("Backdrop", parentTag)) }
        return thumb(item, maxWidth)
    }

    fun person(person: Person, maxWidth: Int = 300): Image? {
        val id = person.id ?: return null
        val tag = person.primaryImageTag ?: return null
        return url(id, tag = tag, maxWidth = maxWidth)?.let { Image(it, person.imageBlurHashes?.get("Primary")?.get(tag)) }
    }

    fun userImage(userId: String, tag: String?, maxWidth: Int = 160): String? {
        val b = "${baseUrl.trimEnd('/')}/Users/$userId/Images/Primary".toHttpUrlOrNull()?.newBuilder() ?: return null
        b.addQueryParameter("maxWidth", maxWidth.toString()).addQueryParameter("quality", "90")
        if (tag != null) b.addQueryParameter("tag", tag)
        return b.build().toString()
    }
}
