package de.danoeh.antennapod.storage.database;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;

import java.util.ArrayList;
import java.util.List;

final class FeedItemDuplicateCleaner {
    private FeedItemDuplicateCleaner() {
    }

    static void deduplicateByIdentifier(SQLiteDatabase db) {
        String query = "SELECT " + PodDBAdapter.KEY_FEED + ", " + PodDBAdapter.KEY_ITEM_IDENTIFIER
                + " FROM " + PodDBAdapter.TABLE_NAME_FEED_ITEMS
                + " WHERE " + PodDBAdapter.KEY_ITEM_IDENTIFIER + " IS NOT NULL"
                + " AND " + PodDBAdapter.KEY_ITEM_IDENTIFIER + " <> ''"
                + " GROUP BY " + PodDBAdapter.KEY_FEED + ", " + PodDBAdapter.KEY_ITEM_IDENTIFIER
                + " HAVING COUNT(*) > 1";
        try (Cursor groups = db.rawQuery(query, null)) {
            while (groups.moveToNext()) {
                long feedId = groups.getLong(0);
                String identifier = groups.getString(1);
                long canonicalItemId = findCanonicalItemId(db, feedId, identifier);
                if (canonicalItemId != 0) {
                    mergeGroup(db, feedId, identifier, canonicalItemId);
                }
            }
        }
    }

