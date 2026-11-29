package com.javmarina.gtfs.model

/**
 * A transit route from GTFS routes.txt.
 *
 * [color] and [textColor] are normalized 6-character uppercase RGB hex strings without a leading '#'
 * (defaulting to GTFS spec defaults "FFFFFF" and "000000" when missing).
 */
data class Route(
    val routeId: String,
    val shortName: String,
    val longName: String,
    val type: Int,
    val color: String,
    val textColor: String
) {
    /** Display label preferring [shortName], falling back to [longName] then [routeId]. */
    val displayName: String
        get() = shortName.ifEmpty { longName.ifEmpty { routeId } }
}
