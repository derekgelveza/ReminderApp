package com.derekgelvez.user.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.ArrayList;
import java.util.List;

/** Stores videos as videoId␟title␟channel records separated by U+001E. Invalid IDs are dropped on read. */
@Converter
public class VideoListConverter implements AttributeConverter<List<VideoLink>, String> {
    private static final String RECORD = "\u001E";
    private static final String FIELD = "\u001F";

    @Override
    public String convertToDatabaseColumn(List<VideoLink> videos) {
        if (videos == null || videos.isEmpty()) {
            return "";
        }
        List<String> records = new ArrayList<>();
        for (VideoLink v : videos) {
            if (v.valid()) {
                records.add(v.videoId() + FIELD + clean(v.title()) + FIELD + clean(v.channel()));
            }
        }
        return String.join(RECORD, records);
    }

    @Override
    public List<VideoLink> convertToEntityAttribute(String value) {
        List<VideoLink> out = new ArrayList<>();
        if (value == null || value.isEmpty()) {
            return out;
        }
        for (String record : value.split(RECORD)) {
            String[] f = record.split(FIELD, -1);
            if (f.length == 3) {
                VideoLink v = new VideoLink(f[0], f[1], f[2]);
                if (v.valid()) {
                    out.add(v);
                }
            }
        }
        return out;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace(RECORD, "").replace(FIELD, "");
    }
}
