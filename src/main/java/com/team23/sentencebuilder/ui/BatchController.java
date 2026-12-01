package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.database.Storage;
import com.team23.sentencebuilder.generation.GeneratorChoice;
import com.team23.sentencebuilder.generation.SentenceGenerator;
import com.team23.sentencebuilder.logic.CorpusCounts;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory.IntegerSpinnerValueFactory;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Controller of the Batch Generate tab. Builds many sentences at once with the
 * chosen generator, number of sentences, and min/max words per sentence, off
 * the JavaFX thread, and optionally saves each to the Sentence History.
 */
public class BatchController {
    static final int MAX_SENTENCES = 500;
    static final int MAX_WORDS = 50;

    /** Tries per wanted sentence before giving up on finding more distinct ones. */
    private static final int ATTEMPTS_PER_SENTENCE = 20;

    /** One row of the results table. */
    record Row(int number, String sentence, int words) {
    }

    /** What a finished batch produced, for the status line. */
    record Outcome(int made, int wanted, int saved, boolean keptLocally) {
    }

    @FXML
    private ComboBox<GeneratorChoice> generatorBox;

    @FXML
    private TextField anchorField;

    @FXML
    private Spinner<Integer> countSpinner;

    @FXML
    private Spinner<Integer> minWordsSpinner;

    @FXML
    private Spinner<Integer> maxWordsSpinner;

    @FXML
    private CheckBox distinctBox;

    @FXML
    private CheckBox saveBox;

    @FXML
    private Button generateButton;

    @FXML
    private Button stopButton;

    @FXML
    private ProgressBar progressBar;

    @FXML
    private Label statusLabel;

    @FXML
    private TableView<Row> resultsTable;

    @FXML
    private TableColumn<Row, Integer> numberColumn;

    @FXML
    private TableColumn<Row, String> sentenceColumn;

    @FXML
    private TableColumn<Row, Integer> wordsColumn;

    private final Random random = new Random();
    private Supplier<CorpusCounts> counts;
    private Storage storage;
    private Task<Outcome> running;

