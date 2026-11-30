package com.team23.sentencebuilder.database;

import java.util.List;

public class SQLTables {

    public static final int MAX_WORD_LENGTH = 100;

    // utf8mb4_bin: MySQL's default collation ignores accents, which would make "fiance" and "fiancé" one key
    private static final String WORD =
            "VARCHAR(" + MAX_WORD_LENGTH + ") CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL";

    // one statement each, so the connection does not need allowMultiQueries; every time_stamp is UTC
    public static final List<String> DDL = List.of(
        """
        CREATE TABLE IF NOT EXISTS words (
            word                         %s,
            count                        INT NOT NULL DEFAULT 0,
            occurrence_start_of_sentence INT NOT NULL DEFAULT 0,
            occurrence_end_of_sentence   INT NOT NULL DEFAULT 0,
            PRIMARY KEY (word)
        )
        """.formatted(WORD),
        """
        CREATE TABLE IF NOT EXISTS follow (
            word                         %1$s,
            following_word               %1$s,
            occurrence_of_following_word INT NOT NULL DEFAULT 0,
            PRIMARY KEY (word, following_word)
        )
        """.formatted(WORD),
        """
        CREATE TABLE IF NOT EXISTS file (
            file_name        VARCHAR(255) NOT NULL,
            total_word_count INT NOT NULL DEFAULT 0,
            sentence_count   INT NOT NULL DEFAULT 0,
            new_word_count   INT NOT NULL DEFAULT 0,
            time_stamp       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (file_name)
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS generated_sentence (
            id         INT NOT NULL AUTO_INCREMENT,
            sentence   TEXT NOT NULL,
            generator  VARCHAR(100) NOT NULL,
            time_stamp DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (id)
        )
        """);
}
