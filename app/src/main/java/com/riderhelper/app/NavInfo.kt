package com.riderhelper.app

/** What the Choice screen last showed, kept in memory only so the OSM button can search for the place. Never saved or logged. */
object NavInfo {
    @Volatile var phase = -1            // 0 = going to the restaurant, 1 = going to the customer
    @Volatile var restaurant = ""
    @Volatile var addr: List<String> = emptyList()
    @Volatile var restaurantAddr = ""   // the restaurant's own (business) address from the pickup screen

    /** Text handed to OsmAnd / Organic Maps on this phone to search. Never sent to any server by this app. */
    fun osmQuery(): String {
        if (phase == 0) {
            val parts = restaurantAddr.split(',').map { it.trim() }
                .filter { it.isNotEmpty() && !it.contains("ward", true) && !Regex("\\d{6}").containsMatchIn(it) }
                .takeLast(3)
            return (listOf(restaurant) + parts).filter { it.isNotBlank() }.joinToString(", ")
        }
        val a = addr.map { it.replace("…", "").trim() }.filter { it.isNotEmpty() }
        return (if (a.size > 1) a.drop(1) else a).joinToString(", ")
    }
}
