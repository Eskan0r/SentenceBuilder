package com.team23.sentencebuilder.io;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Specialized stripper that helps remove Gutenberg markers
 * from text to be used for downstream services such as TextImporter
 * or database upsert or etc
 *
 * @author Alen Jo
 */
public class GutenbergStripper implements BoilerplateStripper {
    private static final List<String> START_MARKERS = List.of(
        "*** START OF THE PROJECT GUTENBERG EBOOK",
        "*** START OF THIS PROJECT GUTENBERG EBOOK",
        "***START OF THE PROJECT GUTENBERG EBOOK"
    );

    private static final List<String> END_MARKERS = List.of(
        "*** END OF THE PROJECT GUTENBERG EBOOK",
        "*** END OF THIS PROJECT GUTENBERG EBOOK",
        "***END OF THE PROJECT GUTENBERG EBOOK"
    );

    // a line starting with "Transcriber's Note", "[Transcribers' Notes:" and so on
    private static final Pattern NOTE_START = Pattern.compile(
        "^[\\[_*\\s]*transcriber(?:'s|s'|’s|s’|s)?\\s+notes?(?![a-z]).*",
        Pattern.CASE_INSENSITIVE
    );

    // a note line holding nothing but the heading, e.g. "TRANSCRIBER'S NOTE:"
    private static final Pattern NOTE_HEADING_ONLY = Pattern.compile(
        "^[\\[_*\\s]*transcriber(?:'s|s'|’s|s’|s)?\\s+notes?[\\s:._*\\]-]*$",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * Strips out start and end markers of a provided text to which here it is our
     * Gutenberg markers
     *
     * @param rawText - input text from I/O
     *
     * @return - text without start and end markers if markers were present respectively,
     *           and without any transcriber's notes between them
     */
    @Override
    public String strip(String rawText) {
        Objects.requireNonNull(rawText, "required raw text for stripping to work!");

        List<String> lines = rawText.lines().toList();

        int start = indexOfMarker(lines, START_MARKERS, 0);

        if (start < 0) return rawText; // no start

        int end = indexOfMarker(lines, END_MARKERS, start + 1);
        int stop = (end < 0) ? lines.size() : end; // if no end, take everything

        return String.join("\n", withoutTranscriberNotes(lines.subList(start + 1, stop)));
    }

    /**
     * Drops transcriber's notes, which the volunteer who typed up the book adds and
     * which are not part of the book. A bracketed note runs to its closing bracket,
     * any other note to the next blank line. A heading on its own line also takes
     * the paragraph under it.
     *
     * @param lines - body lines between the markers
     *
     * @return - the body lines without transcriber's notes
     */
    private static List<String> withoutTranscriberNotes(List<String> lines) {
        List<String> kept = new ArrayList<>();
        int i = 0;

        while (i < lines.size()) {
            String line = lines.get(i);

            if (!NOTE_START.matcher(line).matches()) {
                kept.add(line);
                i++;
                continue;
            }

            if (line.strip().startsWith("[")) {
                while (i < lines.size() && !lines.get(i).contains("]")) i++;
                i++; // past the closing bracket line
                continue;
            }

            if (NOTE_HEADING_ONLY.matcher(line).matches()) {
                i++;
                while (i < lines.size() && lines.get(i).isBlank()) i++;
            }

            while (i < lines.size() && !lines.get(i).isBlank()) i++;
        }

        return kept;
    }

    /**
     * Returns the marker index from all lines within a text
     *
     * @param lines - text lines from input
     * @param markers - defined markers to detect for a text
     * @param from - where to start the search
     *
     * @return - marker index or -1 if not found
     */
    private static int indexOfMarker(List<String> lines, List<String> markers, int from) {
        for (int currentStringIdx = from; currentStringIdx < lines.size(); currentStringIdx++) {
            String normalized = lines.get(currentStringIdx).strip().toUpperCase(Locale.ROOT);

            for (String marker : markers) {
                if (normalized.startsWith(marker)) {
                    return currentStringIdx;
                }
            }
        }

        return -1;
    }
}
