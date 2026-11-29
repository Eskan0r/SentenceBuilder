package com.team23.sentencebuilder.database;

import java.time.Instant;

/**
 * One sentence the program generated, as kept for the Sentence History tab.
 *
 * @param sentence - the sentence as it was shown to the user
 * @param generator - name of the generator that built it
 * @param generatedAt - when it was saved
 */
public record GeneratedSentence(String sentence, String generator, Instant generatedAt) {
}