    @FXML
    private void initialize() {
        generatorBox.getItems().setAll(GeneratorChoice.values());
        generatorBox.getSelectionModel().selectFirst();
        anchorField.disableProperty().bind(generatorBox.valueProperty().isNotEqualTo(GeneratorChoice.ANCHOR));

        countSpinner.setValueFactory(new IntegerSpinnerValueFactory(1, MAX_SENTENCES, 10));
        minWordsSpinner.setValueFactory(new IntegerSpinnerValueFactory(1, MAX_WORDS, 5));
        maxWordsSpinner.setValueFactory(new IntegerSpinnerValueFactory(1, MAX_WORDS, 15));
        for (Spinner<Integer> spinner : List.of(countSpinner, minWordsSpinner, maxWordsSpinner)) {
            spinner.setEditable(true);
        }

        // keep min <= max: moving one past the other drags the other along
        minWordsSpinner.valueProperty().addListener((obs, old, min) -> {
            if (min > maxWordsSpinner.getValue()) {
                maxWordsSpinner.getValueFactory().setValue(min);
            }
        });
        maxWordsSpinner.valueProperty().addListener((obs, old, max) -> {
            if (max < minWordsSpinner.getValue()) {
                minWordsSpinner.getValueFactory().setValue(max);
            }
        });

        resultsTable.setPlaceholder(new Label("Choose the settings and click Generate."));
        numberColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().number()));
        sentenceColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().sentence()));
        wordsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().words()));

        stopButton.setDisable(true);
        progressBar.setVisible(false);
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
        if (running != null) {
            return;
        }

        // the Import tab changes the counts on the JavaFX thread, so the batch works on its own copy
        CorpusCounts snapshot = new CorpusCounts();
        snapshot.merge(counts.get());

        GeneratorChoice choice = generatorBox.getValue();
        SentenceGenerator generator = choice.create(snapshot, random,
                minWordsSpinner.getValue(), maxWordsSpinner.getValue());
        String anchor = choice == GeneratorChoice.ANCHOR ? GenerateController.anchor(anchorField) : null;
        int wanted = countSpinner.getValue();
        boolean distinct = distinctBox.isSelected();
        boolean save = saveBox.isSelected();

        ObservableList<Row> rows = resultsTable.getItems();
        rows.clear();

        Task<Outcome> task = new Task<>() {
            @Override
            protected Outcome call() throws Exception {
                updateMessage(String.format("Generating %d sentences...", wanted));
                List<String> sentences = generateBatch(generator, anchor, wanted, distinct, this::isCancelled);
                int saved = 0;
                boolean keptLocally = false;

                for (int i = 0; i < sentences.size() && !isCancelled(); i++) {
                    Row row = new Row(i + 1, sentences.get(i), sentences.get(i).split(" ").length);
                    Platform.runLater(() -> rows.add(row));

                    if (save) {
                        updateMessage(String.format("Saving %d of %d...", i + 1, sentences.size()));
                        storage.saveGeneratedSentence(sentences.get(i), generator.getClass().getSimpleName());
                        saved++;
                        keptLocally |= storage.databaseProblem() != null;
                    }
                    updateProgress(i + 1, sentences.size());
                }
                return new Outcome(sentences.size(), wanted, saved, keptLocally);
            }
        };

        task.setOnSucceeded(event -> finish(describe(task.getValue())));
        task.setOnCancelled(event -> finish("Stopped. " + rows.size() + " sentences shown."));
        task.setOnFailed(event -> {
            Throwable cause = task.getException();
            finish(cause instanceof IllegalArgumentException unknownWord
                    ? unknownWord.getMessage() + " - it is not in any imported text."
                    : "Batch failed: " + ImportController.describe(cause));
        });

        running = task;
        generateButton.setDisable(true);
        stopButton.setDisable(false);
        progressBar.setVisible(true);
        progressBar.progressProperty().bind(task.progressProperty());
        statusLabel.textProperty().bind(task.messageProperty());
        ImportController.runInBackground(task, "batch-generate");
    }

    @FXML
    private void onStopClicked() {
        if (running != null) {
            running.cancel();
        }
    }

    private void finish(String status) {
        statusLabel.textProperty().unbind();
        progressBar.progressProperty().unbind();
        statusLabel.setText(status);
        progressBar.setVisible(false);
        generateButton.setDisable(false);
        stopButton.setDisable(true);
        running = null;
    }

    static String describe(Outcome outcome) {
        if (outcome.made() == 0) {
            return "No words learned yet. Import a text file first, or wait for saved data to load.";
        }

        StringBuilder status = new StringBuilder(String.format("Generated %d sentences", outcome.made()));
        if (outcome.made() < outcome.wanted()) {
            status.append(String.format(" (only %d different ones could be found)", outcome.made()));
        }
        if (outcome.saved() > 0) {
            status.append(outcome.keptLocally()
                    ? ". Kept on this computer until the database can be reached."
                    : ". Saved to the database.");
        } else {
            status.append('.');
        }
        return status.toString();
    }

    /**
     * Generates up to the wanted number of sentences, in display form.
     *
     * @param distinct - skip a sentence already in the batch; stops early when
     *                   no new one turns up after many tries
     * @param cancelled - checked between sentences
     * @return - the sentences, fewer than wanted if distinct ones ran out or the
     *           batch was cancelled; empty if nothing has been learned yet
     * @throws IllegalArgumentException - if the anchor word is not in the counts
     */
    static List<String> generateBatch(SentenceGenerator generator, String anchor, int wanted, boolean distinct,
                                      Supplier<Boolean> cancelled) {
        List<String> sentences = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int attemptsLeft = wanted * ATTEMPTS_PER_SENTENCE;

        while (sentences.size() < wanted && attemptsLeft-- > 0 && !cancelled.get()) {
            List<String> words = generator.generate(anchor);
            if (words.isEmpty()) {
                break;
            }

            String sentence = GenerateController.display(words);
            if (!distinct || seen.add(sentence)) {
                sentences.add(sentence);
            }
        }
        return sentences;
    }
}
