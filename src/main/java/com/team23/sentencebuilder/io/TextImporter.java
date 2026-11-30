package com.team23.sentencebuilder.io;

import com.team23.sentencebuilder.logic.CorpusCounts;
import com.team23.sentencebuilder.logic.ImportException;
import com.team23.sentencebuilder.logic.RegexTokenizer;
import com.team23.sentencebuilder.logic.TextFileReader;
import com.team23.sentencebuilder.logic.Tokenizer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Reads a plain text file, turns it into sentences with a {@link Tokenizer},
 * and feeds those sentences into a {@link CorpusCounts} so the counts of the
 * whole session grow by whatever the file contained.
 * <p>
 * The file is read with {@link Utf8TextFileReader} (UTF-8, or Windows-1252
 * for older files) and the Project Gutenberg header and license are cut off
 * with {@link GutenbergStripper}, so only the book itself is counted. The text
 * is then walked line by line to report progress and honor a cancellation.
 * Blank lines (paragraph breaks) flush the paragraph that was accumulating,
 * which matches how the tokenizer already treats paragraphs.
 *
 * @author Ronak Chavva
 */
public class TextImporter {
    private static final double PROGRESS_STEP = 0.01;
    private static final char PARAGRAPH_SEPARATOR = '\n';

    private final Tokenizer tokenizer;
    private final TextFileReader reader = new Utf8TextFileReader();
    private final BoilerplateStripper stripper = new GutenbergStripper();

    /**
     * Creates an importer that tokenizes with the default tokenizer.
     */
    public TextImporter() {
        this(new RegexTokenizer());
    }

    /**
     * Creates an importer that tokenizes with a caller supplied tokenizer.
     *
     * @param tokenizer - splits raw text into sentences of normalized words
     */
    public TextImporter(Tokenizer tokenizer) {
        this.tokenizer = Objects.requireNonNull(tokenizer, "Tokenizer cannot be null");
    }

    /**
     * Imports a text file into the given counts. Progress fractions are based
     * on how much of the stripped text has been counted.
     *
     * @param file - the text file to read, which must exist and be readable
     * @param target - the session counts that receive every sentence of the file
     * @param progress - where to report how far along the import is; may be null
     * @param cancelled - polled often; when it returns true the import stops; may be null
     * @return - what the file contributed, so the caller can show it or store it
     * @throws ImportException - if the file is missing or cannot be read or decoded; the message is for the user
     * @throws IOException - if the text cannot be walked line by line
     * @throws CancellationException - if the cancelled check returned true partway through
     */
    public ImportResult importFile(Path file, CorpusCounts target,
                                   ProgressListener progress, BooleanSupplier cancelled)
            throws ImportException, IOException {
        Objects.requireNonNull(file, "File cannot be null");
        Objects.requireNonNull(target, "Counts cannot be null");

        ProgressListener listener = progress == null ? (fraction, message) -> {} : progress;
        BooleanSupplier cancelCheck = cancelled == null ? () -> false : cancelled;

        String text = stripper.strip(reader.read(file));
        String fileName = file.getFileName().toString();
        int wordsBefore = target.getWordCount();
        int uniqueWordsBefore = target.getTotal().size();
        int sentenceCount = 0;
        double nextReport = 0.0;
        long consumed = 0;

        StringBuilder paragraph = new StringBuilder();

        try (BufferedReader lines = new BufferedReader(new StringReader(text))) {
            String line;

            while ((line = lines.readLine()) != null) {
                if (cancelCheck.getAsBoolean()) {
                    throw new CancellationException("Import of " + fileName + " was cancelled");
                }

                if (line.isBlank()) {
                    sentenceCount += countParagraph(paragraph.toString(), target);
                    paragraph.setLength(0);
                } else {
                    if (!paragraph.isEmpty()) {
                        paragraph.append(PARAGRAPH_SEPARATOR);
                    }
                    paragraph.append(line);
                }

                consumed += line.length() + 1;
                double fraction = text.isEmpty() ? 1.0 : Math.min(1.0, (double) consumed / text.length());

                if (fraction >= nextReport) {
                    listener.onProgress(fraction,
                            String.format("Analyzing %s - %,d sentences so far", fileName, sentenceCount));
                    nextReport = fraction + PROGRESS_STEP;
                }
            }

            if (!paragraph.isEmpty()) {
                sentenceCount += countParagraph(paragraph.toString(), target);
            }
        }

        listener.onProgress(1.0,
                String.format("Analyzing %s - %,d sentences so far", fileName, sentenceCount));

        return new ImportResult(
                fileName,
                file.toAbsolutePath().toString(),
                target.getWordCount() - wordsBefore,
                sentenceCount,
                target.getTotal().size() - uniqueWordsBefore,
                Instant.now());
    }

    /**
     * Tokenizes one paragraph and counts each of its sentences. Blank
     * paragraphs count as nothing.
     *
     * @param paragraph - raw paragraph text containing no blank lines
     * @param target - the session counts that receive the sentences
     * @return - how many sentences were found in the paragraph
     */
    private int countParagraph(String paragraph, CorpusCounts target) {
        if (paragraph.isBlank()) {
            return 0;
        }

        int found = 0;

        for (List<String> sentence : tokenizer.tokenize(paragraph)) {
            target.addSentence(sentence);
            found++;
        }

        return found;
    }
}
