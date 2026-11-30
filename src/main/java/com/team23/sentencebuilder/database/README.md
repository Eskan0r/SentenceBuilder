# Connecting to the Database (AWS RDS MySQL)

`DB.java` opens a JDBC connection to our MySQL database on AWS RDS. The connection
details are read from a `.env` file in the project root using
[dotenv-java](https://github.com/cdimascio/dotenv-java).

## Prerequisites

- Java 21 or newer, or IntelliJ's bundled JDK
- The project cloned and opened from the project root (the folder with `pom.xml`)
- The database credentials (ask a teammate; they are **not** in git)

## 1. Create your `.env` file

Copy the template in the project root:

```bash
cp .env.example .env
```

Fill it in:

```
DB_HOST=<rds-endpoint>.us-east-1.rds.amazonaws.com
DB_PORT=3306
DB_NAME=sentencebuilder
DB_USER=<username>
DB_PASSWORD="<password>"
```

- `.env` must sit in the **project root**, next to `pom.xml`.
- **Wrap the password in double quotes.** Without quotes, dotenv treats everything
  after a `#` as a comment and silently truncates the password, which shows up as
  `Access denied for user ...`.
- `DB_HOST` is the RDS **endpoint** (AWS Console → RDS → Databases → our instance →
  Connectivity & security), not the instance name.
- `DB_NAME` is the database *inside* the server (`sentencebuilder`), not the RDS
  instance identifier.
- `.env` is listed in `.gitignore`. Never commit it.

## 2. Allow your IP in the RDS security group

RDS rejects traffic from IPs it doesn't know. In the AWS Console:

1. RDS → Databases → our instance → **Connectivity & security**
2. Click the **VPC security group**
3. **Inbound rules → Edit inbound rules → Add rule**
   - Type: `MySQL/Aurora` (port 3306)
   - Source: `My IP`
4. Save

Do this again whenever your IP changes (e.g. switching between campus and home Wi-Fi).

## 3. Create the tables

`DB.main` connects and creates any table that is missing (the statements are in
`SQLTables.java`). It is safe to run again: existing tables are left alone. The one
exception is the first version of the tables (the ones with the misspelled
`occurence_...` columns): those are replaced, but only while they are empty. If they
hold rows it stops and tells you.

### Option A: IntelliJ (easiest)

1. Open the Maven panel and click **Reload**.
2. Open `DB.java` and click the green ▶ next to `main`.

### Option B: Terminal

From the project root, compile and write out the dependency classpath (rerun it
after code or `pom.xml` changes):

```bash
./mvnw -q compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
```

Then run:

```bash
java -cp "target/classes:$(cat target/classpath.txt)" com.team23.sentencebuilder.database.DB
```

> Plain `javac DB.java` will **not** work. `javac` doesn't read `pom.xml`, so it
> can't find dotenv or the MySQL driver (`package io.github.cdimascio.dotenv does not exist`).

> If `./mvnw` fails with `release version 21 not supported`, your terminal's Java
> is too old. Install JDK 21 (`brew install openjdk@21`) or point Maven at
> IntelliJ's JDK:
> `JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" ./mvnw ...`

### Expected output

```
Tables created
```

## What is stored

| Table | One row per | Columns |
|---|---|---|
| `words` | word | `word`, `count`, `occurrence_start_of_sentence`, `occurrence_end_of_sentence` |
| `follow` | pair of words in a row | `word`, `following_word`, `occurrence_of_following_word` |
| `file` | imported file | `file_name`, `total_word_count`, `sentence_count`, `new_word_count`, `time_stamp` |
| `generated_sentence` | generated sentence | `id`, `sentence`, `generator`, `time_stamp` |

- Word columns compare byte for byte (`utf8mb4_bin`), so `fiance` and `fiancé` are two words.
- `file_name` is the primary key of `file`: a file name can be imported once. Unlike words,
  names are compared the MySQL default way, ignoring case and accents, so `Book.txt` and
  `book.txt` count as the same file.
- Every `time_stamp` is UTC.
- A word longer than 100 characters does not fit the column. It is stored as a sentence
  break instead of failing the import.

## Using the database in code

Go through `Storage` rather than writing SQL in the UI. It saves to the database and
falls back to this computer when the database cannot be reached (next section):

```java
Storage storage = new Storage();

Storage.Loaded loaded = storage.load();                   // counts and files; uploads what was kept locally first
CorpusCounts counts = loaded.counts();

CorpusCounts stored = storage.saveImport(fileCounts, result);   // one file: its counts and its row, all or nothing
counts.merge(stored);                                     // keep showing exactly what was stored
storage.saveCounts(delta);                                // counts that are not from a file (auto-complete, fed-back sentences)

storage.saveGeneratedSentence("The cat sat.", "WeightedRandomGenerator");
List<GeneratedSentence> history = storage.loadGeneratedSentences();

storage.clear();                                          // deletes words, follow and file for everyone; needs the database
```

- Saves are **additions**. Pass only the new counts (one file, one typed step), never the
  whole session, or everything is counted twice.
- Every call talks to RDS over the network. Call it from a background thread
  (a JavaFX `Task`), never from the JavaFX application thread.
- The Import tab loads everything once at startup. What a teammate imports while your
  window is open shows up after a restart.
- The other tabs share the Import tab's `Storage` and counts (wired in `ui/MainController`):
  Generate Sentence generates from those counts and saves each sentence, and Sentence
  History reloads the saved sentences every time it is opened.
- Imports drop the Project Gutenberg header and license (`GutenbergStripper`) before
  counting. Files imported before this change still have those words counted; clear and
  re-import them to get rid of them.
- `CorpusRepository` is the plain MySQL layer underneath. Using it directly skips the fallback.

## When the database cannot be reached

Any database failure (no `.env`, IP not allowed, connection dropped, tables not created)
makes `Storage` keep the save on this computer instead, in a `local-data/` folder next
to `.env`, one file per save. The app says so in its status line.

- After the first failure the rest of that session stays on this computer, so you do not
  wait for the connection to time out on every action. Restart the app to try the
  database again.
- The next time the app starts and the database answers, everything in `local-data/` is
  uploaded and removed from the folder. An import whose file name is already in the
  database by then is skipped, not counted twice, and the status line names it.
- While the database is unavailable the app shows what is kept on this computer (plus
  whatever it had loaded before the failure), not what the database holds.
- "Clear All Data" needs the database and is refused without it. To throw away what is
  kept on this computer, delete the `local-data/` folder.
- `local-data/` is in `.gitignore`. It belongs to the database your `.env` names: do not
  copy it between machines or point `.env` somewhere else while it holds files.
- A file in `local-data/` that cannot be read, or whose contents the database turns down
  (for example text too long for a column), is renamed to `*.bad` instead of blocking the
  rest. The status line says how many there are. They are never uploaded; delete them once
  you have looked at them.

Known limits:

- Uploads are sent at least once, not exactly once. If the app is killed in the instant
  between the database taking a save and its file being deleted, that save is sent again
  on the next start. An import is then skipped by its file name, but a save of counts on
  their own (auto-complete) or a generated sentence would be stored twice.
- For the same reason, do not start two copies of the app from the same folder while
  `local-data/` holds files: both would upload them.
- A connection that stalls without failing is not detected, so a save can hang instead of
  falling back. Closing the app loses nothing that was already stored.

For anything the repository does not cover, open a connection yourself, always with
try-with-resources so it is closed:

```java
try (Connection conn = DB.getConnection()) {
    // run queries
}
```

## Running the database tests

`CorpusRepositoryIntegrationTest` runs the real SQL against a real MySQL. It is skipped
in a normal `./mvnw test`. To run it, name a **throwaway** database (a local MySQL, never
RDS: every test drops and recreates the tables). As a guard it only runs when the database
name ends in `_test`:

```bash
./mvnw test -Dtest.db.url="jdbc:mysql://127.0.0.1:3306/sentencebuilder_test?rewriteBatchedStatements=true" \
    -Dtest.db.user=root -Dtest.db.password=
```

## Troubleshooting

| Error | Cause | Fix |
|---|---|---|
| `package io.github.cdimascio.dotenv does not exist` | Compiled with plain `javac` | Use IntelliJ or the `java -cp` command above |
| `Communications link failure` | Your IP isn't allowed through the security group (or the network blocks port 3306) | Add your IP (step 2); try a different network |
| `Access denied for user '...'` | Wrong username/password, or password truncated at `#` | Check credentials; wrap `DB_PASSWORD` in double quotes |
| `Unknown database '...'` | `DB_NAME` doesn't exist on the server | Use `sentencebuilder`; if missing, run `CREATE DATABASE sentencebuilder;` |
| `Database is not configured` | No `.env` was found, or it lacks `DB_HOST`, `DB_USER` or `DB_NAME` | Create `.env` (step 1) and run from the folder containing `pom.xml` and `.env` |
| `Unknown column 'occurrence_...'` | The tables on the server are still the first version | Run `DB.main` once (step 3) |
| `Table ... has the first version's columns and holds data` | `DB.main` will not drop tables that hold rows | Copy the rows out, drop the three old tables by hand, run `DB.main` again |
| `... was already imported` | A file of that name is already in the `file` table | Rename the file, or clear all data from the Import tab |
