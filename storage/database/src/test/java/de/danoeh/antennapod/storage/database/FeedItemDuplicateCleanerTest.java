package de.danoeh.antennapod.storage.database;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
public class FeedItemDuplicateCleanerTest {
    private SQLiteDatabase db;

    @Before
    public void setUp() {
        db = SQLiteDatabase.createInMemory(new SQLiteDatabase.OpenParams.Builder().build());
        db.execSQL("CREATE TABLE Feeds (id INTEGER PRIMARY KEY AUTOINCREMENT)");
        db.execSQL("CREATE TABLE FeedItems ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, pubDate INTEGER, read INTEGER,"
                + " link TEXT, description TEXT, payment_link TEXT, media INTEGER, feed INTEGER,"
                + " has_simple_chapters INTEGER, item_identifier TEXT, image_url TEXT,"
                + " auto_download INTEGER, podcastindex_chapter_url TEXT,"
                + " podcastindex_transcript_type TEXT, podcastindex_transcript_url TEXT,"
                + " social_interact_url TEXT)");
        db.execSQL("CREATE TABLE FeedMedia ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, duration INTEGER, file_url TEXT,"
                + " download_url TEXT, downloaded INTEGER, position INTEGER, filesize INTEGER,"
                + " mime_type TEXT, playback_completion_date INTEGER, feeditem INTEGER,"
                + " played_duration INTEGER, has_embedded_picture INTEGER, last_played_time INTEGER)");
        db.execSQL("CREATE TABLE DownloadLog ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, feedfile INTEGER, feedfile_type INTEGER,"
                + " reason INTEGER, successful INTEGER, completion_date INTEGER,"
                + " reason_detailed TEXT, title TEXT)");
        db.execSQL("CREATE TABLE Queue (id INTEGER PRIMARY KEY, feeditem INTEGER, feed INTEGER)");
        db.execSQL("CREATE TABLE Favorites (id INTEGER PRIMARY KEY, feeditem INTEGER, feed INTEGER)");
        db.execSQL("CREATE TABLE SimpleChapters ("
                + "id INTEGER PRIMARY KEY, title TEXT, start INTEGER, feeditem INTEGER,"
                + " link TEXT, image_url TEXT, type INTEGER)");
        insertDuplicateRows();
    }

    @After
    public void tearDown() {
        db.close();
    }

    @Test
    public void testMergesDuplicateIdentifiersAndPlaybackHistory() {
        FeedItemDuplicateCleaner.deduplicateByIdentifier(db);
        db.execSQL(PodDBAdapter.CREATE_UNIQUE_INDEX_FEEDITEMS_FEED_IDENTIFIER);

        assertEquals(1, count("SELECT COUNT(*) FROM FeedItems WHERE feed = 1"
                + " AND item_identifier = 'same-guid'"));
        assertEquals(1, queryInt("SELECT read FROM FeedItems WHERE id = 1"));
        assertEquals(1, queryInt("SELECT has_simple_chapters FROM FeedItems WHERE id = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM FeedItems WHERE id = 2"));
        assertEquals(1, count("SELECT COUNT(*) FROM FeedMedia WHERE id = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM FeedMedia WHERE id = 2"));

        try (Cursor media = db.query("FeedMedia", null, "id = 1", null, null, null, null)) {
            media.moveToFirst();
            assertEquals(20000, media.getInt(media.getColumnIndexOrThrow("duration")));
            assertEquals(300, media.getInt(media.getColumnIndexOrThrow("position")));
            assertEquals(2000L, media.getLong(media.getColumnIndexOrThrow("filesize")));
            assertEquals("/data/episode.mp3", media.getString(media.getColumnIndexOrThrow("file_url")));
            assertEquals(5000L, media.getLong(media.getColumnIndexOrThrow("downloaded")));
            assertEquals(9000L, media.getLong(media.getColumnIndexOrThrow("playback_completion_date")));
            assertEquals(3000, media.getInt(media.getColumnIndexOrThrow("played_duration")));
            assertEquals(6000L, media.getLong(media.getColumnIndexOrThrow("last_played_time")));
            assertEquals(1, media.getInt(media.getColumnIndexOrThrow("has_embedded_picture")));
        }

        assertEquals(1, count("SELECT COUNT(*) FROM Queue WHERE feeditem = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM Queue WHERE feeditem = 2"));
        assertEquals(1, count("SELECT COUNT(*) FROM Favorites WHERE feeditem = 1"));
        assertEquals(0, count("SELECT COUNT(*) FROM Favorites WHERE feeditem = 2"));
        assertEquals(1, count("SELECT COUNT(*) FROM SimpleChapters WHERE feeditem = 1"));
        assertEquals(1, count("SELECT COUNT(*) FROM DownloadLog"
                + " WHERE feedfile = 1 AND feedfile_type = " + FeedMedia.FEEDFILETYPE_FEEDMEDIA));
        assertEquals(0, count("SELECT COUNT(*) FROM DownloadLog"
                + " WHERE feedfile = 2 AND feedfile_type = " + FeedMedia.FEEDFILETYPE_FEEDMEDIA));
        assertEquals(1, count("SELECT COUNT(*) FROM FeedItems WHERE feed = 1"
                + " AND item_identifier = 'new-guid'"));
        assertEquals(FeedItem.NEW, queryInt("SELECT read FROM FeedItems WHERE id = 3"));
        assertEquals(0, count("SELECT COUNT(*) FROM FeedItems WHERE id = 4"));
    }

