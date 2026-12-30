package org.sqlite;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Types;
import java.util.Locale;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The driver case folds URLs, pragma keys, declared column types and table names before comparing
 * them with ASCII literals, so the mapping has to be the same whatever the default locale is.
 * Turkish is the usual counter example: 'I' lower cases to a dotless 'ı' and 'i' upper cases to a
 * dotted 'İ'.
 */
public class DefaultLocaleTest {

    private static final Locale TURKISH = new Locale("tr", "TR");

    private Locale defaultLocale;

    @BeforeEach
    public void setTurkishDefaultLocale() {
        defaultLocale = Locale.getDefault();
        Locale.setDefault(TURKISH);
    }

    @AfterEach
    public void restoreDefaultLocale() {
        Locale.setDefault(defaultLocale);
    }

    @Test
    public void upperCaseUrlIsAccepted() {
        assertThat(JDBC.isValidURL("JDBC:SQLITE::memory:")).isTrue();
    }

    @Test
    public void upperCasePragmaKeyInUrlIsApplied() throws Exception {
        try (Connection conn =
                DriverManager.getConnection("jdbc:sqlite::memory:?BUSY_TIMEOUT=9999")) {
            assertThat(((SQLiteConnection) conn).getBusyTimeout()).isEqualTo(9999);
        }
    }

    @Test
    public void lowerCasePragmaValuesAreParsed() {
        Properties properties = new Properties();
        properties.setProperty(SQLiteConfig.Pragma.TRANSACTION_MODE.pragmaName, "immediate");
        properties.setProperty(SQLiteConfig.Pragma.DATE_CLASS.pragmaName, "integer");
        properties.setProperty(SQLiteConfig.Pragma.DATE_PRECISION.pragmaName, "milliseconds");

        SQLiteConfig config = new SQLiteConfig(properties);
        SQLiteConnectionConfig connectionConfig = config.newConnectionConfig();

        assertThat(config.getTransactionMode()).isEqualTo(SQLiteConfig.TransactionMode.IMMEDIATE);
        assertThat(connectionConfig.getDateClass()).isEqualTo(SQLiteConfig.DateClass.INTEGER);
        assertThat(connectionConfig.getDatePrecision())
                .isEqualTo(SQLiteConfig.DatePrecision.MILLISECONDS);
        assertThat(SQLiteConfig.Encoding.getEncoding("utf16-little-endian"))
                .isEqualTo(SQLiteConfig.Encoding.UTF16_LITTLE_ENDIAN);
    }

    @Test
    public void getColumnsMapsDeclaredTypeWithAnI() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
                Statement stat = conn.createStatement()) {
            stat.executeUpdate("create table t (a bigint)");

            try (ResultSet rs = conn.getMetaData().getColumns(null, null, "t", "a")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("TYPE_NAME")).isEqualTo("BIGINT");
                assertThat(rs.getInt("DATA_TYPE")).isEqualTo(Types.INTEGER);
            }
        }
    }

    @Test
    public void getTablesAcceptsLowerCaseTypes() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
                Statement stat = conn.createStatement()) {
            stat.executeUpdate("create table t (a integer)");
            stat.executeUpdate("create view v as select 1");

            try (ResultSet rs =
                    conn.getMetaData().getTables(null, null, "%", new String[] {"view"})) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("TABLE_NAME")).isEqualTo("v");
            }
        }
    }

    @Test
    public void foreignKeysAreFoundForTableNameWithAnI() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
                Statement stat = conn.createStatement()) {
            stat.executeUpdate("create table parent (id integer primary key)");
            stat.executeUpdate("create table ACTIVITIES (pid integer references parent(id))");

            try (ResultSet rs = conn.getMetaData().getExportedKeys(null, null, "parent")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("FKTABLE_NAME")).isEqualTo("ACTIVITIES");
            }
        }
    }
}
