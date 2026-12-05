# Cole's Sentence Builder

**CS 4485 Senior Design, Team 23, UT Dallas, Fall 2026**
Faculty sponsor: Prof. John Cole

Daniel Nguyen, Arnas Zagorskas, Alen Jo, Ronak Chavva, Riyan Maknojia

---

## Overview

Sentence Builder is a Java desktop application that learns from imported text and
uses what it learned to generate and autocomplete sentences. It counts which words
follow which (a Markov-chain model) and generates text from those counts. Per the
project requirements, no NLP libraries are used.

| Feature | What it does |
|---|---|
| **Text import** | Reads a plain-text file, strips Project Gutenberg front and back matter, tokenizes it, and counts word pairs |
| **Sentence generation** | Builds a new sentence from the word counts using one of three algorithms (below) |
| **Batch generation** | Generates up to 500 sentences at once with a chosen algorithm and a minimum and maximum length |
| **Autocomplete** | Suggests the next word from what the user has typed so far |
| **Sentence history** | Saves generated sentences to the database for later review |
| **Database storage** | Stores imported counts and history in MySQL; if the database can't be reached, data is kept locally and uploaded at the next start |

### Generation algorithms

| Algorithm | How it works |
|---|---|
| **Weighted random** | Picks each next word in proportion to how often it followed the current word, so common pairs appear often but sentences still vary |
| **Anchor word** | Starts from a word the user chooses and grows the sentence outward in both directions |
| **Beam search** | Keeps the five most likely partial sentences at each step and returns the best one, scored by average probability per word so it doesn't favor short sentences |

Greedy selection (always taking the most common next word) was considered and
rejected because it produces the same sentence every time and gets stuck in loops.

## Repository layout

```
SentenceBuilder/
├── pom.xml / mvnw                     Maven build (use the wrapper)
└── src/
    ├── main/java/com/team23/sentencebuilder/
    │   ├── logic/        Tokenizer, n-gram windowing, word counts, file reader
    │   ├── generation/   Transition table and the three sentence generators
    │   ├── database/     MySQL storage and offline fallback
    │   └── ui/           JavaFX controllers (Generate, Batch Generate, History, ...)
    ├── main/resources/   FXML layouts
    └── test/java/        JUnit tests
```

## Running the project

**Requirements:** JDK 21 or newer, a local MySQL 8 server, and IntelliJ IDEA
(recommended).

1. **Create the database.** Create a schema for the app with the `utf8mb4` character
   set and `utf8mb4_bin` collation so accented words are stored correctly:

   ```sql
   CREATE DATABASE sentencebuilder CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
   ```

2. **Set the connection details** (host, user, password) in the app's database
   config. <!-- TODO: name the config file / environment variables the app reads -->

3. **Build and run:**

   ```bash
   ./mvnw clean javafx:run        # Windows: mvnw.cmd clean javafx:run
   ```

   Or open the project in IntelliJ and run the main application class.

4. **Import a text file** (for example a Project Gutenberg book) from the Import tab,
   then try the Generate Sentence and Batch Generate tabs.

## Testing

```bash
./mvnw test
```

The suite covers tokenizing, counting, all three generators, batch generation and
database storage. Tests that need a live MySQL server are skipped when none is
available.

Manual checks:

- **Import:** Import a Gutenberg text and confirm the front matter is removed and word counts appear.
- **Generation:** Generate with each algorithm; for anchor word, try a word that is in the text and one that isn't.
- **Batch generation:** Generate a batch with different counts and lengths, use Stop mid-batch, and check that "No repeats" and "Save to history" work.
- **Autocomplete:** Type a partial sentence and check the suggestions.
- **History:** Confirm saved sentences show up in the Sentence History tab.
- **Offline mode:** Stop MySQL, import a file, restart MySQL, and confirm the data is uploaded.

---

## AI Use Disclosure

Per the course's Responsible AI Use policy, each team member discloses below how
they used AI tools on this project, the prompts they used, and a short reflection.

> Team members: fill in your own section. List the tool you used, your prompts
> (exact if you saved them, otherwise a summary of what you asked), and 3 to 5
> sentences on how it helped and what you checked yourself. If you didn't use AI,
> write "No AI used."

### Daniel's prompts (using Claude)

My role: project manager; built sentence generation and batch generation.

