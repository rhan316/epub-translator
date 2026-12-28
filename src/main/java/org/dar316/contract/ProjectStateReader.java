package org.dar316.contract;


import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.sqlite.SQLiteConfig;

public class ProjectStateReader {

    private static final int BUSY_TIMEOUT_MILLIS = 5_000;

    public Optional<ProjectState> read(Path projectDir) {
        Path dbFile = projectDir.resolve("project.sqlite3");
        if (!Files.isRegularFile(dbFile)) {
            return Optional.empty();
        }

        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setBusyTimeout(BUSY_TIMEOUT_MILLIS);

        String url = "jdbc:sqlite:" + dbFile.toAbsolutePath();
        try (Connection connection = config.createConnection(url);
             PreparedStatement projectStatement = connection.prepareStatement(
                     "SELECT status, translate_alt FROM projects WHERE id = 1");
             PreparedStatement paragraphStatement = connection.prepareStatement(
                     "SELECT status, COUNT(*) AS c FROM paragraphs GROUP BY status");
             PreparedStatement altStatement = connection.prepareStatement(
                     "SELECT status, COUNT(*) AS c FROM alt_texts GROUP BY status")) {

            String projectStatus = null;
            int translateAlt = 0;
            try (ResultSet rows = projectStatement.executeQuery()) {
                if (rows.next()) {
                    projectStatus = rows.getString("status");
                    translateAlt = rows.getInt("translate_alt");
                }
            }
            return Optional.of(new ProjectState(
                    projectStatus, counts(paragraphStatement), counts(altStatement), translateAlt));
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Nie udało się odczytać stanu projektu z " + dbFile + ": " + e.getMessage(), e);
        }
    }

    private static Map<String, Integer> counts(PreparedStatement statement) throws SQLException {
        Map<String, Integer> result = new LinkedHashMap<>();
        try (ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                result.put(rows.getString("status"), rows.getInt("c"));
            }
        }
        return result;
    }
}
