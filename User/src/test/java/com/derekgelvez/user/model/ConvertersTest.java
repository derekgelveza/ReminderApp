package com.derekgelvez.user.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConvertersTest {
    @Test
    void stringListRoundTrips() {
        StringListConverter c = new StringListConverter();
        assertEquals(List.of("a", "b c"), c.convertToEntityAttribute(c.convertToDatabaseColumn(List.of("a", "b c"))));
        assertEquals(List.of(), c.convertToEntityAttribute(""));
    }

    @Test
    void invalidVideoIdsAreDropped() {
        VideoListConverter c = new VideoListConverter();
        List<VideoLink> out = c.convertToEntityAttribute(c.convertToDatabaseColumn(
                List.of(new VideoLink("dQw4w9WgXcQ", "T", "C"), new VideoLink("bad id!", "x", "y"))));
        assertEquals(1, out.size());
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", out.get(0).url());
    }
}