1. "Create a fillable template based on these instructions" (weekly report template
   from the course's weekly report requirements)
2. Build a Project Management Plan for our proposal from the project statement, then
   "reallocate the team based on everyone's resumes so each person strengthens a
   weakness," then cut the wording down and match the dates to the syllabus
3. Asked whether "weighted" and "frequency" were the same algorithm, and for a third
   generation algorithm beyond weighted random and anchor word (we chose beam search
   and rejected greedy because it loops)
4. "How does a random roll like 5.68 map to word slices?" and whether other
   word-selection methods exist (top-k, top-p, temperature, repetition penalty)
5. Review my generator code (`TransitionTable`, `WeightedRandomGenerator`,
   `AnchorWordGenerator`, `BeamSearchGenerator`) against Alen's parsing classes, and
   explain why the generators seemed to only use hardcoded words
6. Could the transition table also support autocomplete?
7. "This is what we were able to generate so far. I want to add batch generation
   (being able to input how long and how many generations we want). Update your
   context with Riyan's most recent PR. Beam search seems to be uncharacteristically
   short with 2 words as the sentence. Please double-check the algorithm."

### Daniel's reflection

I used Claude mostly as a planner and reviewer. It drafted the weekly report
template and the Project Management Plan, which I cut down and fit to our real
roles and syllabus dates. For my generation code, it explained concepts like how
weighted random picks a word from a random roll, compiled my generators against
Alen's classes, and caught real problems: the transition table was rebuilt on every
call, and beam search kept returning two-word sentences because it scored by total
probability, which always favors the shortest sentence. Claude wrote the batch
generation tab and the beam search fix, and I reviewed, tested and pushed them
under my name. I learned to treat its output as a draft to check, since it
sometimes assumed things about our code that weren't true, and running the app and
the tests was how I confirmed it worked.

### Arnas's prompts (using Codex)

1. I have the next-word suggestions working. How do I make JavaFX count a word once I type a space or punctuation and leave the word I'm still typing alone?
2. Look at `AutocompleteSession` and `RegexTokenizer`. If I paste `Dr. Lee paid 3.50, then left.`, will autocomplete split it the same way as the text importer? What should I test?
3. Can you check the save logic in `AutocompleteController`? If I keep typing while a save is running, could a word pair get counted twice or disappear from the suggestions?

### Arnas's reflection

I used AI to help with a few specific questions while building the tab. It helped me think through when to count a word and what to check when someone pastes text with abbreviations or decimals. I also used it to review how the suggestions update while new word counts are being saved. I also used AI to add JUnit tests that cover unfinished words, pasted text, and how suggestions are ranked when some counts are still waiting to be saved.

### Alen's prompts

1. Here are my classes for [GutenbergStripper, TextImporter, Utf8TextFileReader, CorpusCounter, DefaultTextImporter, NGramWindower, ParallelTextImporter, RegexTokenizer, and StreamingTextImporter]. Now help me find bugs in my code and write up unit tests to make my code robust and offer suggestions on how to improve it.
2. Here is my code for [RegexTokenizer, Tokenizer, NGramWindower, and CorpusCounter] and my rough draft of the design doc. Help me polish it and write a summary of my changes that my teammates can understand.

### Alen's reflection

Honestly, I haven't used AI for the main code logic as I feel I was able to break down the problem enough and be able to think through how to develop this. For developing the data model for our word generation algorithms for Sentence Builder, I consulted the Stanford's NLP book by Jurafsky and used their template + boundary markers I felt would be necessary to help break down our text and make word generation a bit controlled so to speak.

I will say though unit tests I've used an AI model (GLM on https://chat.z.ai/) as I wanted to experiment with how the GLM model was able to produce out the code for things like unit tests and to see if it was able to catch some of the edge cases I had in my code (which was very helpful to say the least). 

I did also use some AI (GLM again) to write up summaries of my implementations so that team members may be able to understand them. These are now removed from the repository later as I felt they weren't needed.

### Ronak's prompts (using claude)

The following are summaries of my prompts:

1. Please help me understand JavaFX, including FXML layouts, controllers, tabs, and background tasks
2. Help with the initial code needed to open the JavaFX application window
3. Help draft and simplify a ninety second presentation script about my
   contributions, making sure to explain how the JavaFX code works

### Ronak's reflection

I used claude to learn JavaFX concepts and help with the starter code for opening the application window. It also generated the report logic and tests, then ran automated tests and visual checks at normal and minimum window sizes. For the presentation, I wrote my own description of my contributions and used AI to help organize the script and explain the implementation in simpler terms

### Riyan's prompts (using Claude Code)

My role: database. Built the MySQL schema, storage with an offline fallback, and
connected the Import, Generate and History tabs to the database.

1. "I'm connecting our JavaFX app to a MySQL database on AWS. How should I load
   the host, user and password from a .env file so they aren't committed to the
   repo, and what should the JDBC URL look like? My connection keeps timing out.
   What should I check on the AWS side?"
2. "Review my schema for the words, follow and file tables. I need to refactor it
   to add a generated_sentence table for sentence history, add sentence_count and
   new_word_count to file, fix the misspelled occurence columns, and use
   utf8mb4_bin on word columns so accented words don't merge. How do I handle
   tables that already exist on the server?"
3. "Saving a full book with one INSERT per word is really slow. How should I batch
   the inserts so new counts add to existing rows instead of overwriting them, and
   how do I make sure a file's counts and its file row are saved together or not
   at all?"
4. "When the database can't be reached, I want imports and generated sentences
   kept locally and uploaded at the next start. Help me think through the design
   so a half-written file never gets uploaded and one bad save doesn't block the
   others."
5. "Help me hook the backend up to the frontend: share one Storage between the
   Import, Generate and History tabs through MainController, save each generated
   sentence without freezing the UI, and reload History whenever the tab opens.
   Also route imports through Alen's GutenbergStripper."

### Riyan's reflection

I used Claude Code mostly as a reviewer and a sounding board for database design
while I worked out the schema and storage layer. It helped me set up the .env
connection to AWS without committing credentials, and it pointed out that one
insert per word was too slow, which led me to batched upserts inside a
transaction. It also helped me plan the offline fallback, including writing
saves to a temp file before renaming them so a crash can't leave a half-written
file. I checked its suggestions by running imports against our real MySQL server,
stopping the database to test the fallback, and writing integration tests for
the repository. Some of its answers assumed things about our code that weren't
true, so I treated them as drafts and confirmed everything by running the app.
