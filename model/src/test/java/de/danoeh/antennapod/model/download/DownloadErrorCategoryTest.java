package de.danoeh.antennapod.model.download;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DownloadErrorCategoryTest {

    @Test
    public void networkErrors() {
        assertEquals(DownloadErrorCategory.NETWORK, DownloadError.ERROR_CONNECTION_ERROR.getCategory());
        assertEquals(DownloadErrorCategory.NETWORK, DownloadError.ERROR_UNKNOWN_HOST.getCategory());
        assertEquals(DownloadErrorCategory.NETWORK, DownloadError.ERROR_CERTIFICATE.getCategory());
    }

    @Test
    public void serverErrors() {
        assertEquals(DownloadErrorCategory.SERVER, DownloadError.ERROR_HTTP_DATA_ERROR.getCategory());
        assertEquals(DownloadErrorCategory.SERVER, DownloadError.ERROR_FORBIDDEN.getCategory());
        assertEquals(DownloadErrorCategory.SERVER, DownloadError.ERROR_NOT_FOUND.getCategory());
        assertEquals(DownloadErrorCategory.SERVER, DownloadError.ERROR_UNAUTHORIZED.getCategory());
    }

    @Test
    public void storageErrors() {
        assertEquals(DownloadErrorCategory.STORAGE, DownloadError.ERROR_NOT_ENOUGH_SPACE.getCategory());
        assertEquals(DownloadErrorCategory.STORAGE, DownloadError.ERROR_IO_ERROR.getCategory());
        assertEquals(DownloadErrorCategory.STORAGE, DownloadError.ERROR_DEVICE_NOT_FOUND.getCategory());
    }

    @Test
    public void otherErrors() {
        assertEquals(DownloadErrorCategory.OTHER, DownloadError.SUCCESS.getCategory());
        assertEquals(DownloadErrorCategory.OTHER, DownloadError.ERROR_PARSER_EXCEPTION.getCategory());
        assertEquals(DownloadErrorCategory.OTHER, DownloadError.ERROR_DOWNLOAD_CANCELLED.getCategory());
    }
}
