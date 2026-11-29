package com.team23.sentencebuilder.database;

import io.github.cdimascio.dotenv.Dotenv;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

public class DB {

    // ignoreIfMissing: otherwise a missing .env fails while this class loads, before any message can be shown
    private static final Dotenv env = Dotenv.configure().ignoreIfMissing().load();

    public static final String host = env.get("DB_HOST");
    public static final String port = env.get("DB_PORT", "3306");
    public static final String user = env.get("DB_USER");
    public static final String dbName = env.get("DB_NAME");
    public static final String password = env.get("DB_PASSWORD");

    // rewriteBatchedStatements sends a batch as multi-row inserts instead of one round trip per row;
    // connectTimeout keeps a blocked IP from hanging for over a minute before it fails
    public static final String URL = "jdbc:mysql://" + host + ":" + port + "/" + dbName
            + "?rewriteBatchedStatements=true&connectTimeout=10000";

    // the tables this class first created on RDS, which misspelled "occurrence" and lacked columns
    private static final List<String> FIRST_VERSION_TABLES = List.of("words", "follow", "file");

    public static Connection getConnection() throws SQLException {
        if (host == null || user == null || dbName == null) {
            throw new SQLException("Database is not configured: copy .env.example to .env in the project root "
                    + "and fill it in, see database/README.md");
        }
        return DriverManager.getConnection(URL, user, password);
    }

    /**
     * Creates the tables that are missing. Tables left over from the first
     * version are replaced, but only while they are empty.
     *
     * @param conn - connection to the database that should hold the tables
     * @throws SQLException - if a first version table still holds rows, or the database refuses
     */
    static void createTables(Connection conn) throws SQLException {
        try (Statement statement = conn.createStatement()) {
            dropFirstVersionTables(statement);
            for (String table : SQLTables.DDL) {
                statement.execute(table);
            }
        }
    }

    private static void dropFirstVersionTables(Statement statement) throws SQLException {
        try (ResultSet firstVersion = statement.executeQuery(
                "SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'words' AND column_name = 'occurence_start_of_sentence'")) {
            if (!firstVersion.next()) {
                return;
            }
        }
        for (String table : FIRST_VERSION_TABLES) {
            try (ResultSet rows = statement.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
                if (rows.next()) {
                    throw new SQLException("Table " + table + " has the first version's columns and holds data. "
                            + "Move its rows by hand before creating the new tables.");
                }
            }
        }
        statement.execute("DROP TABLE " + String.join(", ", FIRST_VERSION_TABLES));
    }

    public static void main(String[] args) {
        try (Connection conn = getConnection()) {
             createTables(conn);
             System.out.println("Tables created");
        } catch (SQLException e) {
            System.out.println("Database error: " + e.getMessage());
        }
    }
}
