package com.rusiru.parcelroute

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * One delivery stop. Several parcels for the same address share one stop
 * (see [count]); [photoPaths] holds one internal-storage path per parcel
 * photo, joined with "|" in the database.
 */
data class Stop(
    val id: Long,
    val address: String,
    val road: String,
    val house: String,
    val lat: Double?,
    val lng: Double?,
    val count: Int,
    val done: Boolean,
    val photoPaths: List<String>
) {
    val hasPin: Boolean get() = lat != null && lng != null

    /** Numeric part of the house number, for sorting along a road. */
    val houseNumber: Int
        get() = house.takeWhile { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE
}

/** Road-name parsing/grouping, ported from the web version. */
object AddressParser {

    private val suffixes = mapOf(
        "st" to "Street", "street" to "Street",
        "rd" to "Road", "road" to "Road",
        "ave" to "Avenue", "avenue" to "Avenue",
        "dr" to "Drive", "drive" to "Drive",
        "pl" to "Place", "place" to "Place",
        "cres" to "Crescent", "crescent" to "Crescent",
        "tce" to "Terrace", "terrace" to "Terrace",
        "ln" to "Lane", "lane" to "Lane",
        "way" to "Way",
        "hwy" to "Highway", "highway" to "Highway",
        "blvd" to "Boulevard", "boulevard" to "Boulevard",
        "pde" to "Parade", "parade" to "Parade",
        "sq" to "Square", "square" to "Square"
    )

    data class Parsed(val road: String, val house: String)

    /**
     * "52 Connaught St, Blockhouse Bay" -> road "Connaught Street", house "52".
     * "2/52 Connaught Street" -> house "52" (the street number, for sorting).
     * Abbreviations are expanded and casing normalised so "connaught st" and
     * "Connaught Street" land in the same road category.
     */
    fun parse(address: String): Parsed {
        val first = address.substringBefore(',').trim()
        if (first.isEmpty()) return Parsed("Road not recognised", "")

        var house = ""
        var rest = first
        val unitMatch = Regex("""^\d+/(\d+[A-Za-z]?)\s+(.*)$""").find(first)
        val houseMatch = Regex("""^(\d+[A-Za-z]?)\s+(.*)$""").find(first)
        when {
            unitMatch != null -> {
                house = unitMatch.groupValues[1]
                rest = unitMatch.groupValues[2]
            }
            houseMatch != null -> {
                house = houseMatch.groupValues[1]
                rest = houseMatch.groupValues[2]
            }
        }

        val words = rest.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (words.size < 2) return Parsed("Road not recognised", house)

        val last = words.last().lowercase().removeSuffix(".")
        val fullSuffix = suffixes[last] ?: return Parsed("Road not recognised", house)
        val roadName = words.dropLast(1).joinToString(" ") { titleCase(it) }
        return Parsed("$roadName $fullSuffix", house)
    }

    /** Key used to merge parcels for the same address into one stop. */
    fun normalize(address: String): String {
        var text = address.lowercase().replace(Regex("""\s+"""), " ").trim()
        for ((abbr, full) in suffixes) {
            text = text.replace(Regex("""\b$abbr\.?(?=[,\s]|$)"""), full.lowercase())
        }
        return text
    }

    private fun titleCase(word: String): String =
        word.lowercase().replaceFirstChar { it.uppercase() }
}

/**
 * Offline-first storage: a plain SQLite database on the phone.
 * No account, no server, works with no internet at all.
 */
class DbHelper(context: Context) :
    SQLiteOpenHelper(context, "parcel_route.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE stops (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                address TEXT NOT NULL,
                road TEXT NOT NULL,
                house TEXT NOT NULL DEFAULT '',
                lat REAL,
                lng REAL,
                parcel_count INTEGER NOT NULL DEFAULT 1,
                done INTEGER NOT NULL DEFAULT 0,
                photo_paths TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 only so far; nothing to migrate yet.
    }

    fun allStops(): MutableList<Stop> {
        val result = mutableListOf<Stop>()
        readableDatabase.query(
            "stops", null, null, null, null, null, "id ASC"
        ).use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow("id")
            val addressCol = cursor.getColumnIndexOrThrow("address")
            val roadCol = cursor.getColumnIndexOrThrow("road")
            val houseCol = cursor.getColumnIndexOrThrow("house")
            val latCol = cursor.getColumnIndexOrThrow("lat")
            val lngCol = cursor.getColumnIndexOrThrow("lng")
            val countCol = cursor.getColumnIndexOrThrow("parcel_count")
            val doneCol = cursor.getColumnIndexOrThrow("done")
            val photoCol = cursor.getColumnIndexOrThrow("photo_paths")
            while (cursor.moveToNext()) {
                val photos = cursor.getString(photoCol)
                    .split("|").filter { it.isNotBlank() }
                result.add(
                    Stop(
                        id = cursor.getLong(idCol),
                        address = cursor.getString(addressCol),
                        road = cursor.getString(roadCol),
                        house = cursor.getString(houseCol),
                        lat = if (cursor.isNull(latCol)) null else cursor.getDouble(latCol),
                        lng = if (cursor.isNull(lngCol)) null else cursor.getDouble(lngCol),
                        count = cursor.getInt(countCol),
                        done = cursor.getInt(doneCol) != 0,
                        photoPaths = photos
                    )
                )
            }
        }
        return result
    }

    fun insertStop(address: String, road: String, house: String, photoPath: String?): Long {
        val values = ContentValues().apply {
            put("address", address)
            put("road", road)
            put("house", house)
            put("parcel_count", 1)
            put("done", 0)
            put("photo_paths", photoPath ?: "")
        }
        return writableDatabase.insert("stops", null, values)
    }

    /** Another parcel for an existing stop: bump the count, keep the photo. */
    fun addParcelToStop(stop: Stop, photoPath: String?) {
        val photos = if (photoPath != null) stop.photoPaths + photoPath else stop.photoPaths
        val values = ContentValues().apply {
            put("parcel_count", stop.count + 1)
            put("photo_paths", photos.joinToString("|"))
        }
        writableDatabase.update("stops", values, "id = ?", arrayOf(stop.id.toString()))
    }

    fun setCoordinates(id: Long, lat: Double, lng: Double) {
        val values = ContentValues().apply {
            put("lat", lat)
            put("lng", lng)
        }
        writableDatabase.update("stops", values, "id = ?", arrayOf(id.toString()))
    }

    fun setDone(id: Long, done: Boolean) {
        val values = ContentValues().apply { put("done", if (done) 1 else 0) }
        writableDatabase.update("stops", values, "id = ?", arrayOf(id.toString()))
    }

    fun deleteStop(id: Long) {
        writableDatabase.delete("stops", "id = ?", arrayOf(id.toString()))
    }

    fun deleteDelivered() {
        writableDatabase.delete("stops", "done = 1", null)
    }
}
