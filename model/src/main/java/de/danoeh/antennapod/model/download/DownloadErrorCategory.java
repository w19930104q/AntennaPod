package de.danoeh.antennapod.model.download;

/** Coarse classification of download errors for user-facing grouping. */
public enum DownloadErrorCategory {
    NETWORK,
    SERVER,
    STORAGE,
    OTHER
}
