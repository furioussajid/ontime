package com.ontime.battery.data

import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes every table as a CSV file inside one zip. */
object Export {
    private val tables = listOf("sessions", "apps", "charges", "caps", "rests", "chargeuse", "levels")
    private val times = setOf("start", "fin", "wall", "session")

    private val titles = mapOf(
        "fin" to "end", "wall" to "time", "trig" to "startedBy", "pkg" to "app", "mah" to "mAh",
        "heat" to "msTimesTempC", "pend" to "msNotYetShared",
    )

    fun write(context: Context, to: Uri) {
        val db = Db.get(context).readableDatabase
        val iso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val stream = context.contentResolver.openOutputStream(to, "wt") ?: error("Cannot open the file")
        ZipOutputStream(stream.buffered()).use { zip ->
            for (table in tables) {
                zip.putNextEntry(ZipEntry("$table.csv"))
                db.rawQuery("SELECT * FROM $table", null).use { c ->
                    val names = c.columnNames
                    zip.write((names.joinToString(",") { titles[it] ?: it } + "\r\n").toByteArray())
                    while (c.moveToNext()) {
                        val row = names.indices.joinToString(",") { i ->
                            cell(c, i, iso)
                        }
                        zip.write((row + "\r\n").toByteArray())
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private fun cell(c: Cursor, i: Int, iso: SimpleDateFormat): String = when {
        c.isNull(i) -> ""
        c.getColumnName(i) in times -> iso.format(Date(c.getLong(i)))
        c.getColumnName(i) == "day" -> LocalDate.ofEpochDay(c.getLong(i)).toString()
        // Plain digits: SQLite would shorten large values to 1.8e+07.
        c.getType(i) == Cursor.FIELD_TYPE_FLOAT ->
            BigDecimal(c.getDouble(i)).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        else -> quote(c.getString(i))
    }

    /** Quotes when needed, and stops spreadsheets from running text as a formula. */
    fun quote(s: String): String {
        val safe = if (s.isNotEmpty() && s[0] in "=+@" ) "'$s" else s
        return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
