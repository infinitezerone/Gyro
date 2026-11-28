package dev.gyro.core.model

/**
 * Sort order for a media library query, expressed where the database layer can see it.
 *
 * [code] is what the SQL `CASE` expression switches on: Room cannot order by a dynamic column, so the
 * order is chosen inside a single statement instead of by building six different queries.
 */
enum class MediaSort(val code: Int) {
    DATE_MODIFIED_DESC(0),
    DATE_MODIFIED_ASC(1),
    NAME_ASC(2),
    NAME_DESC(3),
    SIZE_DESC(4),
    DURATION_DESC(5),
    SIZE_ASC(6),
    DURATION_ASC(7),
}
