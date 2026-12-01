package com.dsports.catalog.media;

/** A photo was refused; the message is written for the person who uploaded it (plain language, nothing technical). */
public class MediaRejectedException extends RuntimeException {

    public MediaRejectedException(String message) {
        super(message);
    }
}
