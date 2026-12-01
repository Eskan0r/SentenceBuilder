package com.team23.sentencebuilder.ui;

import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/** Word frequencies, sentence-boundary reports, and observed word neighbors. */
public class ReportsController {
    enum View {
        ALL("All words"), STARTERS("Sentence starters"), ENDERS("Sentence enders"),
        NEVER_START("Never start a sentence");
        private final String label;
        View(String label) { this.label = label; }
        @Override public String toString() { return label; }
        boolean includes(WordRow row) {
            return switch (this) {
                case ALL -> true;
                case STARTERS -> row.starts() > 0;
                case ENDERS -> row.ends() > 0;
                case NEVER_START -> row.starts() == 0;
            };
        }
    }

    @FXML private Label totalLabel;
    @FXML private Label uniqueLabel;
    @FXML private Label sentencesLabel;
    @FXML private Label pairsLabel;
    @FXML private Label statusLabel;
    @FXML private Label selectionLabel;
    @FXML private Label selectionCounts;
    @FXML private TextField filterField;
    @FXML private ComboBox<View> viewBox;
    @FXML private Button refreshButton;
    @FXML private Button exportButton;
    @FXML private TableView<WordRow> wordsTable;
    @FXML private TableColumn<WordRow, String> wordColumn;
    @FXML private TableColumn<WordRow, Integer> countColumn;
    @FXML private TableColumn<WordRow, Integer> startsColumn;
    @FXML private TableColumn<WordRow, Integer> endsColumn;
    @FXML private TableView<CorpusReport.Neighbor> nextTable;
    @FXML private TableColumn<CorpusReport.Neighbor, String> nextWordColumn;
    @FXML private TableColumn<CorpusReport.Neighbor, Integer> nextCountColumn;
    @FXML private TableView<CorpusReport.Neighbor> previousTable;
    @FXML private TableColumn<CorpusReport.Neighbor, String> previousWordColumn;
    @FXML private TableColumn<CorpusReport.Neighbor, Integer> previousCountColumn;

    private final ObservableList<WordRow> source = FXCollections.observableArrayList();
    private final FilteredList<WordRow> filtered = new FilteredList<>(source);
    private final SortedList<WordRow> sorted = new SortedList<>(filtered);
    private ImportController corpus;
    private CorpusReport report;
    private boolean exporting;

    @FXML
    private void initialize() {
        wordColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().word()));
        countColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().count()));
        startsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().starts()));
        endsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().ends()));
        wordsTable.setItems(sorted);
        wordsTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        sorted.comparatorProperty().bind(wordsTable.comparatorProperty());
        countColumn.setSortType(TableColumn.SortType.DESCENDING);
        wordsTable.getSortOrder().setAll(List.of(countColumn));
        wordsTable.setPlaceholder(new Label("Import a text file to explore its words here."));
        configureNeighbors(nextTable, nextWordColumn, nextCountColumn);
        configureNeighbors(previousTable, previousWordColumn, previousCountColumn);
        viewBox.getItems().setAll(View.values());
        viewBox.getSelectionModel().selectFirst();
        viewBox.valueProperty().addListener((obs, old, view) -> {
            TableColumn<WordRow, Integer> column = view == View.STARTERS ? startsColumn
                    : view == View.ENDERS ? endsColumn : countColumn;
            column.setSortType(TableColumn.SortType.DESCENDING);
            wordsTable.getSortOrder().setAll(List.of(column));
            filter();
        });
        filterField.textProperty().addListener((obs, old, text) -> filter());
        wordsTable.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> showWord(row));
    }

    private void configureNeighbors(TableView<CorpusReport.Neighbor> table,
                                    TableColumn<CorpusReport.Neighbor, String> word,
                                    TableColumn<CorpusReport.Neighbor, Integer> count) {
        word.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().word()));
        count.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().count()));
        table.setPlaceholder(new Label("No observed word pairs."));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    void connect(ImportController corpus, ReadOnlyBooleanProperty selected) {
        this.corpus = corpus;
        refreshButton.disableProperty().bind(corpus.readyProperty().not());
        selected.addListener((obs, old, active) -> {
            if (active && corpus.readyProperty().get()) { refresh(); }
        });
        corpus.readyProperty().addListener((obs, old, ready) -> {
            if (ready && selected.get()) { refresh(); }
            exportButton.setDisable(!ready || exporting || filtered.isEmpty());
        });
        if (corpus.readyProperty().get()) { refresh(); }
    }

    @FXML
    private void refresh() {
        if (!corpus.readyProperty().get()) { return; }
        String selected = wordsTable.getSelectionModel().getSelectedItem() == null ? null
                : wordsTable.getSelectionModel().getSelectedItem().word();
        report = CorpusReport.from(corpus.counts());
        totalLabel.setText(String.format("%,d", report.words()));
        uniqueLabel.setText(String.format("%,d", report.rows().size()));
        sentencesLabel.setText(String.format("%,d", report.sentences()));
        pairsLabel.setText(String.format("%,d", report.pairs()));
        source.setAll(report.rows());
        filter();
        WordRow selection = sorted.stream().filter(row -> row.word().equals(selected)).findFirst()
                .orElse(sorted.isEmpty() ? null : sorted.getFirst());
        wordsTable.getSelectionModel().select(selection);
        showWord(selection);
    }

    private void filter() {
        String query = filterField.getText().strip().toLowerCase(Locale.ROOT);
        filtered.setPredicate(row -> viewBox.getValue().includes(row) && row.word().contains(query));
        wordsTable.setPlaceholder(new Label(report == null || report.rows().isEmpty()
                ? "Import a text file to explore its words here." : "No words match this report and search."));
        exportButton.setDisable(exporting || corpus == null || !corpus.readyProperty().get() || filtered.isEmpty());
        statusLabel.setText(String.format("%,d of %,d words shown. Reports use the corpus loaded in this window.",
                filtered.size(), report == null ? 0 : report.rows().size()));
    }

    private void showWord(WordRow row) {
        selectionLabel.setText(row == null ? "Select a word" : row.word());
        selectionCounts.setText(row == null ? "Explore the words that come before and after it."
                : String.format("%,d occurrences / %,d sentence starts / %,d sentence ends",
                        row.count(), row.starts(), row.ends()));
        nextTable.getItems().setAll(row == null ? List.of() : report.neighbors(row.word(), false));
        previousTable.getItems().setAll(row == null ? List.of() : report.neighbors(row.word(), true));
    }

    @FXML
    private void exportCsv() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export word report");
        chooser.setInitialFileName("word-report.csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        File file = chooser.showSaveDialog(wordsTable.getScene().getWindow());
        if (file == null) { return; }
        List<WordRow> rows = List.copyOf(sorted);
        Task<Void> task = new Task<>() {
            @Override protected Void call() throws Exception {
                Files.writeString(file.toPath(), CorpusReport.csv(rows), StandardCharsets.UTF_8);
                return null;
            }
        };
        exporting = true;
        exportButton.setDisable(true);
        task.setOnSucceeded(event -> {
            exporting = false;
            filter();
            statusLabel.setText("Exported " + rows.size() + " words to " + file.getName() + ".");
        });
        task.setOnFailed(event -> {
            exporting = false;
            filter();
            statusLabel.setText("Could not export: " + ImportController.describe(task.getException()));
        });
        statusLabel.setText("Exporting report...");
        ImportController.runInBackground(task, "report-export");
    }
}
