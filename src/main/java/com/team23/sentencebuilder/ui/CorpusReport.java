package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.logic.CorpusCounts;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Read-only report of the corpus currently loaded in the application. */
record CorpusReport(long words, long sentences, long pairs, List<WordRow> rows,
                    Map<String, Map<String, Integer>> follows) {
    static CorpusReport from(CorpusCounts counts) {
        Map<String, Integer> starts = counts.getStarts();
        Map<String, Integer> ends = counts.getEnds();
        Map<String, Map<String, Integer>> follows = counts.getFollows();
        List<WordRow> rows = counts.getTotal().entrySet().stream()
                .map(entry -> new WordRow(entry.getKey(), entry.getValue(),
                        starts.getOrDefault(entry.getKey(), 0), ends.getOrDefault(entry.getKey(), 0)))
                .sorted(Comparator.comparingInt(WordRow::count).reversed().thenComparing(WordRow::word))
                .toList();
        return new CorpusReport(counts.getWordCount(), ends.values().stream().mapToLong(Integer::longValue).sum(),
                follows.values().stream().mapToLong(Map::size).sum(), rows, follows);
    }

    record Neighbor(String word, int count) { }

    List<Neighbor> neighbors(String word, boolean previous) {
        Map<String, Integer> matches = previous ? follows.entrySet().stream()
                .filter(entry -> entry.getValue().containsKey(word))
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().get(word)))
                : follows.getOrDefault(word, Map.of());
        return matches.entrySet().stream().map(entry -> new Neighbor(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingInt(Neighbor::count).reversed().thenComparing(Neighbor::word)).toList();
    }

    static String csv(List<WordRow> rows) {
        StringBuilder csv = new StringBuilder("Word,Occurrences,Sentence starts,Sentence ends\r\n");
        for (WordRow row : rows) {
            csv.append('"').append(row.word().replace("\"", "\"\"")).append("\",")
                    .append(row.count()).append(',').append(row.starts()).append(',').append(row.ends())
                    .append("\r\n");
        }
        return csv.toString();
    }
}
