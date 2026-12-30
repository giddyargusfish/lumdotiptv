package tv.lumdot.iptv

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.lumdot.iptv.data.Programme
import tv.lumdot.iptv.epg.GuideDb
import tv.lumdot.iptv.epg.Xmltv

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuideDbTest {
    @Test fun anOlderGuideGainsTheCategoryColumnAndKeepsItsListings() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.openOrCreateDatabase("old.db", 0, null).apply {
            execSQL("CREATE TABLE programme(profile TEXT, channel TEXT, rank INTEGER, listing TEXT, start INTEGER, stop INTEGER, title TEXT, info TEXT, archived INTEGER, PRIMARY KEY(profile, channel, listing, start))")
            execSQL("CREATE TABLE guidechannel(profile TEXT, listing TEXT, name TEXT, PRIMARY KEY(profile, listing))")
            execSQL("INSERT INTO programme VALUES('p','c',0,'l',1000,2000,'Old',' ',0)")
            version = 1
            close()
        }
        val db = GuideDb(context, "old.db")
        db.add("s", "c", 0, "l", Programme("c", 3000, 4000, "New", category = "Food|Cooking"))
        db.publish("s", "q")
        val found = db.upcoming("p", 0, 10) { _, _, _, _ -> true } + db.upcoming("q", 0, 10) { _, _, _, _ -> true }
        assertEquals(listOf("Old" to "", "New" to "Food|Cooking"), found.map { it.title to it.category })
    }

    @Test fun categoryTagsAreReadFromTheGuideFile() {
        val xml = """<tv><programme channel="c" start="20261231100000 +0000" stop="20261231110000 +0000"><title>Show</title><category>Food</category><category lang="en">Cooking</category></programme><programme channel="c" start="20261231110000 +0000" stop="20261231120000 +0000"><title>Next</title></programme></tv>"""
        val out = ArrayList<Programme>()
        Xmltv.parse(xml.byteInputStream(), 0, Long.MAX_VALUE, { _, _ -> true }) { out.add(it) }
        assertEquals(listOf("Food|Cooking", ""), out.map { it.category })
    }
}
