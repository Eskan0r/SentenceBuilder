package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.database.CorpusRepository.FollowCount;
import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.logic.CorpusCounts;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Saves that could not reach the database, kept in a folder on this computer
 * as one file each until they can be uploaded. They only ever add to what the
 * database holds, so the order they are read back in does not matter.
 */
class PendingSaves {
    private static final String KEPT = ".save";
    private static final String UNFINISHED = ".tmp";
    private static final String SET_ASIDE = ".bad";

    /**
     * One save that is waiting: an imported file with its counts, counts on
     * their own, or a generated sentence.
     *
     * @param path - the file that holds it
     * @param file - the imported file, or null when the counts are not from a file
     * @param counts - the counts to add; empty for a generated sentence
     * @param sentence - the generated sentence, or null when this is a save of counts
     */
    record Pending(Path path, ImportResult file, CorpusCounts counts, GeneratedSentence sentence) {
    }

    private final Path folder;

    PendingSaves(Path folder) {
        this.folder = folder;
    }

    /**
     * Keeps one save. See {@link Pending} for which arguments may be null.
     *
     * @throws IOException - if the folder cannot be written to
     */
    void add(ImportResult file, CorpusCounts counts, GeneratedSentence sentence) throws IOException {
        Files.createDirectories(folder);
        Path unfinished = Files.createTempFile(folder, "save", UNFINISHED);

        try {
            write(unfinished, file, counts, sentence);
            // renamed only once it is complete, so a crash never leaves half a save to be uploaded
            Files.move(unfinished, folder.resolve(UUID.randomUUID() + KEPT), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException failure) {
            Files.deleteIfExists(unfinished);
            throw failure;
        }
    }

    /**
     * @return - every save that is waiting, in no particular order. A file
     *           that cannot be read is set aside, so that one damaged save
     *           neither hides the others nor stops the app from starting.
     * @throws IOException - if the folder cannot be read
     */
    List<Pending> all() throws IOException {
        List<Pending> saves = new ArrayList<>();

        if (!Files.isDirectory(folder)) {
            return saves;
        }
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(folder, "*" + KEPT)) {
            for (Path path : paths) {
                try {
                    saves.add(read(path));
                } catch (IOException unreadable) {
                    setAside(path);
                }
            }
        }
        return saves;
    }

    /**
     * @param save - a save that reached the database and no longer has to wait
     * @throws IOException - if its file cannot be deleted
     */
    void remove(Pending save) throws IOException {
        Files.deleteIfExists(save.path());
    }

    /**
     * Takes a save out of the queue without deleting it: its file is kept
     * under another name for a person to look at.
     *
     * @param save - a save the database will never take as it is
     * @throws IOException - if its file cannot be renamed
     */
    void setAside(Pending save) throws IOException {
        setAside(save.path());
    }

    /**
     * @return - how many files in the folder were set aside, by this run or an earlier one
     * @throws IOException - if the folder cannot be read
     */
    int countSetAside() throws IOException {
        if (!Files.isDirectory(folder)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(folder)) {
            return (int) files.filter(path -> path.toString().endsWith(SET_ASIDE)).count();
        }
    }

    private static void setAside(Path path) throws IOException {
        Files.move(path, path.resolveSibling(path.getFileName() + SET_ASIDE), StandardCopyOption.REPLACE_EXISTING);
    }

    private static void write(Path target, ImportResult file, CorpusCounts counts, GeneratedSentence sentence)
            throws IOException {
        try (FileOutputStream disk = new FileOutputStream(target.toFile());
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(disk))) {
            out.writeBoolean(file != null);
            if (file != null) {
                out.writeUTF(file.fileName());
                out.writeUTF(file.location());
                out.writeInt(file.wordCount());
                out.writeInt(file.sentenceCount());
                out.writeInt(file.newWords());
                out.writeLong(file.importedAt().toEpochMilli());
            }

            out.writeBoolean(sentence != null);
            if (sentence != null) {
                out.writeUTF(sentence.sentence());
                out.writeUTF(sentence.generator());
                out.writeLong(sentence.generatedAt().toEpochMilli());
            }

            List<FollowCount> steps = CorpusRepository.steps(counts);
            out.writeInt(steps.size());
            for (FollowCount step : steps) {
                out.writeUTF(step.word());
                out.writeUTF(step.next());
                out.writeInt(step.seen());
            }
            out.flush();
            // on the disk before the rename, or a power cut could leave a file that is named complete but is empty
            disk.getFD().sync();
        }
    }

    private static Pending read(Path path) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            ImportResult file = in.readBoolean()
                    ? new ImportResult(in.readUTF(), in.readUTF(), in.readInt(), in.readInt(), in.readInt(),
                            Instant.ofEpochMilli(in.readLong()))
                    : null;
            GeneratedSentence sentence = in.readBoolean()
                    ? new GeneratedSentence(in.readUTF(), in.readUTF(), Instant.ofEpochMilli(in.readLong()))
                    : null;

            CorpusCounts counts = new CorpusCounts();
            for (int steps = in.readInt(); steps > 0; steps--) {
                counts.addTransition(in.readUTF(), in.readUTF(), in.readInt());
            }
            return new Pending(path, file, counts, sentence);
        }
    }
}