    private static long findCanonicalItemId(SQLiteDatabase db, long feedId, String identifier) {
        String query = "SELECT i." + PodDBAdapter.KEY_ID
                + " FROM " + PodDBAdapter.TABLE_NAME_FEED_ITEMS + " AS i"
                + " LEFT JOIN " + PodDBAdapter.TABLE_NAME_FEED_MEDIA + " AS m"
                + " ON m." + PodDBAdapter.KEY_FEEDITEM + " = i." + PodDBAdapter.KEY_ID
                + " WHERE i." + PodDBAdapter.KEY_FEED + " = ?"
                + " AND i." + PodDBAdapter.KEY_ITEM_IDENTIFIER + " = ?"
                + " ORDER BY CASE WHEN m." + PodDBAdapter.KEY_ID + " IS NULL THEN 0 ELSE 1 END DESC,"
                + " COALESCE(m." + PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY + ", 0) DESC,"
                + " COALESCE(m." + PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS + ", 0) DESC,"
                + " COALESCE(m." + PodDBAdapter.KEY_PLAYED_DURATION + ", 0) DESC,"
                + " i." + PodDBAdapter.KEY_ID + " ASC LIMIT 1";
        try (Cursor cursor = db.rawQuery(query, new String[]{String.valueOf(feedId), identifier})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    private static void mergeGroup(SQLiteDatabase db, long feedId, String identifier, long canonicalItemId) {
        List<Long> duplicateItemIds = new ArrayList<>();
        try (Cursor items = db.query(PodDBAdapter.TABLE_NAME_FEED_ITEMS,
                new String[]{PodDBAdapter.KEY_ID},
                PodDBAdapter.KEY_FEED + " = ? AND " + PodDBAdapter.KEY_ITEM_IDENTIFIER + " = ?"
                        + " AND " + PodDBAdapter.KEY_ID + " <> ?",
                new String[]{String.valueOf(feedId), identifier, String.valueOf(canonicalItemId)},
                null, null, PodDBAdapter.KEY_ID + " ASC")) {
            while (items.moveToNext()) {
                duplicateItemIds.add(items.getLong(0));
            }
        }
        for (long duplicateItemId : duplicateItemIds) {
            mergeItem(db, canonicalItemId, duplicateItemId, feedId);
        }
    }

    private static void mergeItem(SQLiteDatabase db, long canonicalItemId, long duplicateItemId, long feedId) {
        mergeItemState(db, canonicalItemId, duplicateItemId);

        long targetMediaId = findPrimaryMediaId(db, canonicalItemId);
        if (targetMediaId == 0) {
            targetMediaId = findPrimaryMediaId(db, duplicateItemId);
        }
        if (targetMediaId != 0) {
            db.execSQL("UPDATE " + PodDBAdapter.TABLE_NAME_FEED_MEDIA
                            + " SET " + PodDBAdapter.KEY_FEEDITEM + " = ? WHERE " + PodDBAdapter.KEY_ID + " = ?",
                    new Object[]{canonicalItemId, targetMediaId});

            List<Long> mediaIds = getMediaIds(db, canonicalItemId);
            mediaIds.addAll(getMediaIds(db, duplicateItemId));
            for (long sourceMediaId : mediaIds) {
                if (sourceMediaId == targetMediaId) {
                    continue;
                }
                mergeMedia(db, targetMediaId, sourceMediaId);
                reassignMediaDownloadLogs(db, targetMediaId, sourceMediaId);
                db.delete(PodDBAdapter.TABLE_NAME_FEED_MEDIA, PodDBAdapter.KEY_ID + " = ?",
                        new String[]{String.valueOf(sourceMediaId)});
            }
        }

        reassignItemReferences(db, canonicalItemId, duplicateItemId, feedId);
        db.delete(PodDBAdapter.TABLE_NAME_FEED_ITEMS, PodDBAdapter.KEY_ID + " = ?",
                new String[]{String.valueOf(duplicateItemId)});
    }

    private static void mergeItemState(SQLiteDatabase db, long canonicalItemId, long duplicateItemId) {
        int readState = FeedItem.NEW;
        int hasChapters = 0;
        try (Cursor cursor = db.query(PodDBAdapter.TABLE_NAME_FEED_ITEMS,
                new String[]{PodDBAdapter.KEY_READ, PodDBAdapter.KEY_HAS_CHAPTERS},
                PodDBAdapter.KEY_ID + " IN (?, ?)",
                new String[]{String.valueOf(canonicalItemId), String.valueOf(duplicateItemId)},
                null, null, null)) {
            while (cursor.moveToNext()) {
                readState = Math.max(readState, cursor.getInt(0));
                hasChapters = Math.max(hasChapters, cursor.getInt(1));
            }
        }
        ContentValues values = new ContentValues();
        values.put(PodDBAdapter.KEY_READ, readState);
        values.put(PodDBAdapter.KEY_HAS_CHAPTERS, hasChapters);
        db.update(PodDBAdapter.TABLE_NAME_FEED_ITEMS, values, PodDBAdapter.KEY_ID + " = ?",
                new String[]{String.valueOf(canonicalItemId)});
    }

    private static long findPrimaryMediaId(SQLiteDatabase db, long itemId) {
        String query = "SELECT " + PodDBAdapter.KEY_ID + " FROM " + PodDBAdapter.TABLE_NAME_FEED_MEDIA
                + " WHERE " + PodDBAdapter.KEY_FEEDITEM + " = ?"
                + " ORDER BY " + PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY + " DESC,"
                + " " + PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS + " DESC,"
                + " " + PodDBAdapter.KEY_ID + " ASC LIMIT 1";
        try (Cursor cursor = db.rawQuery(query, new String[]{String.valueOf(itemId)})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    private static List<Long> getMediaIds(SQLiteDatabase db, long itemId) {
        List<Long> mediaIds = new ArrayList<>();
        try (Cursor cursor = db.query(PodDBAdapter.TABLE_NAME_FEED_MEDIA,
                new String[]{PodDBAdapter.KEY_ID}, PodDBAdapter.KEY_FEEDITEM + " = ?",
                new String[]{String.valueOf(itemId)}, null, null, PodDBAdapter.KEY_ID + " ASC")) {
            while (cursor.moveToNext()) {
                mediaIds.add(cursor.getLong(0));
            }
        }
        return mediaIds;
    }

    private static void mergeMedia(SQLiteDatabase db, long targetMediaId, long sourceMediaId) {
        try (Cursor target = queryMedia(db, targetMediaId);
                Cursor source = queryMedia(db, sourceMediaId)) {
            if (!target.moveToFirst() || !source.moveToFirst()) {
                return;
            }
            ContentValues values = new ContentValues();
            values.put(PodDBAdapter.KEY_DURATION,
                    Math.max(target.getInt(target.getColumnIndexOrThrow(PodDBAdapter.KEY_DURATION)),
                            source.getInt(source.getColumnIndexOrThrow(PodDBAdapter.KEY_DURATION))));
            values.put(PodDBAdapter.KEY_POSITION,
                    Math.max(target.getInt(target.getColumnIndexOrThrow(PodDBAdapter.KEY_POSITION)),
                            source.getInt(source.getColumnIndexOrThrow(PodDBAdapter.KEY_POSITION))));
            values.put(PodDBAdapter.KEY_SIZE,
                    Math.max(target.getLong(target.getColumnIndexOrThrow(PodDBAdapter.KEY_SIZE)),
                            source.getLong(source.getColumnIndexOrThrow(PodDBAdapter.KEY_SIZE))));
            putStringIfBlank(values, target, source, PodDBAdapter.KEY_MIME_TYPE);
            putStringIfBlank(values, target, source, PodDBAdapter.KEY_DOWNLOAD_URL);
            putStringIfBlank(values, target, source, PodDBAdapter.KEY_FILE_URL);
            values.put(PodDBAdapter.KEY_DOWNLOAD_DATE,
                    Math.max(target.getLong(target.getColumnIndexOrThrow(PodDBAdapter.KEY_DOWNLOAD_DATE)),
                            source.getLong(source.getColumnIndexOrThrow(PodDBAdapter.KEY_DOWNLOAD_DATE))));
            values.put(PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY,
                    Math.max(target.getLong(target.getColumnIndexOrThrow(PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY)),
                            source.getLong(source.getColumnIndexOrThrow(PodDBAdapter.KEY_LAST_PLAYED_TIME_HISTORY))));
            int playedDuration = (int) Math.min(Integer.MAX_VALUE,
                    (long) target.getInt(target.getColumnIndexOrThrow(PodDBAdapter.KEY_PLAYED_DURATION))
                            + source.getInt(source.getColumnIndexOrThrow(PodDBAdapter.KEY_PLAYED_DURATION)));
            values.put(PodDBAdapter.KEY_PLAYED_DURATION, playedDuration);
            values.put(PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS,
                    Math.max(target.getLong(target.getColumnIndexOrThrow(
                                    PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS)),
                            source.getLong(source.getColumnIndexOrThrow(
                                    PodDBAdapter.KEY_LAST_PLAYED_TIME_STATISTICS))));
            values.put(PodDBAdapter.KEY_HAS_EMBEDDED_PICTURE,
                    Math.max(target.getInt(target.getColumnIndexOrThrow(PodDBAdapter.KEY_HAS_EMBEDDED_PICTURE)),
                            source.getInt(source.getColumnIndexOrThrow(PodDBAdapter.KEY_HAS_EMBEDDED_PICTURE))));
            db.update(PodDBAdapter.TABLE_NAME_FEED_MEDIA, values, PodDBAdapter.KEY_ID + " = ?",
                    new String[]{String.valueOf(targetMediaId)});
        }
    }

    private static Cursor queryMedia(SQLiteDatabase db, long mediaId) {
        return db.query(PodDBAdapter.TABLE_NAME_FEED_MEDIA, null, PodDBAdapter.KEY_ID + " = ?",
                new String[]{String.valueOf(mediaId)}, null, null, null);
    }

    private static void putStringIfBlank(ContentValues values, Cursor target, Cursor source, String column) {
        int index = target.getColumnIndexOrThrow(column);
        String targetValue = target.getString(index);
        if (targetValue != null && !targetValue.isEmpty()) {
            values.put(column, targetValue);
            return;
        }
        values.put(column, source.getString(source.getColumnIndexOrThrow(column)));
    }

    private static void reassignMediaDownloadLogs(SQLiteDatabase db, long targetMediaId, long sourceMediaId) {
        db.execSQL("UPDATE " + PodDBAdapter.TABLE_NAME_DOWNLOAD_LOG
                        + " SET " + PodDBAdapter.KEY_FEEDFILE + " = ?"
                        + " WHERE " + PodDBAdapter.KEY_FEEDFILETYPE + " = ?"
                        + " AND " + PodDBAdapter.KEY_FEEDFILE + " = ?",
                new Object[]{targetMediaId, FeedMedia.FEEDFILETYPE_FEEDMEDIA, sourceMediaId});
    }

    private static void reassignItemReferences(SQLiteDatabase db, long canonicalItemId,
                                               long duplicateItemId, long feedId) {
        reassignQueue(db, canonicalItemId, duplicateItemId, feedId);
        reassignFavorites(db, canonicalItemId, duplicateItemId);
        db.execSQL("UPDATE " + PodDBAdapter.TABLE_NAME_SIMPLECHAPTERS
                        + " SET " + PodDBAdapter.KEY_FEEDITEM + " = ? WHERE " + PodDBAdapter.KEY_FEEDITEM + " = ?",
                new Object[]{canonicalItemId, duplicateItemId});
    }

    private static void reassignQueue(SQLiteDatabase db, long canonicalItemId,
                                      long duplicateItemId, long feedId) {
        if (countReferences(db, PodDBAdapter.TABLE_NAME_QUEUE, canonicalItemId) > 0) {
            db.delete(PodDBAdapter.TABLE_NAME_QUEUE, PodDBAdapter.KEY_FEEDITEM + " = ?",
                    new String[]{String.valueOf(duplicateItemId)});
        } else {
            db.execSQL("UPDATE " + PodDBAdapter.TABLE_NAME_QUEUE
                            + " SET " + PodDBAdapter.KEY_FEEDITEM + " = ?,"
                            + " " + PodDBAdapter.KEY_FEED + " = ?"
                            + " WHERE " + PodDBAdapter.KEY_FEEDITEM + " = ?",
                    new Object[]{canonicalItemId, feedId, duplicateItemId});
        }
    }

    private static void reassignFavorites(SQLiteDatabase db, long canonicalItemId, long duplicateItemId) {
        if (countReferences(db, PodDBAdapter.TABLE_NAME_FAVORITES, canonicalItemId) > 0) {
            db.delete(PodDBAdapter.TABLE_NAME_FAVORITES, PodDBAdapter.KEY_FEEDITEM + " = ?",
                    new String[]{String.valueOf(duplicateItemId)});
        } else {
            db.execSQL("UPDATE " + PodDBAdapter.TABLE_NAME_FAVORITES
                            + " SET " + PodDBAdapter.KEY_FEEDITEM + " = ? WHERE " + PodDBAdapter.KEY_FEEDITEM + " = ?",
                    new Object[]{canonicalItemId, duplicateItemId});
        }
    }

    private static int countReferences(SQLiteDatabase db, String table, long itemId) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + table
                + " WHERE " + PodDBAdapter.KEY_FEEDITEM + " = ?",
                new String[]{String.valueOf(itemId)})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }
}
