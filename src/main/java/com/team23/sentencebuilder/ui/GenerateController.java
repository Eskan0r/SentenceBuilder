package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.database.Storage;
import com.team23.sentencebuilder.generation.AnchorWordGenerator;
import com.team23.sentencebuilder.generation.BeamSearchGenerator;
import com.team23.sentencebuilder.generation.SentenceGenerator;
import com.team23.sentencebuilder.generation.WeightedRandomGenerator;
import com.team23.sentencebuilder.logic.CorpusCounts;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;

import java.io.IOException;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

/**
 * Controller of the Generate Sentence tab. Builds a sentence with the chosen
 * generator from the counts the Import tab loaded from the database, shows it,
 * and saves it through the same {@link Storage} for the Sentence History tab.
 */
public class GenerateController {
    private static final String WEIGHTED = "Weighted random";
    private static final String BEAM = "Beam search";
    private static final String ANCHOR = "Anchor word";

    @FXML
    private ComboBox<String> generatorBox;

    @FXML
    private TextField anchorField;

    @FXML
    private Label sentenceLabel;

    @FXML
    private Label statusLabel;

    private final Random random = new Random();
    private Supplier<CorpusCounts> counts;
    private Storage storage;

    @FXML
    private void initialize() {
        generatorBox.getItems().setAll(WEIGHTED, BEAM, ANCHOR);
        generatorBox.getSelectionModel().selectFirst();
        anchorField.disableProperty().bind(generatorBox.valueProperty().isNotEqualTo(ANCHOR));
    }

    /**
     * @param counts - the Import tab's current counts, read on the JavaFX thread
     * @param storage - where generated sentences are saved
     */
    void connect(Supplier<CorpusCounts> counts, Storage storage) {
        this.counts = counts;
        this.storage = storage;
    }

    @FXML
    private void onGenerateClicked() {
        // shortcut: generates on the JavaFX thread, where the Import tab changes the counts, so no copy is
        // needed; move to a Task with a copy of the counts if large corpora make the click lag
        SentenceGenerator generator = create(generatorBox.getValue(), counts.get());
        String anchor = anchorField.getText() == null || anchorField.getText().isBlank() ? null : anchorField.getText();
        List<String> words;

        try {
            words = generator.generate(anchor);
        } catch (IllegalArgumentException unknownWord) {
            statusLabel.setText(unknownWord.getMessage() + " - it is not in any imported text.");
            return;
        }

        if (words.isEmpty()) {
            statusLabel.setText("No words learned yet. Import a text file first, or wait for saved data to load.");
            return;
        }

        String sentence = display(words);
        sentenceLabel.setText(sentence);
        save(sentence, generator.getClass().getSimpleName());
    }

    private SentenceGenerator create(String choice, CorpusCounts from) {
        return switch (choice) {
            case BEAM -> new BeamSearchGenerator(from, random);
            case ANCHOR -> new AnchorWordGenerator(from, random);
            default -> new WeightedRandomGenerator(from, random);
        };
    }

    private void save(String sentence, String generatorName) {
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws IOException {
                storage.saveGeneratedSentence(sentence, generatorName);
                return null;
            }
        };

        task.setOnSucceeded(event -> statusLabel.setText(storage.databaseProblem() == null
                ? "Saved to the database."
                : "Kept on this computer until the database can be reached."));
        task.setOnFailed(event -> statusLabel.setText("Could not save the sentence: "
                + ImportController.describe(task.getException())));

        statusLabel.setText("Saving...");
        ImportController.runInBackground(task, "sentence-save");
    }

    /**
     * @param words - a generator's words in order, lower case, at least one
     * @return - the sentence as it is shown and saved: first letter capitalized, ending in a period
     */
    static String display(List<String> words) {
        String joined = String.join(" ", words);
        int first = joined.codePointAt(0);

        return new StringBuilder().appendCodePoint(Character.toUpperCase(first))
                .append(joined, Character.charCount(first), joined.length())
                .append('.')
                .toString();
    }
}
