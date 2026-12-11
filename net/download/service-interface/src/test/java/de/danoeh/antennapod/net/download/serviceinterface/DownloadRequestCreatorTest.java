package de.danoeh.antennapod.net.download.serviceinterface;

import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.util.Date;

import de.danoeh.antennapod.model.download.DownloadRequest;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

@RunWith(RobolectricTestRunner.class)
public class DownloadRequestCreatorTest {

    @Before
    public void setUp() {
        UserPreferences.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
    }

    private FeedMedia createMedia() {
        Feed feed = new Feed("http://example.com/feed", null, "Test Feed");
        FeedItem item = new FeedItem(0, "Episode title", "id", "http://example.com/episode.mp3",
                new Date(), FeedItem.UNPLAYED, feed);
        FeedMedia media = new FeedMedia(item, "http://example.com/episode.mp3", 1000, "audio/mpeg");
        media.setId(1);
        return media;
    }

    @Test
    public void sameTaskAlwaysMapsToSameFile() throws Exception {
        FeedMedia media = createMedia();
        DownloadRequest first = DownloadRequestCreator.create(media).build();
        File leftover = new File(first.getDestination());
        leftover.getParentFile().mkdirs();
        leftover.createNewFile();

        // Database lost track of the file, e.g. after a failed download attempt
        media.setLocalFileUrl(null);
        DownloadRequest second = DownloadRequestCreator.create(media).build();

        assertEquals(first.getDestination(), second.getDestination());
        assertFalse("Leftover of earlier attempt should be cleaned up", leftover.exists());
    }

    @Test
    public void resumesIntoPartiallyDownloadedFile() throws Exception {
        FeedMedia media = createMedia();
        DownloadRequest first = DownloadRequestCreator.create(media).build();
        File partial = new File(first.getDestination());
        partial.getParentFile().mkdirs();
        partial.createNewFile();
        media.setLocalFileUrl(partial.getAbsolutePath());

        DownloadRequest second = DownloadRequestCreator.create(media).build();

        assertEquals(partial.getAbsolutePath(), second.getDestination());
    }
}
