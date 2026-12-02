package com.derekgelvez.user.model;

/**
 * A tutorial video. Only the YouTube video ID is stored; the URL is always rebuilt in
 * code from a validated ID, so a stored or model-supplied value can never become an
 * arbitrary link in the app.
 */
public record VideoLink(String videoId, String title, String channel) {
    public static final java.util.regex.Pattern VIDEO_ID = java.util.regex.Pattern.compile("^[A-Za-z0-9_-]{11}$");

    public String url() {
        return "https://www.youtube.com/watch?v=" + videoId;
    }

    public boolean valid() {
        return videoId != null && VIDEO_ID.matcher(videoId).matches();
    }
}
