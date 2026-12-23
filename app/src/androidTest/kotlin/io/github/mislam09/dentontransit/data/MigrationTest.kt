package io.github.mislam09.dentontransit.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mislam09.dentontransit.appContext
import io.github.mislam09.dentontransit.data.db.TransitDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import kotlin.test.Test
import kotlin.test.assertEquals

/** Opens a database as released versions of the app left it. */
class MigrationTest {
    @After
    fun delete() {
        appContext.deleteDatabase(NAME)
    }

    @Test
    fun anUpdateFromVersion1KeepsTheScheduleAndWhatWasSaved() {
        createDatabase(version = 1) {
            execSQL("INSERT INTO routes VALUES ('4921', 'DP141', 'Discovery Prk', 'UNT Transfer', 'Discovery Park', 0, 255)")
            execSQL("INSERT INTO saved_stops VALUES ('839387', 'Discovery Park', 7)")
            execSQL("INSERT INTO recent_trips VALUES ('4216846', '839387', 'UNT Transfer', 'Discovery Park', 570, 8)")
        }
        // Room migrates when it opens the file, and fails if the result differs from the current entities.
        val database = Room.databaseBuilder(appContext, TransitDatabase::class.java, NAME).build()
        runBlocking {
            assertEquals("DP141" to 255, database.scheduleDao().routes().single().let { it.code to it.color })
            assertEquals("839387", database.savedDao().observeStops().first().single().stopId)
            assertEquals(570, database.savedDao().recentTrip("4216846", "839387")?.arriveByMinute)
        }
        database.close()
    }

    /** Runs the statements that Room exported for [version] when it was current. */
    private fun createDatabase(version: Int, fill: SQLiteDatabase.() -> Unit) {
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("${TransitDatabase::class.java.name}/$version.json").bufferedReader()
            .use { JSONObject(it.readText()) }.getJSONObject("database")
        appContext.openOrCreateDatabase(NAME, 0, null).use { database ->
            for (entity in schema.getJSONArray("entities").objects()) {
                val statements = listOf(entity) + entity.optJSONArray("indices")?.objects().orEmpty()
                for (statement in statements) {
                    database.execSQL(statement.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) database.execSQL(setup.getString(index))
            database.fill()
            database.version = version
        }
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)

    private companion object {
        const val NAME = "migration-test.db"
    }
}
