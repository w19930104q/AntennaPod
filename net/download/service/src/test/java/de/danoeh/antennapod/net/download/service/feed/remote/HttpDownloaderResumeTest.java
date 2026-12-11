package de.danoeh.antennapod.net.download.service.feed.remote;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import de.danoeh.antennapod.model.download.DownloadRequest;
import de.danoeh.antennapod.model.download.DownloadError;
import de.danoeh.antennapod.model.download.DownloadResult;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.common.AntennapodHttpClient;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

import org.apache.commons.io.FileUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowStatFs;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
public class HttpDownloaderResumeTest {

    private static final int MODE_STANDARD_RANGE = 0;
    private static final int MODE_TRUNCATE_STALE_TAIL = 1;
    private static final int MODE_IGNORE_RANGE = 2;

    private File tempDirectory;
    private File cacheDirectory;
    private File destination;
    private byte[] payload;
    private int serverMode;
    private ServerSocket serverSocket;
    private Thread serverThread;
    private volatile boolean serverRunning;

    @Before
    public void setUp() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        UserPreferences.init(context);

        tempDirectory = Files.createTempDirectory("http-downloader-test").toFile();
        cacheDirectory = Files.createTempDirectory("http-cache-test").toFile();
        UserPreferences.setDataFolder(tempDirectory.getAbsolutePath());
        ShadowStatFs.registerStats(tempDirectory, 4096, 1_000_000, 1_000_000);
        AntennapodHttpClient.setCacheDirectory(cacheDirectory);
        AntennapodHttpClient.reinit();
        destination = new File(tempDirectory, "episode.mp3");

        payload = new byte[8192];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ((i * 37 + 11) & 0xff);
        }

        serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        serverRunning = true;
        serverThread = new Thread(this::runServer, "range-test-server");
        serverThread.start();
    }

    @After
    public void tearDown() throws InterruptedException, IOException {
        serverRunning = false;
        serverSocket.close();
        serverThread.join(5000);
        FileUtils.deleteQuietly(tempDirectory);
        FileUtils.deleteQuietly(cacheDirectory);
    }

    @Test
    public void resumesStandardRangeResponse() throws Exception {
        serverMode = MODE_STANDARD_RANGE;
        Files.write(destination.toPath(), Arrays.copyOf(payload, 2048));

        HttpDownloader downloader = new HttpDownloader(createRequest());
        downloader.call();

        DownloadResult result = downloader.getResult();
        assertEquals("standard result=" + result.getReason() + " detail=" + result.getReasonDetailed()
                        + " file=" + destination.length(),
                DownloadError.SUCCESS, result.getReason());
        assertArrayEquals(payload, Files.readAllBytes(destination.toPath()));
    }

    @Test
    public void truncatesStaleTailBeforeResuming() throws Exception {
        serverMode = MODE_TRUNCATE_STALE_TAIL;
        Files.write(destination.toPath(), Arrays.copyOf(payload, 3000));

        HttpDownloader downloader = new HttpDownloader(createRequest());
        downloader.call();

        DownloadResult result = downloader.getResult();
        assertEquals("stale result=" + result.getReason() + " detail=" + result.getReasonDetailed()
                        + " file=" + destination.length(),
                DownloadError.SUCCESS, result.getReason());
        assertArrayEquals(payload, Files.readAllBytes(destination.toPath()));
    }

    @Test
    public void restartsWhenServerIgnoresRange() throws Exception {
        serverMode = MODE_IGNORE_RANGE;
        Files.write(destination.toPath(), new byte[4096]);

        HttpDownloader downloader = new HttpDownloader(createRequest());
        downloader.call();

        DownloadResult result = downloader.getResult();
        assertEquals("ignore result=" + result.getReason() + " detail=" + result.getReasonDetailed()
                        + " file=" + destination.length(),
                DownloadError.SUCCESS, result.getReason());
        assertArrayEquals(payload, Files.readAllBytes(destination.toPath()));
    }

    private DownloadRequest createRequest() {
        return new DownloadRequest(destination.getAbsolutePath(), serverUrl(), "Episode", 1L,
                FeedMedia.FEEDFILETYPE_FEEDMEDIA, null, null, null, false);
    }

    private String serverUrl() {
        return "http://127.0.0.1:" + serverSocket.getLocalPort() + "/episode";
    }

    private void runServer() {
        while (serverRunning) {
            try (Socket socket = serverSocket.accept()) {
                handleConnection(socket);
            } catch (IOException e) {
                if (serverRunning) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    private void handleConnection(Socket socket) throws IOException {
        socket.setSoTimeout(5000);
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
        String requestLine = reader.readLine();
        if (requestLine == null) {
            return;
        }

        String rangeHeader = null;
        String headerLine;
        while ((headerLine = reader.readLine()) != null && !headerLine.isEmpty()) {
            int colon = headerLine.indexOf(':');
            if (colon > 0 && headerLine.substring(0, colon).equalsIgnoreCase("Range")) {
                rangeHeader = headerLine.substring(colon + 1).trim();
            }
        }

        long start = 0;
        int responseCode = 200;
        String contentRange = null;
        byte[] responseBody = payload;

        if (serverMode != MODE_IGNORE_RANGE && rangeHeader != null) {
            long requestedStart = parseRangeStart(rangeHeader);
            start = serverMode == MODE_TRUNCATE_STALE_TAIL ? 2048 : requestedStart;
            responseCode = 206;
            contentRange = "bytes " + start + "-" + (payload.length - 1) + "/" + payload.length;
            responseBody = Arrays.copyOfRange(payload, (int) start, payload.length);
        }

        StringBuilder responseHeaders = new StringBuilder();
        responseHeaders.append(responseCode == 206
                ? "HTTP/1.1 206 Partial Content\r\n"
                : "HTTP/1.1 200 OK\r\n");
        appendHeader(responseHeaders, "Content-Type", "audio/mpeg");
        if (contentRange != null) {
            appendHeader(responseHeaders, "Content-Range", contentRange);
        }
        appendHeader(responseHeaders, "Content-Length", String.valueOf(responseBody.length));
        appendHeader(responseHeaders, "Connection", "close");
        responseHeaders.append("\r\n");

        OutputStream outputStream = socket.getOutputStream();
        outputStream.write(responseHeaders.toString().getBytes(StandardCharsets.US_ASCII));
        outputStream.write(responseBody);
        outputStream.flush();
    }

    private void appendHeader(StringBuilder responseHeaders, String name, String value) {
        responseHeaders.append(name).append(": ").append(value).append("\r\n");
    }

    private long parseRangeStart(String rangeHeader) {
        String value = rangeHeader.substring("bytes=".length());
        int separator = value.indexOf('-');
        return Long.parseLong(value.substring(0, separator));
    }
}