    private void insertDuplicateRows() {
        ContentValues itemOne = new ContentValues();
        itemOne.put(PodDBAdapter.KEY_ID, 1L);
        itemOne.put(PodDBAdapter.KEY_FEED, 1L);
        itemOne.put(PodDBAdapter.KEY_ITEM_IDENTIFIER, "same-guid");
        itemOne.put(PodDBAdapter.KEY_READ, FeedItem.UNPLAYED);
        itemOne.put(PodDBAdapter.KEY_HAS_CHAPTERS, 0);
        itemOne.put(PodDBAdapter.KEY_PUBDATE, 1000L);
        db.insert(PodDBAdapter.TABLE_NAME_FEED_ITEMS, null, itemOne);

        ContentValues itemTwo = new ContentValues();
        itemTwo.put(PodDBAdapter.KEY_ID, 2L);
        itemTwo.put(PodDBAdapter.KEY_FEED, 1L);
        itemTwo.put(PodDBAdapter.KEY_ITEM_IDENTIFIER, "same-guid");
        itemTwo.put(PodDBAdapter.KEY_READ, FeedItem.PLAYED);
        itemTwo.put(PodDBAdapter.KEY_HAS_CHAPTERS, 1);
        itemTwo.put(PodDBAdapter.KEY_PUBDATE, 1000L);
        db.insert(PodDBAdapter.TABLE_NAME_FEED_ITEMS, null, itemTwo);

        ContentValues mediaOne = new ContentValues();
        mediaOne.put(PodDBAdapter.KEY_ID, 1L);
        mediaOne.put(PodDBAdapter.KEY_FEEDITEM, 1L);
        mediaOne.put(PodDBAdapter.KEY_DURATION, 10000);
        mediaOne.put(PodDBAdapter.KEY_POSITION, 100);
        mediaOne.put(PodDBAdapter.KEY_SIZE, 1000L);
        mediaOne.put(PodDBAdapter.KEY_MIME_TYPE, "audio/mpeg");
        mediaOne.put(PodDBAdapter.KEY_DOWNLOAD_URL, "https://example.com/episode.mp3");
        mediaOne.put(PodDBAdapter.KEY_DOWNLOAD_DATE, 0L);
        mediaOne.put(PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY, 9000L);
        mediaOne.put(PodDBAdapter.KEY_PLAYED_DURATION, 1000);
        mediaOne.put(PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS, 2000L);
        mediaOne.put(PodDBAdapter.KEY_HAS_EMBEDDED_PICTURE, 0);
        db.insert(PodDBAdapter.TABLE_NAME_FEED_MEDIA, null, mediaOne);

        ContentValues mediaTwo = new ContentValues();
        mediaTwo.put(PodDBAdapter.KEY_ID, 2L);
        mediaTwo.put(PodDBAdapter.KEY_FEEDITEM, 2L);
        mediaTwo.put(PodDBAdapter.KEY_DURATION, 20000);
        mediaTwo.put(PodDBAdapter.KEY_POSITION, 300);
        mediaTwo.put(PodDBAdapter.KEY_SIZE, 2000L);
        mediaTwo.put(PodDBAdapter.KEY_MIME_TYPE, "audio/mp3");
        mediaTwo.put(PodDBAdapter.KEY_DOWNLOAD_URL, "https://example.com/episode.mp3");
        mediaTwo.put(PodDBAdapter.KEY_FILE_URL, "/data/episode.mp3");
        mediaTwo.put(PodDBAdapter.KEY_DOWNLOAD_DATE, 5000L);
        mediaTwo.put(PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY, 1000L);
        mediaTwo.put(PodDBAdapter.KEY_PLAYED_DURATION, 2000);
        mediaTwo.put(PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS, 6000L);
        mediaTwo.put(PodDBAdapter.KEY_HAS_EMBEDDED_PICTURE, 1);
        db.insert(PodDBAdapter.TABLE_NAME_FEED_MEDIA, null, mediaTwo);

        insertReference(PodDBAdapter.TABLE_NAME_QUEUE, 1L, 1L);
        insertReference(PodDBAdapter.TABLE_NAME_QUEUE, 2L, 2L);
        insertReference(PodDBAdapter.TABLE_NAME_FAVORITES, 1L, 2L);

        ContentValues chapter = new ContentValues();
        chapter.put(PodDBAdapter.KEY_ID, 1L);
        chapter.put(PodDBAdapter.KEY_TITLE, "Chapter");
        chapter.put(PodDBAdapter.KEY_START, 0L);
        chapter.put(PodDBAdapter.KEY_FEEDITEM, 2L);
        db.insert(PodDBAdapter.TABLE_NAME_SIMPLECHAPTERS, null, chapter);

        ContentValues log = new ContentValues();
        log.put(PodDBAdapter.KEY_ID, 1L);
        log.put(PodDBAdapter.KEY_FEEDFILE, 2L);
        log.put(PodDBAdapter.KEY_FEEDFILETYPE, FeedMedia.FEEDFILETYPE_FEEDMEDIA);
        log.put(PodDBAdapter.KEY_SUCCESSFUL, 1);
        db.insert(PodDBAdapter.TABLE_NAME_DOWNLOAD_LOG, null, log);

        ContentValues newItemOne = new ContentValues();
        newItemOne.put(PodDBAdapter.KEY_ID, 3L);
        newItemOne.put(PodDBAdapter.KEY_FEED, 1L);
        newItemOne.put(PodDBAdapter.KEY_ITEM_IDENTIFIER, "new-guid");
        newItemOne.put(PodDBAdapter.KEY_READ, FeedItem.NEW);
        newItemOne.put(PodDBAdapter.KEY_HAS_CHAPTERS, 0);
        newItemOne.put(PodDBAdapter.KEY_PUBDATE, 2000L);
        db.insert(PodDBAdapter.TABLE_NAME_FEED_ITEMS, null, newItemOne);

        ContentValues newItemTwo = new ContentValues();
        newItemTwo.put(PodDBAdapter.KEY_ID, 4L);
        newItemTwo.put(PodDBAdapter.KEY_FEED, 1L);
        newItemTwo.put(PodDBAdapter.KEY_ITEM_IDENTIFIER, "new-guid");
        newItemTwo.put(PodDBAdapter.KEY_READ, FeedItem.NEW);
        newItemTwo.put(PodDBAdapter.KEY_HAS_CHAPTERS, 0);
        newItemTwo.put(PodDBAdapter.KEY_PUBDATE, 2000L);
        db.insert(PodDBAdapter.TABLE_NAME_FEED_ITEMS, null, newItemTwo);
    }

    private void insertReference(String table, long id, long itemId) {
        ContentValues values = new ContentValues();
        values.put(PodDBAdapter.KEY_ID, id);
        values.put(PodDBAdapter.KEY_FEEDITEM, itemId);
        values.put(PodDBAdapter.KEY_FEED, 1L);
        db.insert(table, null, values);
    }

    private int count(String query) {
        return queryInt(query);
    }

    private int queryInt(String query) {
        try (Cursor cursor = db.rawQuery(query, null)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }
}
